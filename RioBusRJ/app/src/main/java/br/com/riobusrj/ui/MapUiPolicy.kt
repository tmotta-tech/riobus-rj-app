package br.com.riobusrj.ui

/** O cartão de localização desligada só é relevante sem uma permissão ativa. */
internal fun mostrarAcaoLocalizacaoDesligada(temPermissao: Boolean): Boolean = !temPermissao
