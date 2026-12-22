package br.com.riobusrj.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import br.com.riobusrj.R
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

internal fun chaveDaLinha(v: Veiculo, selecionadas: List<LinhaSelecionada>): String? =
    selecionadas.firstOrNull { linha -> linha.corresponde(v) }?.chaveId

/**
 * Recebimento velho demais para o ritmo da fonte. O DETRO é consultado no
 * máximo a cada [PollingPolicy.INTERVALO_MIN_DETRO_SEGUNDOS], então 30 s sem
 * dado novo é o normal dele, não atraso.
 */
internal fun isSinalAtrasado(v: Veiculo, agoraMs: Long = System.currentTimeMillis()): Boolean {
    if (v.sinalAtrasado) return true
    val limiteMs = if (v.fonte == Fonte.DETRO) {
        PollingPolicy.INTERVALO_MIN_DETRO_SEGUNDOS * 1_000L + 30_000L
    } else {
        30_000L
    }
    return agoraMs - v.recebidoEmMs > limiteMs
}

internal fun compartilharVeiculo(context: Context, v: Veiculo) {
    val linha = when (v.fonte) {
        Fonte.SPPO -> LinhaSelecionada.Sppo(v.linhaCodigo)
        Fonte.BRT -> LinhaSelecionada.Brt(v.linhaCodigo)
        Fonte.DETRO -> LinhaSelecionada.Detro(v.linhaCodigo, v.linhaNome.orEmpty())
    }
    val link = LinhaDeepLinkParser.criar(linha)
    val texto = buildString {
        append(context.getString(R.string.veiculo_compartilhar_texto, v.linhaCodigo, v.prefixo))
        if (link != null) append("\n$link")
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, texto)
    }
    context.startActivity(
        Intent.createChooser(intent, context.getString(R.string.veiculo_compartilhar))
    )
}

@SuppressLint("MissingPermission")
internal fun posicaoDoUsuario(context: Context, aoObter: (Double, Double) -> Unit) {
    LocationServices.getFusedLocationProviderClient(context)
        .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
        .addOnSuccessListener { loc -> if (loc != null) aoObter(loc.latitude, loc.longitude) }
}

internal fun temPermissaoLocalizacao(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun tempoDesdePing(recebidoEmMs: Long, agoraMs: Long = System.currentTimeMillis()): String {
    val segundos = ((agoraMs - recebidoEmMs).coerceAtLeast(0) / 1_000)
    return when {
        segundos < 60 -> "${segundos}s"
        segundos < 3_600 -> "${segundos / 60} min"
        else -> "—"
    }
}
