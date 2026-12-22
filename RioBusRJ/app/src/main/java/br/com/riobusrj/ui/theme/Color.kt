package br.com.riobusrj.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Tokens do handoff. A paleta é estática (não segue o Material You): a
 * identidade do app depende do par mapa/folha e da cor por linha, que
 * perderiam contraste se fossem derivadas do papel de parede.
 */
data class RioBusTokens(
    // superfícies
    val surfaceMap: Color,
    val sheet: Color,
    val card: Color,
    val cardAlt: Color,
    val cardAlt2: Color,
    /** Badge de uma linha sem veículos no ar — sem cor, porque não há o que colorir. */
    val badgeNeutro: Color,
    // texto e traços
    val ink: Color,
    val inkOn: Color,
    /** Fundo do cabeçalho flutuante do mapa. */
    val headerSurface: Color,
    val onHeaderSurface: Color,
    /** Botão principal de 52 dp — escuro no claro, claro no escuro. */
    val botaoPrimario: Color,
    val onBotaoPrimario: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val border: Color,
    val borderStrong: Color,
    val divider: Color,
    // véus
    /** Sobre o mapa no primeiro uso. */
    val veil: Color,
    /** Atrás das folhas inferiores. */
    val scrim: Color,
    // estado ao vivo
    val live: Color = Color(0xFF5CCC85),
    /** Verde de confirmação (ícone de sinal, "atrás" recente). */
    val ok: Color,
    // estado de alerta (âmbar)
    /** Fundo do cabeçalho do mapa em alerta. */
    val alertHeader: Color,
    /** Texto e ícones sobre `alertHeader`. */
    val alertOnHeader: Color,
    /** Faixa logo abaixo do cabeçalho. */
    val alertSurface: Color,
    val alertOnSurface: Color,
    val alertOnSurfaceVariant: Color,
    val alertBorder: Color,
    /** Botão "Tentar" da faixa. */
    val alertAction: Color,
    val alertOnAction: Color,
    /** Rodapé âmbar do cartão do veículo. */
    val alertFooter: Color,
    /** Cor de destaque do próprio alerta (bordas de métrica, ponto do cabeçalho). */
    val alert: Color = Color(0xFFE0A93F),
    // rodada 2: cabeçalho numa superfície só
    /** Idade do dado e contagem zerada sobre o cabeçalho. */
    val onHeaderSecondary: Color = Color(0xFFA39D96),
    /** Fundo do chip de linha dentro do cabeçalho. */
    val chipSurface: Color = Color(0xFF2A2622),
    /** Badge de linha sem veículos sobre o cabeçalho. */
    val badgeNeutroHeader: Color = Color(0xFF3A3530),
    // rodada 4: telas cheias (seletor e configurações)
    /** Fundo das telas cheias. */
    val tela: Color = Color(0xFFF4F1EB),
    /** Aviso suave (limite de linhas). */
    val avisoFundo: Color = Color(0xFFFBEBD0),
    val avisoTexto: Color = Color(0xFF7A4A08),
    /** Linha de "nova versão" nas configurações. */
    val novidadeFundo: Color = Color(0x121DBBF0),
    val novidadeIcone: Color = Color(0xFF0E86B0),
    /** Trecho buscado destacado a 22% na cor 1. */
    val destaqueBusca: Color = Color(0x38F0751D),
)

val RioBusLightTokens = RioBusTokens(
    surfaceMap = Color(0xFFF4F1EB),
    sheet = Color(0xFFF7F5F0),
    card = Color.White,
    cardAlt = Color(0xFFEFEBE4),
    cardAlt2 = Color(0xFFE5E0D8),
    badgeNeutro = Color(0xFFEFEBE4),
    ink = Color(0xFF1A1714),
    inkOn = Color(0xFFF4F1EB),
    headerSurface = Color(0xFF1A1714),
    onHeaderSurface = Color(0xFFF4F1EB),
    botaoPrimario = Color(0xFF1A1714),
    onBotaoPrimario = Color(0xFFF4F1EB),
    textSecondary = Color(0xFF665E57),
    textMuted = Color(0xFF746B63),
    border = Color(0x1A1A1714),
    borderStrong = Color(0xFF1A1714),
    divider = Color(0x141A1714),
    veil = Color(0x8CF4F1EB),
    scrim = Color(0x521A1714),
    ok = Color(0xFF2E7D32),
    alertHeader = Color(0xFF8A5A12),
    alertOnHeader = Color(0xFFFFE9C2),
    alertSurface = Color(0xFFFFF4E0),
    alertOnSurface = Color(0xFF5C3B08),
    alertOnSurfaceVariant = Color(0xFF8A6A2E),
    alertBorder = Color(0x478A5A12),
    alertAction = Color(0xFF8A5A12),
    alertOnAction = Color(0xFFFFE9C2),
    alertFooter = Color(0xFFFDF8EF),
)

val RioBusDarkTokens = RioBusTokens(
    surfaceMap = Color(0xFF242F3E),
    sheet = Color(0xFF111820),
    card = Color(0xFF151D27),
    cardAlt = Color(0xFF1B2430),
    cardAlt2 = Color(0xFF2B3644),
    badgeNeutro = Color(0xFF2B3644),
    ink = Color(0xFFE8EEF5),
    inkOn = Color(0xFF1A1714),
    headerSurface = Color(0xFF111820),
    onHeaderSurface = Color(0xFFE8EEF5),
    botaoPrimario = Color(0xFFF4F1EB),
    onBotaoPrimario = Color(0xFF1A1714),
    textSecondary = Color(0xFF8A94A3),
    textMuted = Color(0xFF7C8693),
    border = Color(0x17FFFFFF),
    borderStrong = Color(0xFFE8EEF5),
    divider = Color(0x14FFFFFF),
    veil = Color(0x800A0E14),
    scrim = Color(0x99000000),
    ok = Color(0xFF5CCC85),
    alertHeader = Color(0xFF3A2A0E),
    alertOnHeader = Color(0xFFF0C878),
    alertSurface = Color(0xFF221A0B),
    alertOnSurface = Color(0xFFF5DFB0),
    alertOnSurfaceVariant = Color(0xFFC2A163),
    alertBorder = Color(0x47E0A93F),
    alertAction = Color(0xFFE0A93F),
    alertOnAction = Color(0xFF291D06),
    alertFooter = Color(0xFF1D1A11),
    onHeaderSecondary = Color(0xFF8A94A3),
    chipSurface = Color(0xFF1B2430),
    badgeNeutroHeader = Color(0xFF2B3644),
    tela = Color(0xFF0E141B),
    avisoFundo = Color(0xFF3A2A0E),
    avisoTexto = Color(0xFFF0C878),
    novidadeFundo = Color(0x1438CDFF),
    novidadeIcone = Color(0xFF38CDFF),
    destaqueBusca = Color(0x47FF8B38),
)
