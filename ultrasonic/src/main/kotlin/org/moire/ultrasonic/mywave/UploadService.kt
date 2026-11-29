package org.moire.ultrasonic.mywave

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Call
import okhttp3.MultipartBody
import org.koin.android.ext.android.inject
import org.koin.android.ext.android.get
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.R
import org.moire.ultrasonic.api.octo.AudioUploadBody
import org.moire.ultrasonic.api.octo.OctoApiClient
import org.moire.ultrasonic.api.octo.OctoApiException
import org.moire.ultrasonic.api.octo.uploadRequest

class UploadService : Service() {
    private val servers: ActiveServerProvider by inject()
    private val executor = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)
    @Volatile private var call: Call? = null
    @Volatile private var running = false
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.upload_channel), NotificationManager.IMPORTANCE_LOW))
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            cancelled.set(true); call?.cancel()
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        startForeground(NOTIFICATION, notification(getString(R.string.upload_connecting), -1))
        val job = prefs.all
        val target = savedUploadDestination(job)
        if (target == null || !target.matches(currentUploadDestination(servers))) {
            finish(getString(R.string.upload_destination_changed)); stopForeground(false); stopSelf()
            return START_NOT_STICKY
        }
        val api = try { OctoApiClient(get<SubsonicAPIClient>()) } catch (error: Exception) {
            finish(getString(R.string.upload_error, error.message ?: getString(R.string.upload_no_connection)))
            stopForeground(false); stopSelf(); return START_NOT_STICKY
        }
        running = true; active = true
        cancelled.set(false)
        executor.execute {
            try {
                val uri = Uri.parse((job["uri"] as? String) ?: throw IOException(getString(R.string.upload_no_file)))
                val name = job["name"] as? String ?: "audio.mp3"
                val key = (job["key"] as? String) ?: throw IOException(getString(R.string.upload_no_key))
                val size = job["size"] as? Long ?: -1L
                val keepCopy = job["keepCopy"] as? Boolean ?: false
                var last = 0L
                val body = AudioUploadBody(size, if (name.endsWith(".flac", true)) "audio/flac" else "audio/mpeg",
                    { contentResolver.openInputStream(uri) ?: throw IOException(getString(R.string.upload_open_error)) },
                    { cancelled.get() }) { bytes ->
                    val now = System.currentTimeMillis()
                    if (now - last >= 500) {
                        last = now
                        val percent = if (size > 0) ((bytes * 100 / size).coerceAtMost(100)).toInt() else -1
                        update(getString(R.string.upload_progress, bytes), percent)
                    }
                }
                var response: com.fasterxml.jackson.databind.JsonNode? = null
                for (attempt in 0..2) {
                    checkCancelled()
                    if (!target.matches(currentUploadDestination(servers))) throw IOException(getString(R.string.upload_destination_changed))
                    try {
                        update(getString(R.string.upload_validating), -1)
                        response = api.uploadRequest("library/uploads", MultipartBody.Builder()
                            .setType(MultipartBody.FORM).addFormDataPart("file", name, body).build(), key, keepCopy) { call = it }
                        break
                    } catch (error: IOException) {
                        if (error is OctoApiException || attempt == 2 || cancelled.get()) throw error
                        update(getString(R.string.upload_offline_retry, attempt + 1), -1)
                        Thread.sleep((attempt + 1) * 2000L)
                    }
                }
                val id = response?.path("uploadId")?.asText().orEmpty()
                if (id.isBlank()) throw IOException(getString(R.string.upload_no_id))
                var current = requireNotNull(response)
                // shortcut: poll five minutes; retry the saved upload to check a slower library scan.
                for (attempt in 0 until 150) {
                    checkCancelled()
                    val state = current.path("status").asText()
                    prefs.edit().putString("serverStatus", state).apply()
                    val song = current.path("songId").asText("")
                    if ((state == "completed" || state == "duplicate") && song.isNotBlank()) {
                        recordCompletion(prefs, target.serverId)
                        val result = getString(if (state == "duplicate") R.string.upload_duplicate else R.string.upload_completed)
                        finish(getString(R.string.upload_result, result, song))
                        return@execute
                    }
                    if (state == "failed") throw IOException(current.path("reason").asText(getString(R.string.upload_failed)))
                    update(getString(R.string.upload_scanning), -1)
                    Thread.sleep(2000)
                    if (!target.matches(currentUploadDestination(servers))) throw IOException(getString(R.string.upload_destination_changed))
                    current = api.uploadRequest("library/uploads/$id", onCall = { call = it })
                }
                finish(getString(R.string.upload_pending_scan))
            } catch (error: Exception) {
                finish(if (cancelled.get()) getString(R.string.upload_cancelled) else
                    getString(R.string.upload_error, error.message ?: getString(R.string.upload_no_connection)))
            } finally {
                call = null; running = false; active = false
                stopForeground(false); stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    private fun checkCancelled() { if (cancelled.get()) throw IOException(getString(R.string.upload_cancelled)) }
    private fun update(text: String, percent: Int) {
        prefs.edit().putString("status", text).apply()
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION, notification(text, percent))
    }
    private fun finish(text: String) = update(text, 100)
    private fun notification(text: String, percent: Int): android.app.Notification {
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val open = PendingIntent.getActivity(this, 0, Intent(this, UploadActivity::class.java), pendingFlags)
        val cancel = PendingIntent.getService(this, 1, Intent(this, UploadService::class.java).setAction(CANCEL), pendingFlags)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.upload_title)).setContentText(text)
            .setContentIntent(open).setOngoing(percent != 100)
            .setProgress(if (percent == 100) 0 else 100, if (percent < 0) 0 else percent, percent < 0)
            .apply { if (percent != 100) addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.upload_cancel), cancel) }
            .build()
    }
    override fun onDestroy() {
        active = false
        cancelled.set(true); call?.cancel(); executor.shutdownNow()
        super.onDestroy()
    }
    companion object {
        @Volatile var active = false
            private set
        const val PREFS = "mywave_upload"
        internal fun completionRevision(prefs: SharedPreferences, serverId: Int): Long =
            prefs.getLong("completion-$serverId", 0L)

        internal fun recordCompletion(prefs: SharedPreferences, serverId: Int) {
            prefs.edit().putLong("completion-$serverId", completionRevision(prefs, serverId) + 1).apply()
        }

        const val CANCEL = "org.moire.ultrasonic.CANCEL_UPLOAD"
        private const val CHANNEL = "mywave_upload"
        private const val NOTIFICATION = 481
    }
}
