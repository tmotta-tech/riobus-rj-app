package br.com.riobusrj.ui.theme

import br.com.riobusrj.R
import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Tipografia do handoff. Três famílias com papéis distintos:
 *  - Manrope (variável) para texto de interface;
 *  - Barlow 700/800 para rótulos de estado, títulos de folha e códigos de linha;
 *  - JetBrains Mono 500/700 para números, horários e prefixos.
 *
 * Manrope é um arquivo variável: as instâncias por peso saem de `variationSettings`
 * (API 26+). Abaixo disso o Compose cai no negrito sintético, que é aceitável
 * porque só os pesos 700/800 aparecem em textos curtos.
 */
@OptIn(ExperimentalTextApi::class)
private fun manrope(peso: Int) = Font(
    resId = R.font.manrope,
    weight = FontWeight(peso),
    variationSettings = FontVariation.Settings(FontVariation.weight(peso))
)

val RioBusUiFont = FontFamily(
    manrope(400), manrope(500), manrope(600), manrope(700), manrope(800)
)

val RioBusDisplayFont = FontFamily(
    Font(R.font.barlow_bold, FontWeight.Bold),
    Font(R.font.barlow_extrabold, FontWeight.ExtraBold)
)

val RioBusMetricFont = FontFamily(
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold)
)

/** Recorta o espaço extra que o Compose reserva acima/abaixo em textos de 1 linha. */
private val Justo = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

/**
 * Papéis nomeados do handoff. A UI referencia estes estilos em vez de recompor
 * fonte + peso + tamanho em cada tela — é o que mantém as telas consistentes.
 */
object RioBusType {

    // ---- Barlow: rótulos de estado, títulos de folha, códigos de linha ----

    /** "AO VIVO", "SEM CONEXÃO", "BUSCANDO" — sempre em maiúsculas. */
    val rotuloEstado = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.Bold,
        fontSize = 13.sp, lineHeight = 13.sp, letterSpacing = 0.08.em,
        lineHeightStyle = Justo
    )

    /** Título de folha inferior ("Escolher linhas", "Opções"). */
    val tituloFolha = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = 0.01.em
    )

    /** Título de cartão de estado vazio ("Nenhuma linha ainda"). */
    val tituloEstado = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 21.sp, lineHeight = 26.sp, letterSpacing = 0.01.em
    )

    /** Badge do código na folha de detalhe (66 dp). */
    val badgeDetalhe = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 20.sp, lineHeight = 20.sp, lineHeightStyle = Justo
    )

    /** Badge do código no cartão do mapa (62 dp). */
    val badgeCartao = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 19.sp, lineHeight = 19.sp, lineHeightStyle = Justo
    )

    /** Badge do código na lista do seletor (52 × 34). */
    val badgeLista = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 15.sp, lineHeight = 15.sp, lineHeightStyle = Justo
    )

    /** Badge do código no chip do cabeçalho (46 × 26). */
    val badgeChip = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 14.sp, lineHeight = 14.sp, lineHeightStyle = Justo
    )

    /** Mesmo chip, para rótulos longos como "BRT 22". */
    val badgeChipLongo = badgeChip.copy(fontSize = 13.sp, lineHeight = 13.sp)

    /** Sufixo da operadora dentro do badge ("DETRO", "SMTR"). */
    val badgeOperadora = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.SemiBold,
        fontSize = 8.5.sp, lineHeight = 13.sp, letterSpacing = 0.1.em
    )

    // ---- Manrope: títulos e corpo ----

    /** Título da folha de detalhe (origem × destino). */
    val tituloDetalhe = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 17.sp, lineHeight = 21.sp
    )

    /** Título do cartão do veículo no mapa. */
    val tituloCartao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 15.sp, lineHeight = 19.sp
    )

    /** Título de item da lista de linhas. */
    val tituloItem = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 14.sp, lineHeight = 18.sp
    )

    /** Título de cartão de opção / faixa. */
    val tituloOpcao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 13.5.sp, lineHeight = 18.sp
    )

    /** Corpo de 13 sp — texto do cartão de primeiro uso. */
    val corpo = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 13.sp, lineHeight = 20.sp
    )

    /** Subtítulo do cartão do veículo. */
    val corpoCartao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp, lineHeight = 17.sp
    )

    /** Subtítulo de item / opção. */
    val corpoPequeno = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 11.sp, lineHeight = 16.sp
    )

    /** Rótulo ao lado do badge no chip do cabeçalho ("0 no ar"). */
    val rotuloChip = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp, lineHeight = 10.sp, lineHeightStyle = Justo
    )

    /** Rótulo de métrica: "VELOCIDADE", "ÚLTIMO PING". */
    val rotuloMetrica = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.SemiBold,
        fontSize = 9.sp, lineHeight = 14.sp, letterSpacing = 0.12.em
    )

    /** Cabeçalho de grupo da lista: "BRT", "ÔNIBUS DO RIO". */
    val cabecalhoGrupo = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.14.em
    )

    /** Texto de botão principal. */
    val botao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 14.sp, lineHeight = 14.sp, lineHeightStyle = Justo
    )

    /** Texto de botão pequeno ("Atualizar", "Tentar"). */
    val botaoPequeno = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 12.sp, lineHeight = 12.sp, lineHeightStyle = Justo
    )

    /** Linha de ação secundária ("Recolher opções"). */
    val acao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp, lineHeight = 17.sp
    )

    /** Rodapé de exceção do cartão do veículo. */
    val notaRodape = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp, lineHeight = 16.sp
    )

    /** Unidade ao lado do número ("km/h", "min"). */
    val unidade = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 12.sp, lineHeightStyle = Justo
    )

    val unidadePequena = unidade.copy(fontSize = 11.sp, lineHeight = 11.sp)

    // ---- JetBrains Mono: números, horários, prefixos ----

    /** Hora no cabeçalho do mapa. */
    val relogio = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Medium,
        fontSize = 10.sp, lineHeight = 10.sp, lineHeightStyle = Justo
    )

    /** Contador da folha ("3 / 10") e dicas numéricas. */
    val contador = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp, lineHeight = 14.sp
    )

    /** Prefixo · empresa no cabeçalho do detalhe; data do catálogo. */
    val monoCorpo = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp, lineHeight = 17.sp
    )

    /** Segmento de intervalo ("15 s"). */
    val monoSegmento = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Bold,
        fontSize = 13.sp, lineHeight = 13.sp, lineHeightStyle = Justo
    )

    /** Valor da faixa de sentido ("35° NE"). */
    val monoFaixa = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Bold,
        fontSize = 14.sp, lineHeight = 18.sp
    )

    /** Valor das três colunas do cartão do mapa. */
    val valorCartao = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Bold,
        fontSize = 17.sp, lineHeight = 22.sp
    )

    // ---- rodadas 2 a 4 ----

    /** Título das telas cheias ("Escolher linhas", "Configurações"): Barlow 800 22. */
    val tituloTela = TextStyle(
        fontFamily = RioBusDisplayFont, fontWeight = FontWeight.ExtraBold,
        fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = 0.01.em
    )

    /** Idade do dado ao lado do estado do cabeçalho ("· atualizado há 8 s"). */
    val idadeDado = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp, lineHeight = 14.sp
    )

    /** Contagem de veículos no chip do cabeçalho e contadores "3/10". */
    val contagemChip = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Bold,
        fontSize = 12.sp, lineHeight = 12.sp, lineHeightStyle = Justo
    )

    /** "Todas" do primeiro chip. */
    val rotuloTodas = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 12.5.sp, lineHeight = 12.5.sp, lineHeightStyle = Justo
    )

    /** Rótulo de seção das telas cheias: "NO MAPA", "FAVORITAS", "MAPA". */
    val rotuloSecao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 10.5.sp, lineHeight = 13.sp, letterSpacing = 0.14.em
    )

    /** Dica ao lado do rótulo de seção ("toque longo para reordenar"). */
    val dicaSecao = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 11.sp, lineHeight = 13.sp
    )

    /** Título de linha de configuração: Manrope 700 14,5. */
    val tituloConfig = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 14.5.sp, lineHeight = 19.sp
    )

    /** Subtítulo de linha de configuração: Manrope 500 12. */
    val subConfig = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 17.sp
    )

    /** Subtítulo numérico de configuração ("1 284 linhas · 21/08"). */
    val subConfigMono = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Medium,
        fontSize = 12.sp, lineHeight = 17.sp
    )

    /** Pílula de filtro por sistema e botões com contorno: Manrope 700 12,5–13. */
    val pilula = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 12.5.sp, lineHeight = 12.5.sp, lineHeightStyle = Justo
    )

    /** Texto do campo de busca: Manrope 15. */
    val busca = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp, lineHeight = 20.sp
    )

    /** Botão principal de 54 dp do rodapé do seletor. */
    val botaoGrande = TextStyle(
        fontFamily = RioBusUiFont, fontWeight = FontWeight.Bold,
        fontSize = 15.sp, lineHeight = 15.sp, lineHeightStyle = Justo
    )

    /** Valor da grade 2 × 2 da folha de detalhe. */
    val valorMetrica = TextStyle(
        fontFamily = RioBusMetricFont, fontWeight = FontWeight.Bold,
        fontSize = 22.sp, lineHeight = 29.sp
    )
}

/**
 * Material 3 continua atendido para os componentes prontos (Snackbar, AlertDialog,
 * Switch); as telas do redesenho usam `RioBusType` diretamente.
 */
val Typography = Typography(
    bodyLarge = RioBusType.corpo.copy(fontSize = 14.sp, lineHeight = 21.sp),
    bodyMedium = RioBusType.corpo,
    bodySmall = RioBusType.corpoPequeno,
    titleLarge = RioBusType.tituloEstado,
    titleMedium = RioBusType.tituloCartao,
    titleSmall = RioBusType.tituloOpcao,
    labelLarge = RioBusType.botao,
    labelMedium = RioBusType.cabecalhoGrupo,
    labelSmall = RioBusType.rotuloMetrica,
    headlineSmall = RioBusType.tituloFolha
)
