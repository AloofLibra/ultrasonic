package org.moire.ultrasonic.fragment

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PlaylistActionsSheetTest {
    @Test
    fun offlinePlaylistsKeepPlaybackOnlyAndOnlinePlaylistsKeepAllExistingActions() {
        val playback = setOf("playlist_menu_play_now", "playlist_menu_play_shuffled")
        assertEquals(playback, menuActions("select_playlist_context_offline"))
        assertEquals(playback + setOf("playlist_info", "playlist_menu_pin", "playlist_menu_unpin",
            "playlist_menu_download", "playlist_update_info", "playlist_menu_delete"),
            menuActions("select_playlist_context"))
    }

    @Test
    fun sheetActionsRemainScrollableAndHaveAccessibleTouchHeight() {
        val sheet = parse("layout/mywave_playlist_actions_sheet.xml")
        assertEquals("ScrollView", sheet.documentElement.tagName)
        val dimensions = parse("values/mywave_playlist_actions.xml").getElementsByTagName("dimen")
        val height = (0 until dimensions.length).map { dimensions.item(it) as Element }
            .single { it.getAttribute("name") == "mywave_playlist_action_height" }.textContent
        assertTrue(height.removeSuffix("dp").toInt() >= 48)
    }

    private fun menuActions(name: String): Set<String> {
        val items = parse("menu/$name.xml").getElementsByTagName("item")
        return (0 until items.length).map { (items.item(it) as Element)
            .getAttribute("android:id").substringAfter('/') }.toSet()
    }

    private fun parse(path: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(listOf(File("src/main/res/$path"), File("ultrasonic/src/main/res/$path"))
            .first(File::isFile))
}
