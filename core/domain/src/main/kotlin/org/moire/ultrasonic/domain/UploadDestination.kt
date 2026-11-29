package org.moire.ultrasonic.domain

/** A saved upload can only resume against the same server and account. */
data class UploadDestination(val serverId: Int, val serverUrl: String, val username: String) {
    fun matches(active: UploadDestination): Boolean = this == active
}
