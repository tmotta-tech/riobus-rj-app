package br.com.riobusrj.data.local

import android.content.Context
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Última frota vista, guardada ao sair do mapa.
 *
 * Existe para o app não reabrir com o mapa vazio quando o Android encerrou o
 * processo em segundo plano: ao abrir, os ônibus aparecem na hora (com a idade
 * real do sinal) enquanto a primeira consulta chega. Não consulta nada em
 * segundo plano — só grava o que já estava na tela.
 */
interface RetratoFrotaRepo {
    suspend fun salvar(veiculos: Collection<Veiculo>, agoraMs: Long)
    suspend fun ler(): RetratoFrota?

    /** Mescla posições novas no retrato existente, sem trocar nenhuma por uma mais velha. */
    suspend fun incorporar(veiculos: Collection<Veiculo>, agoraMs: Long) {
        salvar(mesclarRetrato(ler()?.veiculos.orEmpty(), veiculos), agoraMs)
    }
}

/**
 * Posição mais nova de cada ônibus entre o retrato e o que acabou de chegar.
 * Decide pelo carimbo do GPS, como a frota do mapa (ObservacaoPolicy), e guarda
 * o recebimento mais recente — é ele que diz que o ônibus segue em serviço.
 */
internal fun mesclarRetrato(antigos: Collection<Veiculo>, novos: Collection<Veiculo>): List<Veiculo> {
    val porChave = LinkedHashMap<String, Veiculo>()
    antigos.forEach { porChave[it.chave] = it }
    novos.forEach { novo ->
        val anterior = porChave[novo.chave]
        porChave[novo.chave] = when {
            anterior == null -> novo
            novo.timestampMs < anterior.timestampMs ->
                anterior.copy(recebidoEmMs = maxOf(anterior.recebidoEmMs, novo.recebidoEmMs))
            else -> novo.copy(
                recebidoEmMs = maxOf(anterior.recebidoEmMs, novo.recebidoEmMs),
                direcaoGraus = novo.direcaoGraus ?: rumoHerdado(anterior, novo)
            )
        }
    }
    return porChave.values.toList()
}

/**
 * O serviço em segundo plano grava a colheita crua, e o DETRO não manda rumo:
 * sem isto, voltar ao app trocava o rumo derivado por nenhum e a seta ficava
 * apontando para o norte até o ônibus andar de novo (o DETRO publica a cada
 * 2–3 min). Mesma regra de FrotaStateReducer.
 */
private fun rumoHerdado(anterior: Veiculo, novo: Veiculo): Float? {
    val moveu = GeoUtils.distanciaMetros(
        anterior.latitude, anterior.longitude, novo.latitude, novo.longitude
    ) >= 15.0
    return if (novo.fonte == Fonte.DETRO && moveu) {
        GeoUtils.rumoGraus(anterior.latitude, anterior.longitude, novo.latitude, novo.longitude)
    } else {
        anterior.direcaoGraus
    }
}

data class RetratoFrota(val salvoEmMs: Long, val veiculos: List<Veiculo>)

object RetratoFrotaVazio : RetratoFrotaRepo {
    override suspend fun salvar(veiculos: Collection<Veiculo>, agoraMs: Long) = Unit
    override suspend fun ler(): RetratoFrota? = null
}

internal class RetratoFrotaStore(context: Context) : RetratoFrotaRepo {

    private val arquivo = File(context.noBackupFilesDir, "retrato_frota.json")
    private val trava = Mutex()

    override suspend fun salvar(veiculos: Collection<Veiculo>, agoraMs: Long) = withContext(Dispatchers.IO) {
        trava.withLock { gravarSemTrava(RetratoFrota(agoraMs, veiculos.toList())) }
    }

    override suspend fun ler(): RetratoFrota? = withContext(Dispatchers.IO) {
        trava.withLock { lerSemTrava() }
    }

    /** Ler e gravar sob a mesma trava: o mapa e o serviço podem escrever ao mesmo tempo. */
    override suspend fun incorporar(veiculos: Collection<Veiculo>, agoraMs: Long) = withContext(Dispatchers.IO) {
        trava.withLock {
            val mesclados = mesclarRetrato(lerSemTrava()?.veiculos.orEmpty(), veiculos)
            gravarSemTrava(RetratoFrota(agoraMs, mesclados))
        }
    }

    private fun lerSemTrava(): RetratoFrota? =
        if (!arquivo.isFile) null else RetratoFrotaCodec.decodificar(arquivo.readText())

    private fun gravarSemTrava(retrato: RetratoFrota) {
        // Grava ao lado e troca: um processo morto no meio nunca deixa meio arquivo.
        val temporario = File(arquivo.parentFile, "${arquivo.name}.tmp")
        temporario.writeText(RetratoFrotaCodec.codificar(retrato))
        if (!temporario.renameTo(arquivo)) {
            arquivo.delete()
            temporario.renameTo(arquivo)
        }
    }
}

/** Formato em disco, separado do modelo para o modelo poder mudar sem quebrar a leitura. */
internal object RetratoFrotaCodec {
    private const val VERSAO = 1
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Arquivo(val versao: Int, val salvoEmMs: Long, val veiculos: List<Item>)

    @Serializable
    private data class Item(
        val prefixo: String,
        val latitude: Double,
        val longitude: Double,
        val velocidadeKmh: Double? = null,
        val timestampMs: Long,
        val linhaCodigo: String,
        val linhaNome: String? = null,
        val sentido: String? = null,
        val fonte: String,
        val direcaoGraus: Float? = null,
        val rotaId: Long? = null,
        val recebidoEmMs: Long,
        val paradoDesdeMs: Long? = null,
        val sinalAtrasado: Boolean = false
    )

    fun codificar(retrato: RetratoFrota): String = json.encodeToString(
        Arquivo.serializer(),
        Arquivo(VERSAO, retrato.salvoEmMs, retrato.veiculos.map { v ->
            Item(
                v.prefixo, v.latitude, v.longitude, v.velocidadeKmh, v.timestampMs, v.linhaCodigo,
                v.linhaNome, v.sentido, v.fonte.name, v.direcaoGraus, v.rotaId, v.recebidoEmMs,
                v.paradoDesdeMs, v.sinalAtrasado
            )
        })
    )

    /** Arquivo ilegível ou de outra versão vale como "sem retrato". */
    fun decodificar(texto: String): RetratoFrota? = try {
        val arquivo = json.decodeFromString(Arquivo.serializer(), texto)
        if (arquivo.versao != VERSAO) null else RetratoFrota(
            arquivo.salvoEmMs,
            arquivo.veiculos.mapNotNull { item ->
                val fonte = Fonte.entries.firstOrNull { it.name == item.fonte } ?: return@mapNotNull null
                Veiculo(
                    prefixo = item.prefixo, latitude = item.latitude, longitude = item.longitude,
                    velocidadeKmh = item.velocidadeKmh, timestampMs = item.timestampMs,
                    linhaCodigo = item.linhaCodigo, linhaNome = item.linhaNome, sentido = item.sentido,
                    fonte = fonte, direcaoGraus = item.direcaoGraus, rotaId = item.rotaId,
                    recebidoEmMs = item.recebidoEmMs, paradoDesdeMs = item.paradoDesdeMs,
                    sinalAtrasado = item.sinalAtrasado
                )
            }
        )
    } catch (_: Exception) {
        null
    }
}
