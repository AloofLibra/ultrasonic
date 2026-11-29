package org.moire.ultrasonic.fragment

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class MyWaveLayoutTest {
    @Test
    fun miniPlayerKeepsReadableMetadataAndAccessiblePlaybackControl() {
        val mini = elements("layout/now_playing.xml")
        assertTrue(mini.ids().containsAll(setOf(
            "now_playing", "now_playing_title", "now_playing_artist", "now_playing_control_play"
        )))
        val play = mini.single { it.getAttribute("a:id") == "@+id/now_playing_control_play" }
        assertEquals("48dp", play.getAttribute("a:layout_width"))
        assertEquals("48dp", play.getAttribute("a:layout_height"))
        for (id in listOf("now_playing_title", "now_playing_artist")) {
            val text = mini.single { it.getAttribute("a:id") == "@+id/$id" }
            assertEquals("match_parent", text.getAttribute("a:layout_width"))
            assertEquals("true", text.getAttribute("a:singleLine"))
        }
    }

    @Test
    fun homeAndPrimaryNavigationKeepAllActionsAfterRotation() {
        val homeIds = setOf(
            "start_wave", "wave_orbit", "wave_loading", "wave_discovery", "wave_status", "home_continue", "home_favorites",
            "home_playlists", "home_discover", "home_downloads", "home_upload", "home_server"
        )
        val navigationIds = setOf("nav_home", "nav_library", "nav_search", "nav_downloads")
        for (folder in listOf("layout", "layout-land")) {
            assertTrue(elements("$folder/mywave_home.xml").ids().containsAll(homeIds))
            assertTrue(elements("$folder/navigation_activity.xml").ids().containsAll(navigationIds))
        }
        val portrait = elements("layout/navigation_activity.xml").single {
            it.getAttribute("a:id") == "@+id/primary_navigation"
        }
        val landscape = elements("layout-land/navigation_activity.xml").single {
            it.getAttribute("a:id") == "@+id/primary_navigation"
        }
        assertEquals("horizontal", portrait.getAttribute("a:orientation"))
        assertEquals("vertical", landscape.getAttribute("a:orientation"))
    }

    @Test
    fun feedbackIsAlwaysReachableAndCarTransportHasLargeTouchTargets() {
        val feedback = elements("layout/mywave_feedback.xml")
        assertTrue(feedback.ids().containsAll(setOf(
            "mywave_dislike", "mywave_add_to_playlist", "mywave_queue"
        )))
        assertTrue(elements("layout/mywave_player_header.xml").ids().contains("mywave_source"))
        assertTrue(elements("layout/player_media_info.xml").ids().contains("mywave_like"))
        for (folder in listOf("layout", "layout-land")) {
            assertTrue(elements("$folder/current_playing.xml").any {
                it.getAttribute("layout") == "@layout/mywave_feedback"
            })
        }
        val buttons = elements("layout-land/media_buttons.xml").filter {
            it.getAttribute("a:id").startsWith("@+id/button_")
        }
        assertTrue(buttons.isNotEmpty())
        assertTrue(buttons.all {
            it.getAttribute("a:layout_height").removeSuffix("dp").toInt() >= 56
        })
    }

    private fun elements(path: String): List<Element> {
        val file = listOf(
            File("src/main/res/$path"), File("ultrasonic/src/main/res/$path")
        ).first(File::isFile)
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            .getElementsByTagName("*")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun List<Element>.ids(): Set<String> =
        map { it.getAttribute("a:id").substringAfter("@+id/") }.toSet()
}
