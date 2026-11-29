/*
 * PlaylistsFragment.kt
 * Copyright (C) 2009-2022 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.fragment.legacy

import android.annotation.SuppressLint
import android.os.Bundle
import android.content.res.ColorStateList
import android.text.Spannable
import android.text.SpannableString
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ListView
import android.widget.LinearLayout
import android.widget.PopupMenu
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.scope.ScopeFragment
import org.koin.core.component.KoinScopeComponent
import org.koin.core.component.inject
import org.moire.ultrasonic.NavigationGraphDirections
import org.moire.ultrasonic.R
import org.moire.ultrasonic.data.ActiveServerProvider.Companion.isOffline
import org.moire.ultrasonic.domain.Playlist
import org.moire.ultrasonic.fragment.FragmentTitle.setTitle
import org.moire.ultrasonic.service.MusicServiceFactory.getMusicService
import org.moire.ultrasonic.util.CacheCleaner
import org.moire.ultrasonic.util.ConfirmationDialog
import org.moire.ultrasonic.util.DownloadAction
import org.moire.ultrasonic.util.DownloadUtil
import org.moire.ultrasonic.util.InfoDialog
import org.moire.ultrasonic.util.RefreshableFragment
import org.moire.ultrasonic.util.Util.applyTheme
import org.moire.ultrasonic.util.Util.toast
import org.moire.ultrasonic.util.toastingExceptionHandler

/**
 * Displays the playlists stored on the server
 *
 * TODO: This file has been converted from Java, but not modernized yet.
 */
@Suppress("InstanceOfCheckForException")
class PlaylistsFragment : ScopeFragment(), KoinScopeComponent, RefreshableFragment {
    override var swipeRefresh: SwipeRefreshLayout? = null
    private var playlistsListView: ListView? = null
    private var emptyTextView: View? = null
    private var playlistAdapter: ArrayAdapter<Playlist>? = null
    private var playlistActionsDialog: BottomSheetDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyTheme(requireContext())
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.select_playlist, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        swipeRefresh = view.findViewById(R.id.select_playlist_refresh)
        playlistsListView = view.findViewById(R.id.select_playlist_list)
        swipeRefresh?.setOnRefreshListener { load(true) }
        emptyTextView = view.findViewById(R.id.select_playlist_empty)
        playlistsListView?.setOnItemClickListener { parent, _, position, _ ->
            val (id, name) = parent.getItemAtPosition(position) as Playlist

            val action = NavigationGraphDirections.toTrackCollection(
                id = id,
                playlistId = id,
                name = name,
                playlistName = name,
            )
            findNavController().navigate(action)
        }
        playlistsListView?.setOnItemLongClickListener { parent, row, position, _ ->
            showPlaylistActions(row, parent.getItemAtPosition(position) as Playlist)
            true
        }
        setTitle(this, R.string.playlist_label)
        load(false)
    }

    private fun load(refresh: Boolean) {
        val cacheCleaner: CacheCleaner by inject()
        viewLifecycleOwner.lifecycleScope.launch(
            toastingExceptionHandler()
        ) {
            val result = withContext(Dispatchers.IO) {
                val musicService = getMusicService()
                val playlists = musicService.getPlaylists(refresh)
                playlists
            }
            swipeRefresh?.isRefreshing = false
            withContext(Dispatchers.Main) {
                playlistAdapter =
                    ArrayAdapter(requireContext(), R.layout.list_item_generic, result)
                playlistsListView?.adapter = playlistAdapter
                emptyTextView?.visibility = if (result.isEmpty()) View.VISIBLE else View.GONE
            }
            if (!isOffline()) cacheCleaner.cleanPlaylists(result)
        }
    }

    override fun onDestroyView() {
        playlistActionsDialog?.dismiss()
        playlistActionsDialog = null
        super.onDestroyView()
    }

    @SuppressLint("InflateParams")
    private fun showPlaylistActions(anchor: View, playlist: Playlist) {
        playlistActionsDialog?.dismiss()
        val dialog = BottomSheetDialog(requireContext())
        val content = layoutInflater.inflate(R.layout.mywave_playlist_actions_sheet, null)
        content.findViewById<TextView>(R.id.mywave_playlist_actions_title).text = playlist.name
        val actions = content.findViewById<LinearLayout>(R.id.mywave_playlist_actions)
        // Reuse the existing online/offline menu as the source of available actions.
        val menu = PopupMenu(requireContext(), anchor).apply {
            inflate(if (isOffline()) R.menu.select_playlist_context_offline
                else R.menu.select_playlist_context)
        }.menu
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            val button = MaterialButton(requireContext()).apply {
                text = item.title
                minHeight = resources.getDimensionPixelSize(R.dimen.mywave_playlist_action_height)
                cornerRadius = resources.getDimensionPixelSize(R.dimen.mywave_playlist_action_corner)
                backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.mywave_playlist_action_surface))
                setTextColor(if (item.itemId == R.id.playlist_menu_delete)
                    MaterialColors.getColor(this, com.google.android.material.R.attr.colorError)
                    else ContextCompat.getColor(context, R.color.mywave_text))
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setOnClickListener {
                    dialog.dismiss()
                    onPlaylistAction(item.itemId, playlist)
                }
            }
            actions.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        dialog.setContentView(content)
        dialog.setOnDismissListener { playlistActionsDialog = null }
        playlistActionsDialog = dialog
        dialog.show()
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun onPlaylistAction(actionId: Int, playlist: Playlist) {
        when (actionId) {
            R.id.playlist_menu_pin -> {
                DownloadUtil.justDownload(
                    action = DownloadAction.PIN,
                    fragment = this,
                    id = playlist.id,
                    name = playlist.name,
                    isShare = false,
                    isDirectory = false
                )
            }
            R.id.playlist_menu_unpin -> {
                DownloadUtil.justDownload(
                    action = DownloadAction.UNPIN,
                    fragment = this,
                    id = playlist.id,
                    name = playlist.name,
                    isShare = false,
                    isDirectory = false
                )
            }
            R.id.playlist_menu_download -> {
                DownloadUtil.justDownload(
                    action = DownloadAction.DOWNLOAD,
                    fragment = this,
                    id = playlist.id,
                    name = playlist.name,
                    isShare = false,
                    isDirectory = false
                )
            }
            R.id.playlist_menu_play_now -> {
                val action = NavigationGraphDirections.toTrackCollection(
                    playlistId = playlist.id,
                    playlistName = playlist.name,
                    autoPlay = true
                )
                findNavController().navigate(action)
            }
            R.id.playlist_menu_play_shuffled -> {
                val action = NavigationGraphDirections.toTrackCollection(
                    playlistId = playlist.id,
                    playlistName = playlist.name,
                    autoPlay = true,
                    shuffle = true
                )

                findNavController().navigate(action)
            }
            R.id.playlist_menu_delete -> {
                deletePlaylist(playlist)
            }
            R.id.playlist_info -> {
                displayPlaylistInfo(playlist)
            }
            R.id.playlist_update_info -> {
                updatePlaylistInfo(playlist)
            }
        }
    }

    private fun deletePlaylist(playlist: Playlist) {
        ConfirmationDialog.Builder(requireContext()).setIcon(R.drawable.ic_baseline_warning)
            .setTitle(R.string.common_confirm).setMessage(
                resources.getString(R.string.delete_playlist, playlist.name)
            ).setPositiveButton(R.string.common_ok) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch(
                    toastingExceptionHandler(
                        resources.getString(
                            R.string.menu_deleted_playlist_error,
                            playlist.name
                        )
                    )
                ) {
                    withContext(Dispatchers.IO) {
                        val musicService = getMusicService()
                        musicService.deletePlaylist(playlist.id)
                    }

                    withContext(Dispatchers.Main) {
                        playlistAdapter?.remove(playlist)
                        playlistAdapter?.notifyDataSetChanged()
                        toast(
                            resources.getString(R.string.menu_deleted_playlist, playlist.name)
                        )
                    }
                }
            }.setNegativeButton(R.string.common_cancel, null).show()
    }

    private fun displayPlaylistInfo(playlist: Playlist) {
        val textView = TextView(requireContext())
        textView.setPadding(5, 5, 5, 5)
        val message: Spannable = SpannableString(
            """
              Owner: ${playlist.owner}
              Comments: ${playlist.comment}
              Song Count: ${playlist.songCount}
            """.trimIndent() +
                if (playlist.public == null) "" else """
 
 Public: ${playlist.public}
                """.trimIndent() + """
      
  Creation Date: ${playlist.created.replace('T', ' ')}
                """.trimIndent()
        )
        Linkify.addLinks(message, Linkify.WEB_URLS)
        textView.text = message
        textView.movementMethod = LinkMovementMethod.getInstance()
        InfoDialog.Builder(requireContext()).setTitle(playlist.name).setCancelable(true)
            .setView(textView).show()
    }

    @SuppressLint("InflateParams")
    private fun updatePlaylistInfo(playlist: Playlist) {
        val dialogView = layoutInflater.inflate(R.layout.update_playlist, null) ?: return
        val nameBox = dialogView.findViewById<EditText>(R.id.get_playlist_name)
        val commentBox = dialogView.findViewById<EditText>(R.id.get_playlist_comment)
        val publicBox = dialogView.findViewById<CheckBox>(R.id.get_playlist_public)
        nameBox.setText(playlist.name)
        commentBox.setText(playlist.comment)
        val pub = playlist.public
        if (pub == null) {
            publicBox.isEnabled = false
        } else {
            publicBox.isChecked = pub
        }
        val alertDialog = ConfirmationDialog.Builder(requireContext())
        alertDialog.setIcon(R.drawable.ic_baseline_warning)
        alertDialog.setTitle(R.string.playlist_update_info)
        alertDialog.setView(dialogView)
        alertDialog.setPositiveButton(R.string.common_ok) { _, _ ->
            viewLifecycleOwner.lifecycleScope.launch(
                toastingExceptionHandler(
                    resources.getString(
                        R.string.playlist_updated_info_error,
                        playlist.name
                    )
                )
            ) {
                val nameBoxText = nameBox.text
                val commentBoxText = commentBox.text
                val name = nameBoxText?.toString()
                val comment = commentBoxText?.toString()
                val musicService = getMusicService()

                withContext(Dispatchers.IO) {
                    musicService.updatePlaylist(playlist.id, name, comment, publicBox.isChecked)
                }

                withContext(Dispatchers.Main) {
                    load(true)
                    toast(
                        resources.getString(R.string.playlist_updated_info, playlist.name)
                    )
                }
            }
        }
        alertDialog.setNegativeButton(R.string.common_cancel, null)
        alertDialog.show()
    }
}
