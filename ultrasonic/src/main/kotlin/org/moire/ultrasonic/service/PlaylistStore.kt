package org.moire.ultrasonic.service

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.security.MessageDigest
import org.moire.ultrasonic.data.ServerSetting
import org.moire.ultrasonic.domain.Playlist
import org.moire.ultrasonic.domain.Track

internal data class LocalPlaylists(
    val playlists: List<Playlist> = emptyList(),
    val tracks: Map<String, List<Track>> = emptyMap()
) : Serializable {
    companion object { private const val serialVersionUID = 1L }
}

/** Metadata is permanent; audio downloads are stored separately and shared between playlists. */
class PlaylistStore(context: Context) {
    private val directory = File(context.filesDir, "playlists").apply {
        check(isDirectory || mkdirs()) { "Could not create playlist storage" }
    }

    private fun file(scope: String): AtomicFile {
        require(scope.matches(Regex("[a-zA-Z0-9-]+")))
        return AtomicFile(File(directory, "$scope.bin"))
    }

    @Synchronized
    internal fun load(scope: String): LocalPlaylists? {
        val file = file(scope)
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return ObjectInputStream(file.openRead()).use { it.readObject() as LocalPlaylists }
    }

    @Synchronized
    internal fun update(scope: String, change: (LocalPlaylists) -> LocalPlaylists) {
        val previous = load(scope)
        val snapshot = change(previous ?: LocalPlaylists())
        if (snapshot == previous) return
        val file = file(scope)
        val output = file.startWrite()
        try {
            ObjectOutputStream(output).apply { writeObject(snapshot); flush() }
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    @Synchronized
    fun offlinePlaylists(): List<Playlist> = directory.listFiles().orEmpty()
        .map { it.name.removeSuffix(".bak") }.filter { it.endsWith(".bin") }
        .distinct().sorted().flatMap { name ->
            val scope = name.removeSuffix(".bin")
            load(scope)?.playlists.orEmpty().map { it.copy(id = "local/$scope/${it.id}") }
        }

    fun offlineTracks(id: String): List<Track>? {
        if (!id.startsWith("local/")) return null
        val parts = id.split('/', limit = 3)
        return if (parts.size == 3) load(parts[1])?.tracks?.get(parts[2]) else null
    }

    companion object {
        fun scope(server: ServerSetting): String = MessageDigest.getInstance("SHA-256")
            .digest("${server.id}\n${server.url}\n${server.userName}".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
