package org.moire.ultrasonic.mywave

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.moire.ultrasonic.R
import org.koin.android.ext.android.inject
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.domain.UploadDestination
import org.moire.ultrasonic.util.LocaleHelper
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.util.Util

/** The provider URI is retained; no real filesystem path or storage permission is needed. */
class UploadActivity : Activity() {
    override fun attachBaseContext(newBase: Context?) {
        val locale = Settings.overrideLanguage
        super.attachBaseContext(if (locale.isNotEmpty()) LocaleHelper.wrap(newBase, locale) else newBase)
    }

    private val servers: ActiveServerProvider by inject()
    private lateinit var status: TextView
    private lateinit var copy: Button
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences(UploadService.PREFS, MODE_PRIVATE)
            status.text = getString(R.string.upload_state, prefs.getString("name", ""),
                prefs.getString("metadata", ""), prefs.getString("status", getString(R.string.upload_choose_hint)))
            copy.visibility = if (prefs.getString("serverStatus", "") == "duplicate") View.VISIBLE else View.GONE
            copy.isEnabled = !UploadService.active
            handler.postDelayed(this, 1000)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        Util.applyTheme(this)
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        status = TextView(this).apply { textSize = 20f }
        layout.addView(status)
        layout.addView(Button(this).apply {
            setText(R.string.upload_choose)
            setOnClickListener {
                if (UploadService.active) { status.setText(R.string.upload_busy); return@setOnClickListener }
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/mpeg", "audio/flac", "audio/x-flac"))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }, PICK)
            }
        })
        layout.addView(Button(this).apply {
            setText(R.string.upload_retry)
            setOnClickListener { launchUpload() }
        })
        copy = Button(this).apply {
            setText(R.string.upload_keep_copy)
            visibility = View.GONE
            setOnClickListener {
                if (UploadService.active) return@setOnClickListener
                val prefs = getSharedPreferences(UploadService.PREFS, MODE_PRIVATE)
                val uri = prefs.getString("uri", null) ?: return@setOnClickListener
                val target = savedUploadDestination(prefs.all)
                if (target == null || !target.matches(currentUploadDestination(servers))) {
                    status.setText(R.string.upload_destination_changed); return@setOnClickListener
                }
                AlertDialog.Builder(this@UploadActivity).setMessage(R.string.upload_copy_summary)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.upload_keep_copy) { _, _ ->
                        persistAndLaunch(Uri.parse(uri), prefs.getString("name", "audio.mp3")!!,
                            prefs.getLong("size", -1), prefs.getString("metadata", "").orEmpty(), true, target)
                    }.show()
            }
        }
        layout.addView(copy)
        layout.addView(Button(this).apply {
            setText(R.string.upload_cancel)
            setOnClickListener { startService(Intent(this@UploadActivity, UploadService::class.java)
                .setAction(UploadService.CANCEL)) }
        })
        setContentView(ScrollView(this).apply { addView(layout) })
    }
    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) { /* Some providers grant access only for this process. */ }
        var name = "audio"
        var size = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0) ?: name
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
        if (!name.endsWith(".mp3", true) && !name.endsWith(".flac", true)) {
            status.setText(R.string.upload_choose_hint)
            return
        }
        var shown = false
        fun show(metadata: String) {
            if (shown || isFinishing || isDestroyed) return
            shown = true
            val target = currentUploadDestination(servers)
            AlertDialog.Builder(this).setTitle(R.string.upload_add)
                .setMessage(getString(R.string.upload_metadata, name,
                    if (size >= 0) getString(R.string.upload_size, size) else getString(R.string.upload_unknown_size),
                    contentResolver.getType(uri).orEmpty(), metadata,
                    getString(R.string.upload_destination, target.serverUrl, target.username)))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.upload_send) { _, _ ->
                    persistAndLaunch(uri, name, size, metadata, false, target)
                }.show()
        }
        // shortcut: native metadata reads cannot be interrupted; allow one worker and a 3s UI fallback.
        if (!readingMetadata.compareAndSet(false, true)) {
            show(getString(R.string.upload_metadata_unavailable)); return
        }
        val timeout = Runnable { show(getString(R.string.upload_metadata_unavailable)) }
        handler.postDelayed(timeout, 3000)
        thread(name = "MyWave-audio-metadata") {
            var retriever: MediaMetadataRetriever? = null
            val metadata = try {
                val reader = MediaMetadataRetriever()
                retriever = reader
                reader.setDataSource(this, uri)
                fun tag(key: Int): String = reader.extractMetadata(key)?.take(512)
                    ?.filter { !it.isISOControl() }?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.upload_unknown_tag)
                getString(R.string.upload_audio_tags, tag(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    tag(MediaMetadataRetriever.METADATA_KEY_TITLE), tag(MediaMetadataRetriever.METADATA_KEY_ALBUM))
            } catch (_: Exception) {
                getString(R.string.upload_metadata_unavailable)
            } finally {
                try { retriever?.release() } catch (_: RuntimeException) { }
                readingMetadata.set(false)
            }
            runOnUiThread { handler.removeCallbacks(timeout); show(metadata) }
        }
    }
    private fun persistAndLaunch(uri: Uri, name: String, size: Long, metadata: String, keepCopy: Boolean, target: UploadDestination) {
        if (UploadService.active) { status.setText(R.string.upload_busy); return }
        if (!target.matches(currentUploadDestination(servers))) { status.setText(R.string.upload_destination_changed); return }
        thread(name = "MyWave-upload-state") {
            if (!target.matches(currentUploadDestination(servers))) {
                runOnUiThread { status.setText(R.string.upload_destination_changed) }; return@thread
            }
            val saved = persistJob(uri, name, size, metadata, keepCopy, target)
            runOnUiThread { if (saved) launchUpload() else status.setText(R.string.upload_save_error) }
        }
    }
    @SuppressLint("ApplySharedPref") // Runs on the state thread; persist UUID and choice before HTTP.
    private fun persistJob(uri: Uri, name: String, size: Long, metadata: String, keepCopy: Boolean, target: UploadDestination): Boolean {
        val prefs = getSharedPreferences(UploadService.PREFS, MODE_PRIVATE)
        prefs.getString("uri", null)?.let { previous ->
            if (previous != uri.toString()) try {
                contentResolver.releasePersistableUriPermission(Uri.parse(previous), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) { }
        }
        return prefs.edit().putString("uri", uri.toString()).putString("name", name)
            .putLong("size", size).putString("key", UUID.randomUUID().toString())
            .putInt("serverId", target.serverId).putString("serverUrl", target.serverUrl).putString("serverUser", target.username)
            .putString("metadata", metadata).putBoolean("keepCopy", keepCopy).putString("serverStatus", "")
            .putString("status", getString(R.string.upload_waiting)).commit()
    }
    private fun launchUpload() {
        val prefs = getSharedPreferences(UploadService.PREFS, MODE_PRIVATE)
        if (prefs.getString("uri", null) == null) { status.setText(R.string.upload_choose_hint); return }
        val target = savedUploadDestination(prefs.all)
        if (target == null || !target.matches(currentUploadDestination(servers))) {
            status.setText(R.string.upload_destination_changed); return
        }
        ContextCompat.startForegroundService(this, Intent(this, UploadService::class.java))
    }
    companion object {
        private const val PICK = 81
        private val readingMetadata = AtomicBoolean(false)
    }
}
