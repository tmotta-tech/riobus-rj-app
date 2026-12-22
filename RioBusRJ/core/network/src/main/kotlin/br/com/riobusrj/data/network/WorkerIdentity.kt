package br.com.riobusrj.data.network

import okhttp3.Request

fun Request.withWorkerIdentity(workerHost: String, installationId: String): Request =
    if (url.host.equals(workerHost, ignoreCase = true)) {
        newBuilder().header(WORKER_IDENTITY_HEADER, installationId).build()
    } else {
        withoutWorkerIdentity()
    }

internal fun Request.withoutWorkerIdentity(): Request =
    newBuilder().removeHeader(WORKER_IDENTITY_HEADER).build()

private const val WORKER_IDENTITY_HEADER = "X-RioBus-Client"
