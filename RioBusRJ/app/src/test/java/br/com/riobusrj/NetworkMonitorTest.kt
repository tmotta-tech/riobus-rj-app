package br.com.riobusrj

import br.com.riobusrj.util.CapacidadesRede
import br.com.riobusrj.util.estadoDeRede
import br.com.riobusrj.util.reconciliarRedes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regressão do relato de 27/08: com a tela apagada, o app ficava preso em
 * "sem conexão" e só voltava sendo reiniciado.
 *
 * A causa não estava aqui, e sim nos callbacks re-consultando
 * `cm.activeNetwork` — estado global que chega atrasado — em vez de usarem o
 * `NetworkCapabilities` que recebem. O recalculado saía "desconectado" de novo,
 * `distinctUntilChanged` engolia por ser igual, e sem outro callback não havia
 * volta. Estes testes fixam a regra de decisão, agora pura.
 */
class NetworkMonitorTest {

    private val wifi = CapacidadesRede(temInternet = true, medida = false)
    private val movel = CapacidadesRede(temInternet = true, medida = true)

    @Test
    fun `sem rede alguma e desconectado e tratado como medido`() {
        val estado = estadoDeRede(emptyList())
        assertFalse(estado.conectado)
        // Pessimista de proposito: sem saber, nao vale gastar dados do usuario.
        assertTrue(estado.medida)
    }

    @Test
    fun `uma rede com internet basta para considerar conectado`() {
        assertTrue(estadoDeRede(listOf(movel)).conectado)
    }

    @Test
    fun `rede sem internet nao conecta`() {
        val semInternet = CapacidadesRede(temInternet = false, medida = false)
        assertFalse(estadoDeRede(listOf(semInternet)).conectado)
    }

    @Test
    fun `havendo Wi-Fi junto do movel, nao trata como rede medida`() {
        // O trafego tende a ir pelo Wi-Fi; dobrar o intervalo aqui puniria sem motivo.
        assertEquals(false, estadoDeRede(listOf(movel, wifi)).medida)
    }

    @Test
    fun `so movel continua sendo rede medida`() {
        assertTrue(estadoDeRede(listOf(movel)).medida)
    }

    @Test
    fun `rede sem internet nao interfere no calculo de medida`() {
        val inutil = CapacidadesRede(temInternet = false, medida = false)
        assertTrue(estadoDeRede(listOf(movel, inutil)).medida)
    }

    // --- reconciliação: o que faltava na correção de 27/08 ---

    @Test
    fun `rede que o sistema nao conhece mais sai do mapa`() {
        // Com o processo congelado em segundo plano o onLost do Wi-Fi pode não
        // chegar. Consultar o sistema é o que desfaz isso.
        val vivas = mapOf("movel" to movel)
        val reconciliado = reconciliarRedes(mapOf("wifi" to wifi, "movel" to movel)) { vivas[it] }
        assertEquals(mapOf("movel" to movel), reconciliado)
    }

    @Test
    fun `Wi-Fi fantasma deixava dados moveis passarem por rede nao medida`() {
        // O sintoma concreto: intervalo rápido de polling e liberação do
        // download de ~25 MB do GTFS no plano de dados do usuário.
        val comFantasma = mapOf("wifi" to wifi, "movel" to movel)
        assertFalse(estadoDeRede(comFantasma.values).medida)

        val real = mapOf("movel" to movel)
        assertTrue(estadoDeRede(reconciliarRedes(comFantasma) { real[it] }.values).medida)
    }

    @Test
    fun `capacidades da rede viva sao atualizadas, nao apenas preservadas`() {
        // Um Wi-Fi que passou a ser tarifado precisa refletir isso.
        val agoraMedido = wifi.copy(medida = true)
        val reconciliado = reconciliarRedes(mapOf("wifi" to wifi)) { agoraMedido }
        assertEquals(mapOf("wifi" to agoraMedido), reconciliado)
    }

    @Test
    fun `reconciliar sem nenhuma mudanca nao mexe no mapa`() {
        val conhecidas = mapOf("wifi" to wifi, "movel" to movel)
        assertEquals(conhecidas, reconciliarRedes(conhecidas) { conhecidas[it] })
    }

    @Test
    fun `so vira sem conexao quando o sistema nega TODAS as redes`() {
        // Este é o cenário que a regra "só adicionar" queria evitar. Continua
        // evitado: uma rede que o sistema confirma basta para seguir conectado.
        val soMovel = mapOf("movel" to movel)
        assertTrue(estadoDeRede(reconciliarRedes(mapOf("wifi" to wifi, "movel" to movel)) { soMovel[it] }.values).conectado)
        assertFalse(estadoDeRede(reconciliarRedes(mapOf("wifi" to wifi)) { null }.values).conectado)
    }
}
