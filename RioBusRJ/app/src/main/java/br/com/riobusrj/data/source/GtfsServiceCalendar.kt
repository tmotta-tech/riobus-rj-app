package br.com.riobusrj.data.source

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/** Serviço GTFS semanal, com datas inclusivas no formato YYYYMMDD. */
internal data class GtfsServiceCalendar(
    val serviceId: String,
    val inicioData: Int,
    val fimData: Int,
    val diasSemana: Set<Int>
) {
    fun ativoNaData(data: Int): Boolean =
        data in inicioData..fimData && GtfsDateUtil.diaDaSemana(data) in diasSemana
}

/**
 * Um feed está vencido quando a última data de serviço conhecida (fim de calendário
 * semanal ou data extra de calendar_dates) já passou. Sem calendário não há como
 * saber, e aí vale só a idade do arquivo.
 */
internal fun calendarioGtfsVencido(
    calendarios: Map<String, GtfsServiceCalendar>,
    excecoes: Map<String, Map<Int, Int>>,
    hoje: Int
): Boolean {
    val ultimaData = ultimaDataDeServico(calendarios, excecoes) ?: return false
    return ultimaData < hoje
}

private fun ultimaDataDeServico(
    calendarios: Map<String, GtfsServiceCalendar>,
    excecoes: Map<String, Map<Int, Int>>
): Int? = (calendarios.values.map { it.fimData } +
    excecoes.values.flatMap { porData -> porData.filterValues { it == 1 }.keys }).maxOrNull()

/** Conteúdo publicado até este dia declarava valer até [FIM_DOS_FEEDS_DE_2026]. */
private const val ULTIMO_CONTEUDO_CONHECIDO = 20260808
private const val FIM_DOS_FEEDS_DE_2026 = 20261231

/**
 * Validade de um GTFS baixado antes de o app guardar o `feed_end_date`. Os feeds
 * publicados até 08/08/2026 declaram 31/12/2026; sem isto, quem já tem o arquivo
 * só veria o aviso depois de baixar 25 MB de novo. Conteúdo mais novo: não se sabe.
 */
internal fun fimDeValidadePresumido(contentDateMs: Long?): Int? {
    if (contentDateMs == null) return null
    return FIM_DOS_FEEDS_DE_2026.takeIf { GtfsDateUtil.hoje(contentDateMs) <= ULTIMO_CONTEUDO_CONHECIDO }
}

/**
 * Último dia (YYYYMMDD) da programação quando ela já passou; `null` se ainda vale ou
 * se não há como saber. O último dia ainda é válido. Vale a data que vencer primeiro:
 * a prefeitura estende o calendário por anos, mas só garante até o `feed_end_date`.
 */
internal fun programacaoGtfsVencidaEm(
    fimDeclarado: Int?,
    calendarios: Map<String, GtfsServiceCalendar>,
    excecoes: Map<String, Map<Int, Int>>,
    hoje: Int
): Int? = listOfNotNull(fimDeclarado, ultimaDataDeServico(calendarios, excecoes))
    .minOrNull()
    ?.takeIf { it < hoje }

internal data class FrequenciaGtfsPersistida(
    val serviceId: String,
    val faixa: br.com.riobusrj.data.model.FaixaHorarioGtfs
)

internal object GtfsDateUtil {
    private val fusoRio = TimeZone.getTimeZone("America/Sao_Paulo")

    fun hoje(nowMillis: Long = System.currentTimeMillis()): Int {
        val agora = Calendar.getInstance(fusoRio).apply { timeInMillis = nowMillis }
        return agora.get(Calendar.YEAR) * 10_000 +
            (agora.get(Calendar.MONTH) + 1) * 100 +
            agora.get(Calendar.DAY_OF_MONTH)
    }

    fun parse(valor: String?): Int? {
        val texto = valor?.trim().orEmpty()
        if (!Regex("\\d{8}").matches(texto)) return null
        val data = texto.toIntOrNull() ?: return null
        val ano = data / 10_000
        val mes = (data / 100) % 100
        val dia = data % 100
        if (ano !in 1900..2100 || mes !in 1..12 || dia !in 1..31) return null
        return runCatching {
            GregorianCalendar(fusoRio).apply {
                isLenient = false
                clear()
                set(ano, mes - 1, dia)
                time
            }
        }.getOrNull()?.let { data }
    }

    /** Segunda-feira = 0, domingo = 6, como nas colunas do GTFS. */
    fun diaDaSemana(data: Int): Int {
        val ano = data / 10_000
        val mes = (data / 100) % 100
        val dia = data % 100
        val calendario = GregorianCalendar(fusoRio).apply {
            isLenient = false
            clear()
            set(ano, mes - 1, dia)
        }
        return (calendario.get(Calendar.DAY_OF_WEEK) + 5) % 7
    }
}

internal typealias ExcecoesCalendarioGtfs = Map<String, Map<Int, Int>>

internal fun servicoGtfsAtivo(
    serviceId: String,
    data: Int,
    calendarios: Map<String, GtfsServiceCalendar>,
    excecoes: ExcecoesCalendarioGtfs,
    filtrar: Boolean = calendarios.isNotEmpty() || excecoes.isNotEmpty()
): Boolean {
    if (!filtrar) return true
    val base = calendarios[serviceId]?.ativoNaData(data) ?: false
    return when (excecoes[serviceId]?.get(data)) {
        1 -> true
        2 -> false
        else -> base
    }
}
