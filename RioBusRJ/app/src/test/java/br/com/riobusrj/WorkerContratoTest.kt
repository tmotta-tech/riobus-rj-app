package br.com.riobusrj

import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.source.WorkerParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lê a mesma fixture que o teste `contrato-veiculos.test.ts` do Worker gera a partir
 * do código real de `/veiculos`. Se o Worker mudar o formato, um dos dois lados quebra.
 */
class WorkerContratoTest {

    private val fixture: String by lazy {
        val relativo = "cloudflare-worker/test/fixtures/contrato-veiculos-v1.json"
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, relativo) }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("fixture de contrato não encontrada: $relativo")
    }

    @Test
    fun `todo campo emitido pelo Worker e conhecido pelo app`() {
        val estrito = Json { ignoreUnknownKeys = false }
        val raiz = Json.parseToJsonElement(fixture).jsonObject

        assertEquals("1", raiz.getValue("schemaVersion").toString())
        raiz.getValue("veiculos").jsonArray.forEach {
            estrito.decodeFromJsonElement(WorkerParser.Dto.serializer(), it)
        }
        raiz.getValue("statusFontes").jsonObject.values.forEach {
            estrito.decodeFromJsonElement(WorkerParser.StatusFonteDto.serializer(), it)
        }
    }

    @Test
    fun `fixture do Worker vira o modelo esperado`() {
        val resultado = WorkerParser.parse(fixture, agoraMs = 0L)

        assertTrue(resultado.falhas.isEmpty())
        assertEquals(listOf(Fonte.SPPO, Fonte.BRT, Fonte.DETRO, Fonte.DETRO), resultado.veiculos.map { it.fonte })
        val detro = resultado.veiculos.filter { it.fonte == Fonte.DETRO }
        assertEquals(listOf(161010000L, 161010000L), detro.map { it.rotaId })
        assertEquals("volta", detro.first().sentido)
        assertEquals(null, resultado.veiculos[1].direcaoGraus)
        assertEquals(EstadoFonte.FRESH, resultado.statusFontes.getValue(Fonte.SPPO).estado)
        assertEquals(EstadoFonte.STALE, resultado.statusFontes.getValue(Fonte.BRT).estado)
        assertEquals(1_789_995_605_000L, resultado.statusFontes.getValue(Fonte.DETRO).dadosEmMs)
        assertTrue(resultado.veiculos.all { it.recebidoEmMs == 1_790_000_000_000L })
    }
}
