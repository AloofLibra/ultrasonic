package org.moire.ultrasonic.fragment

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.moire.ultrasonic.R
import org.moire.ultrasonic.api.subsonic.SubsonicAPIClient
import org.moire.ultrasonic.api.subsonic.models.Playlist
import org.moire.ultrasonic.api.subsonic.throwOnFailure
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.domain.Track
import org.moire.ultrasonic.util.appendToPlaylist
import org.moire.ultrasonic.util.canAppend

class AddToPlaylistDialog : BottomSheetDialogFragment() {
    private val model: PlaylistAppendModel by viewModels()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        BottomSheetDialog(requireContext())

    override fun onStart() {
        super.onStart()
        configureSheetDrag(dialog as BottomSheetDialog,
            requireView().findViewById(R.id.playlist_add_header))
    }

    internal fun configureSheetDrag(sheetDialog: BottomSheetDialog, header: View) {
        sheetDialog.behavior.apply {
            isDraggable = false
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        val sheet = sheetDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)!!
        val dismissDistance = 64 * header.resources.displayMetrics.density
        var downY = 0f
        header.setOnTouchListener { target, event ->
            if (!isCancelable) {
                sheet.translationY = 0f
                return@setOnTouchListener false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sheet.animate().cancel()
                    sheet.translationY = 0f
                    downY = event.rawY
                }
                MotionEvent.ACTION_MOVE -> sheet.translationY = maxOf(0f, event.rawY - downY)
                MotionEvent.ACTION_UP -> {
                    if (event.rawY - downY >= dismissDistance) sheetDialog.dismiss()
                    else sheet.animate().translationY(0f).setDuration(180).start()
                    target.performClick()
                }
                MotionEvent.ACTION_CANCEL -> sheet.animate().translationY(0f).setDuration(180).start()
            }
            true
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.add_to_playlist, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val list = view.findViewById<ListView>(R.id.playlist_add_list)
        list.layoutParams.height = minOf(
            resources.getDimensionPixelSize(R.dimen.mywave_player_playlist_list_height),
            resources.displayMetrics.heightPixels / 2
        )
        val cancel = view.findViewById<View>(R.id.playlist_add_cancel)
        cancel.setOnClickListener { dismiss() }
        list.setOnItemClickListener { _, _, position, _ ->
            model.append(model.state.value.playlists[position],
                requireArguments().getStringArrayList(SONGS).orEmpty())
        }
        viewLifecycleOwner.lifecycleScope.launch {
            model.load(requireArguments().getInt(SERVER))
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { state ->
                    isCancelable = !state.saving
                    cancel.isEnabled = !state.saving
                    view.findViewById<View>(R.id.playlist_add_progress).isVisible = state.loading
                    view.findViewById<TextView>(R.id.playlist_add_message).apply {
                        isVisible = state.loading || state.error || state.playlists.isEmpty()
                        setText(when {
                            state.error -> R.string.playlist_add_failed
                            state.saving -> R.string.playlist_add_saving
                            state.loading -> R.string.playlist_add_loading
                            else -> R.string.playlist_add_empty
                        })
                    }
                    list.layoutParams = list.layoutParams.apply {
                        height = minOf(
                            resources.getDimensionPixelSize(R.dimen.mywave_player_playlist_list_height),
                            resources.displayMetrics.heightPixels / 2,
                            (state.playlists.size * 56 * resources.displayMetrics.density).toInt()
                        )
                    }
                    list.isEnabled = !state.loading && !state.error && !state.done
                    list.isVisible = !state.loading && !state.error && state.playlists.isNotEmpty()
                    list.adapter = ArrayAdapter(requireContext(),
                        android.R.layout.simple_list_item_1,
                        state.playlists.map { "${it.name} (${it.owner})" })
                    if (state.done) {
                        Toast.makeText(requireContext(), R.string.playlist_add_success,
                            Toast.LENGTH_SHORT).show()
                        dismiss()
                    }
                }
            }
        }
    }

    companion object : KoinComponent {
        private const val SONGS = "songs"
        private const val SERVER = "server"
        private const val TAG = "add_to_playlist"

        fun show(fragment: Fragment, tracks: List<Track>) {
            if (ActiveServerProvider.isOffline() || tracks.isEmpty()) return
            val serverId = get<ActiveServerProvider>().getActiveServer().id
            if (tracks.any { it.id.isBlank() || it.serverId != serverId }) {
                Toast.makeText(fragment.requireContext(), R.string.playlist_add_failed,
                    Toast.LENGTH_SHORT).show()
                return
            }
            val manager = fragment.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            AddToPlaylistDialog().apply {
                arguments = bundleOf(SONGS to ArrayList(tracks.map { it.id }), SERVER to serverId)
            }.show(manager, TAG)
        }
    }
}

data class PlaylistAppendState(
    val playlists: List<Playlist> = emptyList(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val error: Boolean = false,
    val done: Boolean = false
)

class PlaylistAppendModel : ViewModel(), KoinComponent {
    val state = MutableStateFlow(PlaylistAppendState())
    private val provider = get<ActiveServerProvider>()
    private val server = provider.getActiveServer().copy()
    private val api = get<SubsonicAPIClient>().api

    private fun checkServer() {
        val current = provider.getActiveServer()
        check(!ActiveServerProvider.isOffline() && current.id == server.id &&
            current.url == server.url && current.userName == server.userName)
    }

    suspend fun load(serverId: Int) {
        if (!state.value.loading || state.value.saving) return
        try {
            check(server.id == serverId)
            checkServer()
            val playlists = withContext(Dispatchers.IO) {
                api.getPlaylists().execute().throwOnFailure().body()!!.playlists
                    .filter { it.canAppend(server.userName) }
            }
            checkServer()
            state.value = PlaylistAppendState(playlists = playlists, loading = false)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            state.value = PlaylistAppendState(loading = false, error = true)
        }
    }

    fun append(playlist: Playlist, ids: List<String>) {
        if (state.value.loading || state.value.error || state.value.done) return
        check(playlist in state.value.playlists)
        state.value = state.value.copy(loading = true, saving = true)
        // The save survives rotation so recreating the dialog cannot append the same tracks twice.
        viewModelScope.launch {
            try {
                checkServer()
                withContext(Dispatchers.IO) {
                    val current = api.getPlaylist(playlist.id).execute().throwOnFailure().body()!!.playlist
                    check(current.id == playlist.id)
                    checkServer()
                    appendToPlaylist(api, current, server.userName, ids)
                    checkServer()
                    // Do not report a successful append as failed if the follow-up sync is offline.
                    runCatching {
                        org.moire.ultrasonic.service.MusicServiceFactory.getMusicService()
                            .getPlaylists(true)
                    }
                }
                state.value = state.value.copy(loading = false, saving = false, done = true)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                state.value = state.value.copy(loading = false, saving = false, error = true)
            }
        }
    }
}
