package org.moire.ultrasonic.mywave

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.domain.UploadDestination

internal fun currentUploadDestination(servers: ActiveServerProvider): UploadDestination {
    val server = servers.getActiveServer()
    val url = server.url.toHttpUrlOrNull()?.newBuilder()?.password("")?.build()?.toString()
        ?: server.url
    return UploadDestination(server.id, url, server.userName)
}

internal fun savedUploadDestination(job: Map<String, *>): UploadDestination? {
    return UploadDestination(
        job["serverId"] as? Int ?: return null,
        job["serverUrl"] as? String ?: return null,
        job["serverUser"] as? String ?: return null
    )
}
