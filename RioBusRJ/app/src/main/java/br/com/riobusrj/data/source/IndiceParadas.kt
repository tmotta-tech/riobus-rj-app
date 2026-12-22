package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.ParadaComLinhas
import br.com.riobusrj.data.model.PassagemParada
import br.com.riobusrj.util.GeoUtils
import kotlin.math.cos
import kotlin.math.floor

/**
 * Parada → linhas que passam nela, montado uma vez a partir do
 * `gtfs_stops.tsv` (uma linha por rota, sentido e parada).
 *
 * As consultas por linha (`paradasDaRota`) e o "Perto de você" varrem o arquivo
 * inteiro a cada pergunta. Para o painel da parada a pergunta é a inversa —
 * "quem passa aqui?" — e tem de responder no toque, então o arquivo é lido
 * uma vez e as paradas ficam numa grade de ~250 m para a busca por perto.
 *
 * Os códigos são os do GTFS. Linha renumerada (o `GtfsRepo` guarda os
 * apelidos) é traduzida por quem mostra, porque os apelidos mudam sem o GTFS
 * mudar.
 */
class IndiceParadas private constructor(
    private val porId: Map<String, ParadaComLinhas>,
    private val grade: Map<Long, List<ParadaComLinhas>>
) {
    val tamanho: Int get() = porId.size

    fun parada(stopId: String): ParadaComLinhas? = porId[stopId]

    /** Paradas a até [raioMetros], da mais perto para a mais longe, com a distância. */
    fun paradasPerto(
        latitude: Double,
        longitude: Double,
        raioMetros: Double,
        maximo: Int = 20
    ): List<Pair<ParadaComLinhas, Double>> {
        val celulas = kotlin.math.ceil(raioMetros / METROS_CELULA).toInt()
        val linhaCentro = celula(latitude)
        val colunaCentro = celula(longitude * COS_REFERENCIA)
        val achadas = ArrayList<Pair<ParadaComLinhas, Double>>()
        for (dl in -celulas..celulas) {
            for (dc in -celulas..celulas) {
                grade[chave(linhaCentro + dl, colunaCentro + dc)]?.forEach { parada ->
                    val d = GeoUtils.distanciaMetros(latitude, longitude, parada.latitude, parada.longitude)
                    if (d <= raioMetros) achadas += parada to d
                }
            }
        }
        return achadas.sortedBy { it.second }.take(maximo)
    }

    companion object {
        private const val METROS_CELULA = 250.0
        private const val GRAUS_CELULA = METROS_CELULA / 111_320.0

        /**
         * Escala fixa da longitude (latitude do Rio). Com o cosseno de cada
         * ponto, a mesma longitude caía em colunas diferentes conforme a
         * latitude — com longitudes perto de −43°, um erro de até ~150 m.
         */
        private val COS_REFERENCIA = cos(Math.toRadians(-22.9))

        /** Colunas do `gtfs_stops.tsv`: codigo, direcao, destino, sequencia, stopId, nome, lat, lon, horario. */
        fun ler(linhas: Sequence<String>): IndiceParadas {
            val base = LinkedHashMap<String, Triple<String, Double, Double>>()
            val passagens = HashMap<String, LinkedHashSet<PassagemParada>>()
            for (linha in linhas) {
                val p = linha.split('\t')
                if (p.size != 9) continue
                val stopId = p[4].takeIf(String::isNotEmpty) ?: continue
                val lat = p[6].toDoubleOrNull() ?: continue
                val lon = p[7].toDoubleOrNull() ?: continue
                base.getOrPut(stopId) { Triple(p[5], lat, lon) }
                passagens.getOrPut(stopId) { LinkedHashSet() } += PassagemParada(
                    codigo = p[0].uppercase(),
                    direcaoId = p[1].toIntOrNull(),
                    destino = p[2]
                )
            }
            val porId = HashMap<String, ParadaComLinhas>(base.size)
            val grade = HashMap<Long, MutableList<ParadaComLinhas>>()
            base.forEach { (stopId, dados) ->
                val (nome, lat, lon) = dados
                val parada = ParadaComLinhas(stopId, nome, lat, lon, passagens[stopId].orEmpty().toList())
                porId[stopId] = parada
                val k = chave(celula(lat), celula(lon * COS_REFERENCIA))
                grade.getOrPut(k) { ArrayList() } += parada
            }
            return IndiceParadas(porId, grade)
        }

        private fun celula(graus: Double): Int = floor(graus / GRAUS_CELULA).toInt()

        private fun chave(linha: Int, coluna: Int): Long = (linha.toLong() shl 32) or (coluna.toLong() and 0xFFFFFFFFL)
    }
}
