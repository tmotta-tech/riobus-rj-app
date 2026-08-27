package br.com.riobusrj.ui

/** A ação Tentar do banner substitui o refresh da barra quando não há rede. */
internal fun mostrarAcaoAtualizar(semConexao: Boolean): Boolean = !semConexao

/** O cartão de localização desligada só é relevante sem uma permissão ativa. */
internal fun mostrarAcaoLocalizacaoDesligada(temPermissao: Boolean): Boolean = !temPermissao
