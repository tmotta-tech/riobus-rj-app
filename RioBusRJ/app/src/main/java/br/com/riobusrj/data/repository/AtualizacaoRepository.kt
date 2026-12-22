package br.com.riobusrj.data.repository

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.network.HttpClientFactory
import br.com.riobusrj.data.network.HttpStatusException
import br.com.riobusrj.data.network.getStringCapped
import br.com.riobusrj.update.AtualizacaoDownloadPolicy
import br.com.riobusrj.update.AtualizacaoManifesto
import br.com.riobusrj.update.AtualizacaoManifestoParser
import br.com.riobusrj.update.AtualizacaoPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Fala com o contrato de autoatualização do Worker (`/app/versao` e
 * `/app/apk/<sha256>.apk`) e faz a verificação de segurança do APK baixado.
 *
 * Nada aqui decide SE deve baixar ou instalar — isso é [br.com.riobusrj.update.AtualizacaoPolicy].
 * Esta classe só executa: buscar manifesto, baixar com retomada, e confirmar
 * que o arquivo é exatamente o que o manifesto prometeu.
 */
class AtualizacaoRepository(private val context: Context, client: OkHttpClient) {

    private val client: OkHttpClient = HttpClientFactory.paraDownloadGrande(client)

    private val diretorioAtualizacoes: File
        get() = File(context.noBackupFilesDir, "updates").apply { mkdirs() }

    fun arquivoFinal(versionCode: Int): File =
        File(diretorioAtualizacoes, "riobus-$versionCode.apk")

    private fun arquivoParcial(versionCode: Int): File =
        File(diretorioAtualizacoes, "riobus-$versionCode.apk.part")

    /**
     * @return o manifesto validado, `null` quando o servidor respondeu 503
     * ("nenhuma versão publicada" — não é erro), ou lança [IOException] em
     * qualquer outra falha de rede para o chamador decidir se tenta de novo.
     */
    suspend fun buscarManifesto(): AtualizacaoManifesto? = withContext(Dispatchers.IO) {
        if (BuildConfig.WORKER_URL.isBlank()) return@withContext null
        val url = BuildConfig.WORKER_URL.toHttpUrl().newBuilder()
            .addPathSegment("app")
            .addPathSegment("versao")
            .build()
        val bruto = try {
            client.getStringCapped(url.toString(), forceNetwork = true)
        } catch (e: HttpStatusException) {
            if (e.statusCode == 503) return@withContext null else throw e
        }
        AtualizacaoManifestoParser.parse(bruto, BuildConfig.WORKER_URL)
    }

    /**
     * Baixa (com retomada via `Range`) para um arquivo `.part`, publica como
     * arquivo final só quando o tamanho bate com o manifesto, e devolve o
     * arquivo final — ainda SEM verificação de hash/assinatura, feita à parte
     * para o worker poder reportar cada etapa separadamente.
     */
    suspend fun baixar(
        manifesto: AtualizacaoManifesto,
        onProgresso: suspend (Int) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val parcial = arquivoParcial(manifesto.versionCode)
        val decisao = AtualizacaoDownloadPolicy.decidirResumo(parcial.length(), manifesto.size)
        if (decisao.descartarParcial && parcial.exists()) parcial.delete()
        val offsetPedido = if (decisao.descartarParcial) 0L else decisao.offsetBytes

        val requestBuilder = Request.Builder().url(manifesto.url).get()
        if (offsetPedido > 0) requestBuilder.header("Range", "bytes=$offsetPedido-")

        client.newCall(requestBuilder.build()).execute().use { response ->
            val retomando = offsetPedido > 0 && response.code == 206
            // Servidor sem suporte a Range (ou parcial ficou órfão de outra
            // versão): ele manda 200 com o corpo inteiro — reinicia do zero.
            if (offsetPedido > 0 && !retomando) parcial.delete()
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} ao baixar atualização")
            }
            val body = response.body ?: throw IOException("Resposta vazia ao baixar atualização")
            var totalEscrito = if (retomando) offsetPedido else 0L
            var ultimoPercentualReportado = -1
            FileOutputStream(parcial, retomando).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val lidos = input.read(buffer)
                        if (lidos < 0) break
                        totalEscrito += lidos
                        if (AtualizacaoDownloadPolicy.excedeuTamanhoDeclarado(totalEscrito, manifesto.size)) {
                            throw IOException("Atualização maior que o tamanho declarado no manifesto")
                        }
                        output.write(buffer, 0, lidos)
                        val percentual = AtualizacaoDownloadPolicy.progressoPercentual(totalEscrito, manifesto.size)
                        if (percentual != ultimoPercentualReportado) {
                            ultimoPercentualReportado = percentual
                            onProgresso(percentual)
                        }
                    }
                }
            }
        }
        if (parcial.length() != manifesto.size) {
            parcial.delete()
            throw IOException("Tamanho final da atualização não confere com o manifesto")
        }
        val destino = arquivoFinal(manifesto.versionCode)
        destino.delete()
        if (!parcial.renameTo(destino)) throw IOException("Não foi possível publicar o APK baixado")
        destino
    }

    /** Compara o SHA-256 do arquivo em disco com o declarado no manifesto. */
    fun shaConfere(arquivo: File, shaEsperado: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        arquivo.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val lidos = input.read(buffer)
                if (lidos < 0) break
                digest.update(buffer, 0, lidos)
            }
        }
        val shaCalculado = digest.digest().joinToString("") { "%02x".format(it) }
        return shaCalculado.equals(shaEsperado, ignoreCase = true)
    }

    /**
     * Confirma que o APK baixado: é do mesmo pacote, declara o `versionCode`
     * do manifesto (maior que o instalado) e não está assinado com um
     * certificado DIFERENTE do app rodando agora — o `PackageInstaller`
     * recusaria de qualquer forma, mas checar aqui produz um erro claro em vez
     * de uma falha do sistema. Ver [AtualizacaoPolicy.assinaturaPermiteInstalar]
     * para o caso em que o certificado não pôde ser lido.
     */
    fun apkValidoParaInstalar(arquivo: File, manifesto: AtualizacaoManifesto): Boolean {
        val pm = context.packageManager
        val flags = flagsAssinatura()
        val infoApk = pm.getPackageArchiveInfo(arquivo.absolutePath, flags) ?: return false
        if (infoApk.packageName != context.packageName) return false
        val versionCodeApk = PackageInfoCompat.getLongVersionCode(infoApk)
        if (versionCodeApk != manifesto.versionCode.toLong()) return false
        val infoInstalado = pm.getPackageInfo(context.packageName, flags)
        if (versionCodeApk <= PackageInfoCompat.getLongVersionCode(infoInstalado)) return false
        return AtualizacaoPolicy.assinaturaPermiteInstalar(
            certificadosApk = certificadosSha256(infoApk),
            certificadosInstalado = certificadosSha256(infoInstalado)
        )
    }

    /**
     * Pede os dois formatos no Android 9+: lá o `getPackageArchiveInfo` só
     * coleta certificados de um APK em arquivo quando o flag antigo está
     * presente, e `signingInfo` volta nulo.
     */
    @Suppress("DEPRECATION")
    private fun flagsAssinatura(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    } else {
        PackageManager.GET_SIGNATURES
    }

    private fun certificadosSha256(info: PackageInfo): Set<String> {
        val modernos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
        } else {
            emptyList()
        }
        @Suppress("DEPRECATION")
        val bytesDosCertificados = modernos.ifEmpty { info.signatures?.map { it.toByteArray() }.orEmpty() }
        val digest = MessageDigest.getInstance("SHA-256")
        return bytesDosCertificados.map { digest.digest(it).joinToString("") { b -> "%02x".format(b) } }.toSet()
    }

    /** Apaga o `.part` e o arquivo final desta versão — usado quando a verificação falha. */
    fun descartar(versionCode: Int) {
        arquivoParcial(versionCode).delete()
        arquivoFinal(versionCode).delete()
    }

    /**
     * Chamado no início do app: remove qualquer APK (final ou parcial) cuja
     * versão já foi alcançada pela instalada — evita acumular arquivos de
     * versões antigas no armazenamento privado.
     */
    fun limparObsoletos(versionCodeInstalado: Int) {
        val diretorio = diretorioAtualizacoes
        diretorio.listFiles().orEmpty().forEach { arquivo ->
            val versionCode = extrairVersionCode(arquivo.name) ?: return@forEach
            if (AtualizacaoPolicy.arquivoBaixadoEstaObsoleto(versionCodeInstalado, versionCode)) {
                arquivo.delete()
            }
        }
    }

    private fun extrairVersionCode(nomeArquivo: String): Int? =
        Regex("""riobus-(\d+)\.apk(\.part)?$""").find(nomeArquivo)?.groupValues?.get(1)?.toIntOrNull()
}
