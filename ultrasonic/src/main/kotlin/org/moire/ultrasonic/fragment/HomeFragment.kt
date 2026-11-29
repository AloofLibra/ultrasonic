package org.moire.ultrasonic.fragment

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.google.android.material.button.MaterialButton
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.scope.ScopeFragment
import org.koin.core.component.KoinScopeComponent
import org.moire.ultrasonic.NavigationGraphDirections
import org.moire.ultrasonic.R
import org.moire.ultrasonic.api.octo.OctoCapabilities
import org.moire.ultrasonic.activity.NavigationActivity
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.mywave.UploadActivity
import org.moire.ultrasonic.service.MediaPlayerManager
import org.moire.ultrasonic.service.RxBus
import org.moire.ultrasonic.service.WaveController
import org.moire.ultrasonic.util.CommunicationError
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.view.WaveOrbitView

class HomeFragment : ScopeFragment(), KoinScopeComponent {
    private val player: MediaPlayerManager by inject()
    private val wave: WaveController by inject()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inflater.inflate(R.layout.mywave_home, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        FragmentTitle.setTitle(this, R.string.mywave_home)
        val discovery = view.findViewById<SeekBar>(R.id.wave_discovery)
        discovery.progress = Settings.preferences.getInt("mywaveDiscovery", 60)
        discovery.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {
                Settings.preferences.edit().putInt("mywaveDiscovery", bar.progress).apply()
            }
        })
        view.findViewById<View>(R.id.home_continue).setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(CommunicationError.getHandler(context)) {
                if (player.playlistSize == 0) return@launch
                player.play()
                (requireActivity() as NavigationActivity).openPlayer()
            }
        }
        view.findViewById<View>(R.id.home_favorites).setOnClickListener {
            findNavController().navigate(NavigationGraphDirections.toTrackCollection(getStarred = true))
        }
        view.findViewById<View>(R.id.home_playlists).setOnClickListener {
            findNavController().navigate(R.id.playlistsFragment)
        }
        view.findViewById<View>(R.id.home_discover).setOnClickListener {
            findNavController().navigate(NavigationGraphDirections.toMediaLibrary())
        }
        view.findViewById<View>(R.id.home_downloads).setOnClickListener {
            findNavController().navigate(R.id.downloadsFragment)
        }
        view.findViewById<View>(R.id.home_upload).setOnClickListener {
            startActivity(Intent(requireContext(), UploadActivity::class.java))
        }
        view.findViewById<View>(R.id.home_server).setOnClickListener {
            findNavController().navigate(R.id.serverSelectorFragment)
        }
        view.findViewById<View>(R.id.home_profile).setOnClickListener {
            (requireActivity() as NavigationActivity).showMyWaveSpace()
        }
        var capabilities: OctoCapabilities? = null
        var capabilitiesFailed = false
        var startingWave = false
        val waveButton = view.findViewById<MaterialButton>(R.id.start_wave)
        val orbit = view.findViewById<WaveOrbitView>(R.id.wave_orbit)
        fun updateActions() {
            val status = wave.state.value
            val actions = homeActions(ActiveServerProvider.isOffline(), player.playlistSize,
                capabilities, status.loading || startingWave, capabilitiesFailed, status.active)
            view.findViewById<View>(R.id.home_continue).isEnabled = actions.canContinue
            val action = waveHomeAction(status.active, player.playlistSize, player.isPlaybackRequested)
            waveButton.isEnabled = actions.canStartWave && !startingWave
            waveButton.setIconResource(if (action == WaveHomeAction.PAUSE)
                R.drawable.media_pause else R.drawable.media_start)
            waveButton.contentDescription = getString(when (action) {
                WaveHomeAction.START -> R.string.mywave_start
                WaveHomeAction.PAUSE -> R.string.mywave_pause_wave
                WaveHomeAction.RESUME -> R.string.mywave_resume_wave
            })
            orbit.setPlaying(status.active && player.isPlaying &&
                viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            view.findViewById<View>(R.id.wave_loading).visibility =
                if (startingWave || (status.loading && !status.active)) View.VISIBLE else View.GONE
            view.findViewById<MaterialButton>(R.id.home_upload).apply {
                isEnabled = actions.canUpload
                setText(if (capabilities?.libraryUploads == false && !ActiveServerProvider.isOffline())
                    R.string.mywave_upload_unavailable else R.string.mywave_upload)
            }
            view.findViewById<TextView>(R.id.wave_status).text = status.error
                ?: actions.statusMessage?.let(::getString) ?: getString(when {
                    startingWave || (status.loading && !status.active) -> R.string.mywave_loading
                    status.active && player.isPlaying -> R.string.mywave_wave_playing
                    status.active && player.isPlaybackRequested -> R.string.mywave_wave_buffering
                    status.active -> R.string.mywave_wave_paused
                    else -> R.string.mywave_ready
                })
        }
        waveButton.setOnClickListener {
            if (startingWave) return@setOnClickListener
            when (waveHomeAction(wave.state.value.active, player.playlistSize, player.isPlaybackRequested)) {
                WaveHomeAction.PAUSE -> player.pause()
                WaveHomeAction.RESUME -> player.play()
                WaveHomeAction.START -> {
                    startingWave = true
                    updateActions()
                    viewLifecycleOwner.lifecycleScope.launch(CommunicationError.getHandler(context)) {
                        try {
                            player.startWave(discovery.progress)
                        } finally {
                            startingWave = false
                            if (view.isAttachedToWindow) updateActions()
                        }
                    }
                }
            }
            updateActions()
        }
        suspend fun checkCapabilities() {
            capabilities = null
            capabilitiesFailed = false
            updateActions()
            try {
                capabilities = wave.capabilities()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                capabilitiesFailed = true
            }
            updateActions()
        }
        updateActions()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var capabilityJob: Job? = launch { checkCapabilities() }
                val queueSubscription = RxBus.playlistObservable
                    .observeOn(AndroidSchedulers.mainThread()).subscribe { updateActions() }
                val playbackSubscription = RxBus.playerStateObservable
                    .observeOn(AndroidSchedulers.mainThread()).subscribe { updateActions() }
                val serverSubscription = RxBus.activeServerChangedObservable.subscribe {
                    capabilityJob?.cancel()
                    capabilityJob = launch { checkCapabilities() }
                }
                try {
                    wave.state.collect { updateActions() }
                } finally {
                    queueSubscription.dispose()
                    playbackSubscription.dispose()
                    serverSubscription.dispose()
                    orbit.setPlaying(false)
                }
            }
        }
    }
}

internal data class HomeActions(val canContinue: Boolean, val canStartWave: Boolean,
    val canUpload: Boolean, val statusMessage: Int?)

internal fun homeActions(offline: Boolean, queueSize: Int, capabilities: OctoCapabilities?,
    loading: Boolean, capabilitiesFailed: Boolean, waveActive: Boolean = false): HomeActions = HomeActions(
    canContinue = queueSize > 0,
    canStartWave = (waveActive && queueSize > 0) || (!offline && capabilities?.myWave != false && !loading),
    canUpload = !offline && capabilities?.libraryUploads != false,
    statusMessage = when {
        offline -> R.string.mywave_home_offline
        capabilities?.myWave == false -> R.string.mywave_wave_unavailable
        capabilitiesFailed -> R.string.mywave_capabilities_retry
        else -> null
    }
)

internal enum class WaveHomeAction { START, PAUSE, RESUME }

internal fun waveHomeAction(active: Boolean, queueSize: Int, playbackRequested: Boolean): WaveHomeAction =
    when {
        !active || queueSize == 0 -> WaveHomeAction.START
        playbackRequested -> WaveHomeAction.PAUSE
        else -> WaveHomeAction.RESUME
    }
