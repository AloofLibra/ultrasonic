package org.moire.ultrasonic.fragment

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PlayerDesignLayoutTest {
    @Test
    fun artworkIsRoundedInBothOrientations() {
        for (folder in listOf("layout", "layout-land")) {
            val artwork = elements("$folder/current_playing.xml").single {
                it.getAttribute("a:id") == "@+id/current_playing_album_art_image"
            }
            assertEquals("com.google.android.material.imageview.ShapeableImageView", artwork.tagName)
            assertEquals("@style/MyWavePlayerArt", artwork.getAttribute("app:shapeAppearanceOverlay"))
            assertTrue(artwork.getAttribute("a:contentDescription").isNotBlank())
        }
    }

    @Test
    fun miniLikeAndPlayHaveIndependentAccessibleTouchTargets() {
        val mini = elements("layout/now_playing.xml")
        for (id in listOf("mywave_mini_like", "now_playing_control_play")) {
            val button = mini.single { it.getAttribute("a:id") == "@+id/$id" }
            assertEquals("48dp", button.getAttribute("a:layout_width"))
            assertEquals("48dp", button.getAttribute("a:layout_height"))
            assertTrue(button.getAttribute("a:contentDescription").isNotBlank())
        }
    }

    @Test
    fun playerOwnsAccessibleHeaderAndRoundPrimaryControls() {
        val header = elements("layout/mywave_player_header.xml")
        for (id in listOf("mywave_player_header", "mywave_player_close", "mywave_player_more")) {
            assertTrue(header.any { it.getAttribute("a:id") == "@+id/$id" })
        }
        for (folder in listOf("layout", "layout-land")) {
            assertTrue(elements("$folder/current_playing.xml").any {
                it.getAttribute("layout") == "@layout/mywave_player_header"
            })
            val controls = elements("$folder/media_buttons.xml")
            for (id in listOf("button_start", "button_pause", "button_stop")) {
                val button = controls.single { it.getAttribute("a:id") == "@+id/$id" }
                assertEquals(button.getAttribute("a:layout_width"), button.getAttribute("a:layout_height"))
                for (edge in listOf("Left", "Right", "Top", "Bottom")) {
                    assertEquals("0dp", button.getAttribute("a:inset$edge"))
                }
            }
        }
    }

    private fun elements(path: String): List<Element> {
        val file = listOf(File("src/main/res/$path"), File("ultrasonic/src/main/res/$path"))
            .first(File::isFile)
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            .getElementsByTagName("*")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }
}
