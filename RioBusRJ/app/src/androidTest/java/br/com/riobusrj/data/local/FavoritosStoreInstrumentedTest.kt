package br.com.riobusrj.data.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FavoritosStoreInstrumentedTest {
    @Test
    fun salvarTemaSoReemiteAProjecaoDoTema() = runBlocking {
        val contexto = InstrumentationRegistry.getInstrumentation().targetContext
        val store = FavoritosStore(contexto)
        val temaInicial = store.tema.first()
        val contagens = List(5) { AtomicInteger() }
        val jobs = listOf(
            contar(store.favoritos, contagens[0]),
            contar(store.ocultarInativos, contagens[1]),
            contar(store.tema, contagens[2]),
            contar(store.mostrarNomes, contagens[3]),
            contar(store.alertas, contagens[4])
        )

        try {
            withTimeout(5_000) {
                while (contagens.any { it.get() == 0 }) delay(20)
            }
            val antes = contagens.map(AtomicInteger::get)
            val novoTema = if (temaInicial == "claro") "escuro" else "claro"

            store.salvarTema(novoTema)
            withTimeout(5_000) {
                while (contagens[2].get() == antes[2]) delay(20)
            }
            delay(300)

            assertEquals(antes[2] + 1, contagens[2].get())
            contagens.indices.filter { it != 2 }.forEach { indice ->
                assertEquals("projecao $indice reemitiu", antes[indice], contagens[indice].get())
            }
        } finally {
            jobs.forEach { it.cancelAndJoin() }
            store.salvarTema(temaInicial)
        }
    }

    private fun <T> CoroutineScope.contar(flow: Flow<T>, contador: AtomicInteger): Job =
        launch(Dispatchers.Default) {
            flow.collect { contador.incrementAndGet() }
        }
}
