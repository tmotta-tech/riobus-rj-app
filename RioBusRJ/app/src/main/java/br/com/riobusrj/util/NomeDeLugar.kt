package br.com.riobusrj.util

import android.content.Context
import android.location.Geocoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Nome curto de um lugar ("Avenida Getúlio Vargas") para o aviso de chegada
 * do DETRO, que não tem paradas com nome. Interface para o ViewModel seguir
 * testável em JVM; null quando não houver nome — a tela mostra "Local marcado".
 */
fun interface NomeDeLugar {
    suspend fun nome(latitude: Double, longitude: Double): String?
}

/**
 * Pelo Geocoder do Android: usa a internet uma vez, na hora de marcar, e não
 * manda nada ao Worker. Aparelho sem serviço de geocodificação devolve null.
 */
class NomeDeLugarGeocoder(private val context: Context) : NomeDeLugar {
    override suspend fun nome(latitude: Double, longitude: Double): String? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        try {
            @Suppress("DEPRECATION") // a versão assíncrona só existe a partir do Android 13
            val endereco = Geocoder(context, Locale.forLanguageTag("pt-BR"))
                .getFromLocation(latitude, longitude, 1)
                ?.firstOrNull()
                ?: return@withContext null
            listOf(endereco.thoroughfare, endereco.subLocality, endereco.featureName)
                .firstOrNull { !it.isNullOrBlank() && it.any(Char::isLetter) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
