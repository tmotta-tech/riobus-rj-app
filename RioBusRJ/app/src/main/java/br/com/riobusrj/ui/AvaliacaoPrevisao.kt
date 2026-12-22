package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.Veiculo
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Uma previsão de chegada conferida com a chegada de verdade.
 *
 * Guarda as duas variantes da previsão — com e sem o desconto da idade do GPS
 * ([metrosDescontandoIdade]) — para dar para comparar os métodos com os
 * mesmos ônibus. Erro = real − previsto: positivo é o ônibus atrasando em
 * relação ao prometido.
 */
data class RegistroPrevisao(
    val instanteMs: Long,
    val fonte: Fonte,
    val linha: String,
    val metros: Double,
    val idadeGpsSegundos: Int,
    val velocidadeKmh: Double,
    val comMedia: Boolean,
    val previstoSemDescontoSegundos: Int,
    val previstoComDescontoSegundos: Int,
    val realSegundos: Int
)

/**
 * Mede o erro da previsão sem depender de onde o usuário está: de tempos em
 * tempos, para cada ônibus das linhas com paradas carregadas, anota a previsão
 * até paradas a algumas distâncias à frente ([alvosMetros]) e espera o ônibus
 * passar por elas. A chegada é interpolada entre a última posição antes do
 * ponto e a primeira depois.
 *
 * Só SPPO/BRT (DETRO não tem paradas) e só com rumo conhecido — sem rumo não
 * dá para afirmar que o ônibus passou. Ônibus parado (sem velocidade útil) não
 * gera amostra, igual à tela, que não mostra minutos nesse caso.
 *
 * Não é seguro chamar de dentro de `_state.update`: cada chamada avança o estado.
 */
internal class AvaliadorPrevisoes(
    private val alvosMetros: List<Double> = listOf(500.0, 1_000.0, 2_000.0, 4_000.0, 8_000.0),
    private val intervaloAmostraMs: Long = 2 * 60_000L,
    private val maxPendentes: Int = 1_500
) {
    private class Pendente(
        val stopId: String,
        val criadoEmMs: Long,
        val fonte: Fonte,
        val linha: String,
        val metros: Double,
        val idadeGpsMs: Long,
        val velocidadeKmh: Double,
        val comMedia: Boolean,
        val previstoSemDescontoSegundos: Int,
        val previstoComDescontoSegundos: Int,
        var ultimaAntesMs: Long,
        var ultimaAntesMetros: Double
    )

    private val pendentes = HashMap<String, MutableList<Pendente>>()
    private val ultimaAmostra = HashMap<String, Long>()

    val totalPendentes: Int get() = pendentes.values.sumOf { it.size }

    fun observar(
        veiculos: Collection<Veiculo>,
        paradasPorLinha: Map<String, List<ParadaLinhaGtfs>>,
        velocidadesMedias: Map<String, Double>,
        rumos: Map<String, Float>,
        agoraMs: Long
    ): List<RegistroPrevisao> {
        val concluidos = ArrayList<RegistroPrevisao>()
        for (veiculo in veiculos) {
            if (veiculo.fonte == Fonte.DETRO || veiculo.recebidoEmMs <= 0) continue
            val paradas = paradasPorLinha[chaveParadasDaLinha(veiculo)] ?: continue
            val rumo = veiculo.direcaoGraus ?: rumos[veiculo.chave] ?: continue
            val idadeMs = idadeObservacaoMs(veiculo, agoraMs)
            if (idadeMs > IDADE_MAXIMA_GPS_MS) continue
            // Instante da posição no relógio do aparelho, o mesmo das previsões.
            val instantePosicao = agoraMs - idadeMs
            pendentes[veiculo.chave]?.let { lista ->
                conferir(lista, veiculo, paradas, rumo, instantePosicao, concluidos)
                if (lista.isEmpty()) pendentes.remove(veiculo.chave)
            }
            if (agoraMs - (ultimaAmostra[veiculo.chave] ?: Long.MIN_VALUE / 2) >= intervaloAmostraMs &&
                totalPendentes < maxPendentes
            ) {
                if (amostrar(veiculo, paradas, rumo, velocidadesMedias[veiculo.chave], agoraMs, idadeMs, instantePosicao)) {
                    ultimaAmostra[veiculo.chave] = agoraMs
                }
            }
        }
        descartarVelhos(agoraMs)
        return concluidos
    }

    private fun conferir(
        lista: MutableList<Pendente>,
        veiculo: Veiculo,
        paradas: List<ParadaLinhaGtfs>,
        rumo: Float,
        instantePosicao: Long,
        concluidos: MutableList<RegistroPrevisao>
    ) {
        val iterador = lista.iterator()
        while (iterador.hasNext()) {
            val pendente = iterador.next()
            when (val ponto = aproximacaoDaParada(veiculo, pendente.stopId, paradas, rumo)) {
                is PontoDeEmbarque.Adiante -> if (instantePosicao >= pendente.ultimaAntesMs) {
                    pendente.ultimaAntesMs = instantePosicao
                    pendente.ultimaAntesMetros = ponto.metrosAtePonto
                }
                is PontoDeEmbarque.JaPassou -> {
                    iterador.remove()
                    chegada(pendente, instantePosicao, ponto.metrosAposPonto)?.let { concluidos += it }
                }
                // Fora do percurso por um instante (curva, GPS ruim): espera.
                null -> Unit
            }
        }
    }

    /**
     * Interpola entre a última posição antes do ponto e a primeira depois.
     * Com um buraco grande entre as duas (sinal perdido), a hora da passagem
     * vira chute, e a amostra é descartada.
     */
    private fun chegada(pendente: Pendente, depoisMs: Long, metrosDepois: Double): RegistroPrevisao? {
        val antesMs = pendente.ultimaAntesMs
        val intervalo = depoisMs - antesMs
        if (intervalo <= 0 || intervalo > BURACO_MAXIMO_MS) return null
        val total = pendente.ultimaAntesMetros + metrosDepois
        val fracao = if (total > 0) pendente.ultimaAntesMetros / total else 0.5
        val passouEmMs = antesMs + (intervalo * fracao).toLong()
        val realSegundos = ((passouEmMs - pendente.criadoEmMs) / 1_000.0).roundToInt()
        if (realSegundos < 0) return null
        return RegistroPrevisao(
            instanteMs = pendente.criadoEmMs,
            fonte = pendente.fonte,
            linha = pendente.linha,
            metros = pendente.metros,
            idadeGpsSegundos = (pendente.idadeGpsMs / 1_000).toInt(),
            velocidadeKmh = pendente.velocidadeKmh,
            comMedia = pendente.comMedia,
            previstoSemDescontoSegundos = pendente.previstoSemDescontoSegundos,
            previstoComDescontoSegundos = pendente.previstoComDescontoSegundos,
            realSegundos = realSegundos
        )
    }

    private fun amostrar(
        veiculo: Veiculo,
        paradas: List<ParadaLinhaGtfs>,
        rumo: Float,
        media: Double?,
        agoraMs: Long,
        idadeMs: Long,
        instantePosicao: Long
    ): Boolean {
        val velocidade = velocidadeParaPrevisao(veiculo, media) ?: return false
        val adiante = paradasAdiante(veiculo, paradas, rumo)
        if (adiante.isEmpty()) return false
        val lista = pendentes.getOrPut(veiculo.chave) { ArrayList() }
        val jaPendentes = lista.mapTo(HashSet()) { it.stopId }
        for (alvo in alvosMetros) {
            val (parada, metros) = adiante.firstOrNull { it.second >= alvo } ?: break
            if (!jaPendentes.add(parada.stopId)) continue
            lista += Pendente(
                stopId = parada.stopId,
                criadoEmMs = agoraMs,
                fonte = veiculo.fonte,
                linha = veiculo.linhaCodigo,
                metros = metros,
                idadeGpsMs = idadeMs,
                velocidadeKmh = velocidade,
                comMedia = media != null,
                previstoSemDescontoSegundos = segundosPara(metros, velocidade),
                previstoComDescontoSegundos = segundosPara(
                    metrosDescontandoIdade(metros, veiculo, velocidade, agoraMs), velocidade
                ),
                ultimaAntesMs = instantePosicao,
                ultimaAntesMetros = metros
            )
        }
        if (lista.isEmpty()) pendentes.remove(veiculo.chave)
        return true
    }

    private fun descartarVelhos(agoraMs: Long) {
        val iterador = pendentes.values.iterator()
        while (iterador.hasNext()) {
            val lista = iterador.next()
            lista.removeAll { agoraMs - it.criadoEmMs > VALIDADE_PENDENTE_MS }
            if (lista.isEmpty()) iterador.remove()
        }
        ultimaAmostra.values.removeAll { agoraMs - it > VALIDADE_PENDENTE_MS }
    }

    companion object {
        /** Mesmo limite do cartão "Próximo": mais velho que isso não diz onde o ônibus está. */
        private const val IDADE_MAXIMA_GPS_MS = 3 * 60_000L
        private const val BURACO_MAXIMO_MS = 3 * 60_000L
        /** Nenhuma previsão do app vai tão longe; o ônibus sumiu ou mudou de rota. */
        private const val VALIDADE_PENDENTE_MS = 90 * 60_000L
    }
}

private fun segundosPara(metros: Double, velocidadeKmh: Double): Int =
    (metros / (velocidadeKmh / 3.6)).roundToInt()

// ---- Arquivo ----

internal const val CABECALHO_CSV_PREVISAO =
    "instante_ms,fonte,linha,metros,idade_gps_s,velocidade_kmh,com_media,previsto_sem_desconto_s,previsto_com_desconto_s,real_s"

internal fun RegistroPrevisao.paraCsv(): String = listOf(
    instanteMs, fonte.name, linha.replace(",", " "), metros.roundToInt(), idadeGpsSegundos,
    String.format(Locale.US, "%.1f", velocidadeKmh), if (comMedia) 1 else 0,
    previstoSemDescontoSegundos, previstoComDescontoSegundos, realSegundos
).joinToString(",")

internal fun registroPrevisaoDoCsv(linha: String): RegistroPrevisao? {
    val p = linha.split(",")
    if (p.size != 10) return null
    return RegistroPrevisao(
        instanteMs = p[0].toLongOrNull() ?: return null,
        fonte = Fonte.entries.firstOrNull { it.name == p[1] } ?: return null,
        linha = p[2],
        metros = p[3].toDoubleOrNull() ?: return null,
        idadeGpsSegundos = p[4].toIntOrNull() ?: return null,
        velocidadeKmh = p[5].toDoubleOrNull() ?: return null,
        comMedia = p[6] == "1",
        previstoSemDescontoSegundos = p[7].toIntOrNull() ?: return null,
        previstoComDescontoSegundos = p[8].toIntOrNull() ?: return null,
        realSegundos = p[9].toIntOrNull() ?: return null
    )
}

// ---- Resumo ----

/** Um método de previsão numa faixa de distância. Tempos em segundos. */
internal data class ErroPrevisao(
    /** Mediana de real − previsto: o viés (positivo = previsão otimista). */
    val vies: Int,
    /** Mediana de |real − previsto|: o erro típico. */
    val tipico: Int,
    /** Fração das chegadas dentro da faixa de minutos que a tela mostraria. */
    val naFaixa: Double
)

internal data class ResumoDistancia(
    val rotulo: String,
    val chegadas: Int,
    val comDesconto: ErroPrevisao,
    val semDesconto: ErroPrevisao
)

private val FAIXAS_DISTANCIA = listOf(
    "até 1 km" to (0.0 to 1_000.0),
    "1–2 km" to (1_000.0 to 2_000.0),
    "2–4 km" to (2_000.0 to 4_000.0),
    "4–8 km" to (4_000.0 to 8_000.0),
    "8 km ou mais" to (8_000.0 to Double.MAX_VALUE)
)

internal fun resumoPrecisao(registros: List<RegistroPrevisao>): List<ResumoDistancia> =
    FAIXAS_DISTANCIA.mapNotNull { (rotulo, limites) ->
        val grupo = registros.filter { it.metros >= limites.first && it.metros < limites.second }
        if (grupo.isEmpty()) return@mapNotNull null
        ResumoDistancia(
            rotulo = rotulo,
            chegadas = grupo.size,
            comDesconto = erro(grupo) { it.previstoComDescontoSegundos },
            semDesconto = erro(grupo) { it.previstoSemDescontoSegundos }
        )
    }

private fun erro(grupo: List<RegistroPrevisao>, previsto: (RegistroPrevisao) -> Int): ErroPrevisao {
    val erros = grupo.map { it.realSegundos - previsto(it) }
    val naFaixa = grupo.count { registro ->
        val minutos = ((previsto(registro) / 60.0).roundToInt()).coerceAtLeast(1)
        val faixa = faixaDeChegada(minutos, registro.comMedia)
        // A tela mostra minutos inteiros: "9–13" cobre de 8:30 a 13:29.
        registro.realSegundos >= faixa.minimo * 60 - 30 && registro.realSegundos < faixa.maximo * 60 + 30
    }
    return ErroPrevisao(
        vies = mediana(erros),
        tipico = mediana(erros.map(::abs)),
        naFaixa = naFaixa.toDouble() / grupo.size
    )
}

private fun mediana(valores: List<Int>): Int {
    val ordenados = valores.sorted()
    val meio = ordenados.size / 2
    return if (ordenados.size % 2 == 1) ordenados[meio] else (ordenados[meio - 1] + ordenados[meio]) / 2
}

/** "+1:20" / "−0:45": minutos e segundos com sinal. */
internal fun tempoComSinal(segundos: Int): String {
    val sinal = if (segundos < 0) "−" else "+"
    return sinal + tempoSemSinal(abs(segundos))
}

internal fun tempoSemSinal(segundos: Int): String = "%d:%02d".format(segundos / 60, segundos % 60)

/** Texto do diálogo e do compartilhamento; vazio quando ainda não há chegadas. */
internal fun textoResumoPrecisao(registros: List<RegistroPrevisao>): String {
    if (registros.isEmpty()) return ""
    val porFonte = registros.groupingBy { it.fonte }.eachCount()
        .entries.joinToString(", ") { "${it.key.name} ${it.value}" }
    return buildString {
        appendLine("${registros.size} chegadas medidas ($porFonte)")
        appendLine("Erro = chegada real − previsto (+ = ônibus chegou depois)")
        for (resumo in resumoPrecisao(registros)) {
            appendLine()
            appendLine("${resumo.rotulo} · ${resumo.chegadas} chegadas")
            appendLine("  com desconto: ${linhaErro(resumo.comDesconto)}")
            appendLine("  sem desconto: ${linhaErro(resumo.semDesconto)}")
        }
    }.trimEnd()
}

private fun linhaErro(erro: ErroPrevisao): String =
    "viés ${tempoComSinal(erro.vies)}, típico ${tempoSemSinal(erro.tipico)}, na faixa ${(erro.naFaixa * 100).roundToInt()}%"
