package org.moire.ultrasonic.service

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.moire.ultrasonic.api.octo.OctoApiClient
import org.moire.ultrasonic.api.octo.WaveSong

data class PendingWaveFeedback(
    val eventId: String,
    val songId: String,
    val type: String,
    val positionMs: Long,
    val sessionId: String = ""
)

data class SavedWave(
    val serverId: Int,
    val serverUrl: String,
    val sessionId: String,
    val cursor: String,
    val discoveryPercent: Int,
    val songs: List<WaveSong>,
    val seen: Set<String>,
    val index: Int = 0,
    val positionMs: Long = 0,
    val feedback: List<PendingWaveFeedback> = emptyList(),
    val relaxed: Boolean = false,
    val hasMore: Boolean = true,
    val issued: Set<String> = seen,
    val seed: String? = null
)

/** Queue and cursor share one SQLite commit, so a power loss cannot skip a batch. */
class WaveStore(context: Context) : SQLiteOpenHelper(context, "mywave.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE wave (server_id INTEGER PRIMARY KEY, state TEXT NOT NULL)")
        createRetiredTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createRetiredTable(db)
    }

    private fun createRetiredTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE retired_wave (session_id TEXT PRIMARY KEY, server_id INTEGER NOT NULL, state TEXT NOT NULL)")
    }

    fun load(serverId: Int): SavedWave? = readableDatabase.query(
        "wave", arrayOf("state"), "server_id = ?", arrayOf(serverId.toString()),
        null, null, null
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else
            OctoApiClient.mapper.readValue(cursor.getString(0), SavedWave::class.java)
    }

    fun save(state: SavedWave) {
        val values = ContentValues().apply {
            put("server_id", state.serverId)
            put("state", OctoApiClient.mapper.writeValueAsString(state))
        }
        check(writableDatabase.insertWithOnConflict("wave", null, values,
            SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "Could not save My Wave queue" }
    }

    fun delete(serverId: Int) {
        writableDatabase.delete("wave", "server_id = ?", arrayOf(serverId.toString()))
    }

    /** Keep unsent feedback until the old remote session has actually closed. */
    fun retire(state: SavedWave, clearActive: Boolean = true) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("session_id", state.sessionId)
                put("server_id", state.serverId)
                put("state", OctoApiClient.mapper.writeValueAsString(state.copy(
                    songs = emptyList(), seen = emptySet(), issued = emptySet())))
            }
            check(db.insertWithOnConflict("retired_wave", null, values,
                SQLiteDatabase.CONFLICT_REPLACE) != -1L)
            if (clearActive && load(state.serverId)?.sessionId == state.sessionId) delete(state.serverId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun replace(state: SavedWave, previous: SavedWave?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (previous != null) retire(previous, false)
            save(state)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun retired(serverId: Int, serverUrl: String): List<SavedWave> = readableDatabase.query(
        "retired_wave", arrayOf("state"), "server_id = ?", arrayOf(serverId.toString()),
        null, null, null
    ).use { cursor ->
        val states = mutableListOf<SavedWave>()
        while (cursor.moveToNext()) {
            val state = OctoApiClient.mapper.readValue(cursor.getString(0), SavedWave::class.java)
            if (state.serverUrl == serverUrl) states.add(state)
        }
        states
    }

    fun closed(sessionId: String) {
        writableDatabase.delete("retired_wave", "session_id = ?", arrayOf(sessionId))
    }
}
