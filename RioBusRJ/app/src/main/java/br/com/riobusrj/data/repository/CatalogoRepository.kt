package br.com.riobusrj.data.repository

import android.content.Context
import androidx.core.util.AtomicFile
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.source.DetroNormalizador
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.OutputStreamWriter

/**
 * Catálogo de linhas DETRO servido pelo Worker, com cache em disco.
 *
 * O catálogo muda pouco (recomendação 1.6: "cacheie o catálogo") — baixamos
 * uma vez e revalidamos no máximo 1x por semana, ou sob demanda (pull-to-refresh).
 * Isso poupa dados móveis e deixa a busca de linhas instantânea/offline.
 *
 * Cache em arquivo interno do app (Context.filesDir): área privada, não legível
 * por outros apps, e são só dados públicos de linhas (nada sensível).
 */
class CatalogoRepository(
    private val context: Context,
    private val client: OkHttpClient
) : CatalogoRepo {

    // v3 invalida os catálogos que podiam aceitar uma resposta parcial da origem.
    private val cacheFile: File get() = File(context.filesDir, "catalogo_detro_v3.tsv")

    companion object {
        private const val VALIDADE_MS = 7L * 24 * 60 * 60 * 1000 // 7 dias
        private const val MAX_LINHAS_CACHE = 20_000               // sanidade

        internal fun instanteCache(
            geradoEm: Long,
            catalogoVencido: Boolean,
            agora: Long
        ): Long = if (catalogoVencido || geradoEm <= 0) 0L else geradoEm.coerceAtMost(agora)
    }

    private data class CatalogoBaixado(
        val linhas: List<LinhaDetro>,
        val geradoEm: Long,
        val catalogoVencido: Boolean
    )

    /** Lê do cache se válido; senão baixa da rede. Nunca lança — devolve o que der. */
    override suspend fun obterCatalogo(forcarRede: Boolean): List<LinhaDetro> =
        withContext(Dispatchers.IO) {
            val bruto = if (!forcarRede) {
                lerCache() ?: baixarComFallback(forcarRede = false)
            } else {
                baixarComFallback(forcarRede = true)
            }
            // Corrige somente duplicatas anômalas em que a API omitiu o código.
            DetroNormalizador.normalizar(bruto)
        }

    private fun baixarComFallback(forcarRede: Boolean): List<LinhaDetro> {
        val anterior = lerCache(ignorarValidade = true).orEmpty()
        val daRede = baixarTudo(forcarRede)
        return if (CatalogoIntegridade.deveSubstituir(anterior, daRede.linhas)) {
            gravarCache(daRede)
            daRede.linhas
        } else {
            // Rede falhou ou trouxe recorte parcial → preserva o último bom.
            anterior
        }
    }

    /** true se o cache não existe ou passou da validade (usado no auto-sync em Wi-Fi). */
    override suspend fun cacheVencido(): Boolean = withContext(Dispatchers.IO) {
        !cacheFile.exists() ||
            System.currentTimeMillis() - instanteGravadoNoCache(cacheFile) > VALIDADE_MS
    }

    /** O catálogo vem só do Worker; sem ele (como na versão pública), a lista fica vazia. */
    private fun baixarTudo(forcarRede: Boolean): CatalogoBaixado =
        DetroCatalogoWorker.baixar(client, forcarRede)
            ?.takeIf { it.linhas.isNotEmpty() }
            ?.let { CatalogoBaixado(it.linhas, it.geradoEm, it.catalogoVencido) }
            ?: CatalogoBaixado(emptyList(), 0L, catalogoVencido = true)

    // ---- cache TSV simples (sem reflexão, sem dependência extra) ----

    private fun lerCache(ignorarValidade: Boolean = false): List<LinhaDetro>? {
        val f = cacheFile
        if (!f.exists()) return null
        if (!ignorarValidade && System.currentTimeMillis() - instanteGravadoNoCache(f) > VALIDADE_MS) return null
        return try {
            f.useLines { seq ->
                seq.take(MAX_LINHAS_CACHE).mapNotNull { l ->
                    val p = l.split('\t')
                    if (p.size < 5) return@mapNotNull null
                    LinhaDetro(
                        idInterno = p[0].toLongOrNull() ?: return@mapNotNull null,
                        idEmpresa = p[1].toIntOrNull() ?: return@mapNotNull null,
                        codigoComercial = p[2],
                        descricao = p[3],
                        cnpjOperadora = p[4]
                    )
                }.toList()
            }.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun instanteGravadoNoCache(arquivo: File): Long = try {
        arquivo.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.readLine()
                ?.takeIf { it.startsWith("#geradoEm\t") }
                ?.substringAfter('\t')
                ?.toLongOrNull()
        } ?: arquivo.lastModified()
    } catch (_: Exception) {
        arquivo.lastModified()
    }

    private fun gravarCache(catalogo: CatalogoBaixado) {
        val arquivo = AtomicFile(cacheFile)
        var stream: java.io.FileOutputStream? = null
        try {
            stream = arquivo.startWrite()
            val w = OutputStreamWriter(stream, Charsets.UTF_8).buffered()
            val instante = instanteCache(
                geradoEm = catalogo.geradoEm,
                catalogoVencido = catalogo.catalogoVencido,
                agora = System.currentTimeMillis()
            )
            w.appendLine("#geradoEm\t$instante")
            for (l in catalogo.linhas) {
                fun campo(valor: String) = valor.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
                w.appendLine(
                    "${l.idInterno}\t${l.idEmpresa}\t${campo(l.codigoComercial)}\t" +
                        "${campo(l.descricao)}\t${campo(l.cnpjOperadora)}"
                )
            }
            w.flush()
            arquivo.finishWrite(stream)
            stream = null
        } catch (_: Exception) {
            stream?.let(arquivo::failWrite)
        }
    }
}
