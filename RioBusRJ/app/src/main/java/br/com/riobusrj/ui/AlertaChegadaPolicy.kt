package br.com.riobusrj.ui

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils

internal data class ResultadoAlertas(
    val novos: List<AlertaParada>,
    val dentro: Set<String>
)

internal object AlertaChegadaPolicy {
    fun avaliar(
        alertas: List<AlertaParada>,
        veiculos: List<Veiculo>,
        dentroAnterior: Set<String>
    ): ResultadoAlertas {
        val dentroAtual = HashSet<String>()
        for (alerta in alertas) {
            val entrou = veiculos.any { veiculo ->
                corresponde(alerta, veiculo) && GeoUtils.distanciaMetros(
                    alerta.latitude,
                    alerta.longitude,
                    veiculo.latitude,
                    veiculo.longitude
                ) <= alerta.raioMetros
            }
            if (entrou) dentroAtual += alerta.id
        }
        return ResultadoAlertas(
            novos = alertas.filter { it.id in dentroAtual && it.id !in dentroAnterior },
            dentro = dentroAtual
        )
    }

    private fun corresponde(alerta: AlertaParada, veiculo: Veiculo): Boolean {
        val fonte = when {
            alerta.linhaId.startsWith("S:") -> Fonte.SPPO
            alerta.linhaId.startsWith("B:") -> Fonte.BRT
            else -> return false
        }
        return veiculo.fonte == fonte && veiculo.linhaCodigo.equals(alerta.linhaCodigo, true)
    }
}
