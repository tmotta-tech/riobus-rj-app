package br.com.riobusrj

import android.content.SharedPreferences
import br.com.riobusrj.data.local.InstallationIdPreferences
import br.com.riobusrj.data.local.InstallationIdStore
import br.com.riobusrj.data.local.SharedPreferencesInstallationIdPreferences
import br.com.riobusrj.data.network.InstallationIdProvider
import br.com.riobusrj.data.network.HttpClientFactory
import br.com.riobusrj.data.network.withWorkerIdentity
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class WorkerIdentityTest {

    private val cacheDirectories = mutableListOf<File>()

    @After
    fun cleanUpCacheDirectories() {
        cacheDirectories.forEach(File::deleteRecursively)
    }

    @Test
    fun `installation id is generated once and persisted`() {
        var persisted: String? = null
        val preferences = object : InstallationIdPreferences {
            override fun read(): String? = persisted

            override fun write(value: String): Boolean {
                persisted = value
                return true
            }
        }
        val store = InstallationIdStore(preferences)

        val first = store.get()

        assertEquals(first, store.get())
        assertEquals(first, persisted)
        assertTrue(UUID.fromString(first).version() == 4)
    }

    @Test
    fun `failed commit never makes its installation id visible to a later read`() {
        val preferences = CommitFailingSharedPreferences()
        val store = InstallationIdStore(SharedPreferencesInstallationIdPreferences(preferences))

        expectIllegalState { store.get() }
        val failedId = preferences.lastWrittenValue

        assertNull(preferences.getString("id", null))
        val persistedId = store.get()
        assertNotEquals(failedId, persistedId)
        assertEquals(persistedId, preferences.getString("id", null))
    }

    @Test
    fun `invalid and non-v4 stored values are replaced`() {
        val storedValues = listOf("not-a-uuid", "123e4567-e89b-12d3-a456-426614174000")

        storedValues.forEach { storedValue ->
            var persisted = storedValue
            val store = InstallationIdStore(object : InstallationIdPreferences {
                override fun read(): String? = persisted

                override fun write(value: String): Boolean {
                    persisted = value
                    return true
                }
            })

            val result = store.get()

            assertNotEquals(storedValue, result)
            assertEquals(result, persisted)
            assertEquals(4, UUID.fromString(result).version())
        }
    }

    @Test
    fun `concurrent reads share one persisted installation id`() {
        var persisted: String? = null
        val store = InstallationIdStore(object : InstallationIdPreferences {
            override fun read(): String? = persisted

            override fun write(value: String): Boolean {
                persisted = value
                return true
            }
        })
        val executor = Executors.newFixedThreadPool(4)

        try {
            val ids = executor.invokeAll(List(8) { Callable { store.get() } })
                .map { it.get() }

            assertEquals(1, ids.toSet().size)
            assertEquals(ids.first(), persisted)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `worker request receives anonymous installation id regardless of host case`() {
        val original = Request.Builder().url("https://worker.example/veiculos").build()

        val result = original.withWorkerIdentity(
            workerHost = "WORKER.EXAMPLE",
            installationId = TEST_INSTALLATION_ID,
        )

        assertEquals(TEST_INSTALLATION_ID, result.header("X-RioBus-Client"))
    }

    @Test
    fun `worker identity excludes subdomain and ignores port`() {
        val subdomain = Request.Builder().url("https://sub.worker.example/veiculos").build()
        val customPort = Request.Builder().url("https://worker.example:8443/veiculos").build()

        assertNull(subdomain.withWorkerIdentity("worker.example", TEST_INSTALLATION_ID).header("X-RioBus-Client"))
        assertEquals(
            TEST_INSTALLATION_ID,
            customPort.withWorkerIdentity("worker.example", TEST_INSTALLATION_ID)
                .header("X-RioBus-Client"),
        )
    }

    @Test
    fun `non-worker request does not receive installation id`() {
        val original = Request.Builder().url("https://dados.mobilidade.rio/gps/sppo").build()

        val result = original.withWorkerIdentity(
            workerHost = "worker.example",
            installationId = TEST_INSTALLATION_ID,
        )

        assertNull(result.header("X-RioBus-Client"))
    }

    @Test
    fun `client reads provider once for worker request and never for upstream`() {
        val workerHeader = AtomicReference<String?>()
        val upstreamHeader = AtomicReference<String?>()
        val worker = startServer { exchange ->
            workerHeader.set(exchange.requestHeaders.getFirst("X-RioBus-Client"))
            respond(exchange, 200)
        }
        val upstream = startServer { exchange ->
            upstreamHeader.set(exchange.requestHeaders.getFirst("X-RioBus-Client"))
            respond(exchange, 200)
        }
        val calls = AtomicInteger()
        val provider = InstallationIdProvider {
            calls.incrementAndGet()
            TEST_INSTALLATION_ID
        }
        val client = createTestClient(provider, worker.url())

        try {
            client.execute(worker.url())
            client.execute(upstream.url(host = "127.0.0.2"))

            assertEquals(1, calls.get())
            assertEquals(TEST_INSTALLATION_ID, workerHeader.get())
            assertNull(upstreamHeader.get())
        } finally {
            client.cache?.close()
            worker.stop(0)
            upstream.stop(0)
        }
    }

    @Test
    fun `redirect from worker does not leak identity to upstream`() {
        val workerHeader = AtomicReference<String?>()
        val upstreamHeader = AtomicReference<String?>()
        val upstream = startServer { exchange ->
            upstreamHeader.set(exchange.requestHeaders.getFirst("X-RioBus-Client"))
            respond(exchange, 200)
        }
        val worker = startServer { exchange ->
            workerHeader.set(exchange.requestHeaders.getFirst("X-RioBus-Client"))
            exchange.responseHeaders.add("Location", upstream.url(host = "127.0.0.2", path = "final"))
            respond(exchange, 302)
        }
        val calls = AtomicInteger()
        val client = createTestClient(
            provider = InstallationIdProvider {
                calls.incrementAndGet()
                TEST_INSTALLATION_ID
            },
            workerUrl = worker.url(),
        )

        try {
            client.execute(worker.url())

            assertEquals(1, calls.get())
            assertEquals(TEST_INSTALLATION_ID, workerHeader.get())
            assertNull(upstreamHeader.get())
        } finally {
            client.cache?.close()
            worker.stop(0)
            upstream.stop(0)
        }
    }

    private fun createTestClient(
        provider: InstallationIdProvider,
        workerUrl: String,
    ): OkHttpClient = HttpClientFactory.create(
        cacheDirectory = Files.createTempDirectory("riobus-http-test").toFile()
            .also(cacheDirectories::add),
        installationIdProvider = provider,
        workerUrl = workerUrl,
    )

    private fun OkHttpClient.execute(url: String) {
        newCall(Request.Builder().url(url).build()).execute().use { response ->
            assertTrue(response.isSuccessful)
        }
    }

    private fun startServer(handler: (HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress(0), 0).apply {
            createContext("/") { exchange -> handler(exchange) }
            start()
        }

    private fun HttpServer.url(host: String = "127.0.0.1", path: String = ""): String =
        "http://$host:${address.port}/$path"

    private fun respond(exchange: HttpExchange, status: Int) {
        exchange.sendResponseHeaders(status, -1)
        exchange.close()
    }

    private inline fun expectIllegalState(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
        }
    }

    private class CommitFailingSharedPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        private val commitResults = ArrayDeque(listOf(false, true, true))
        var lastWrittenValue: String? = null

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            values[key] as? MutableSet<String> ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val updates = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clear = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = update(key, value)

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = update(key, values)

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = update(key, value)

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = update(key, value)

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = update(key, value)

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = update(key, value)

            override fun remove(key: String?): SharedPreferences.Editor {
                key?.let(removals::add)
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clear = true
                return this
            }

            override fun commit(): Boolean {
                applyChanges()
                return commitResults.removeFirstOrNull() ?: true
            }

            override fun apply() = applyChanges()

            private fun update(key: String?, value: Any?): SharedPreferences.Editor {
                if (key != null) {
                    updates[key] = value
                    if (key == "id" && value is String) lastWrittenValue = value
                }
                return this
            }

            private fun applyChanges() {
                if (clear) values.clear()
                removals.forEach(values::remove)
                values.putAll(updates)
            }
        }
    }

    private companion object {
        const val TEST_INSTALLATION_ID = "123e4567-e89b-42d3-a456-426614174000"
    }
}
