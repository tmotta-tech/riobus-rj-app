package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.repository.CatalogoIntegridade
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogoIntegridadeTest {
    private fun catalogo(total: Int): List<LinhaDetro> = List(total) { i ->
        LinhaDetro(
            idInterno = i.toLong() + 1,
            idEmpresa = 1300 + (i % 62),
            codigoComercial = "L$i",
            descricao = "L$i ORIGEM - DESTINO SA",
            cnpjOperadora = ""
        )
    }

    @Test
    fun `queda de 590 para 507 linhas nao substitui cache bom`() {
        assertFalse(CatalogoIntegridade.deveSubstituir(catalogo(590), catalogo(507)))
    }

    @Test
    fun `primeiro catalogo consistente pode ser salvo`() {
        assertTrue(CatalogoIntegridade.deveSubstituir(emptyList(), catalogo(507)))
    }

    @Test
    fun `pequena alteracao confirmada pode substituir`() {
        assertTrue(CatalogoIntegridade.deveSubstituir(catalogo(507), catalogo(500)))
    }
}
