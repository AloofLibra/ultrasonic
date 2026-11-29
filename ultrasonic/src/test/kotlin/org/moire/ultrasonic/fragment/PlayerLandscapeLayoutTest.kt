package org.moire.ultrasonic.fragment

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PlayerLandscapeLayoutTest {
    @Test
    fun artworkAndQueueOccupyOnePaneWhilePlaybackControlsStayInTheOther() {
        val layout = listOf(
            File("src/main/res/layout-land/current_playing.xml"),
            File("ultrasonic/src/main/res/layout-land/current_playing.xml")
        ).first(File::isFile)
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(layout)
        val root = document.documentElement
        val children = root.childElements().single { it.tagName == "LinearLayout" }.childElements()
        val flipper = children.single { it.getAttribute("a:id").endsWith("current_playing_playlist_flipper") }
        val scroll = children.single { it.tagName == "androidx.core.widget.NestedScrollView" }
        assertTrue(scroll.getAttribute("a:fillViewport") == "true")
        val controls = scroll.childElements().single()
        assertTrue(controls.getAttribute("a:layout_height") == "wrap_content")

        assertTrue(flipper.childElements().any { it.tagName == "FrameLayout" })
        assertTrue(flipper.childElements().any { it.getAttribute("layout") == "@layout/current_playlist" })
        assertTrue(controls.childElements().any { it.getAttribute("layout") == "@layout/player_media_info" })
        assertTrue(controls.childElements().any { it.getAttribute("layout") == "@layout/player_slider" })
        assertTrue(controls.childElements().any { it.getAttribute("layout") == "@layout/media_buttons" })
        assertTrue(controls.childElements().any { it.getAttribute("layout") == "@layout/mywave_feedback" })
    }

    @Test
    fun navigationActivityRecreatesToLoadOrientationQualifiedLayouts() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("ultrasonic/src/main/AndroidManifest.xml")
        ).first(File::isFile)
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(manifest)
        val activities = document.getElementsByTagName("activity")
        val navigationActivity = (0 until activities.length)
            .mapNotNull { activities.item(it) as? Element }
            .single { it.getAttribute("android:name") == ".activity.NavigationActivity" }

        assertFalse(
            navigationActivity.getAttribute("android:configChanges").split('|').contains("orientation")
        )
    }

    @Test
    fun landscapeTrackActionsUseLargerTouchTargets() {
        val trackButtons = repoFile("res/layout/track_buttons.xml")
        val buttonElements = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(trackButtons)
            .documentElement
            .childElements()
            .filter { it.tagName == "com.google.android.material.button.MaterialButton" }
        val landscapeDimensionFile = listOf(
            File("src/main/res/values-land/dimens.xml"),
            File("ultrasonic/src/main/res/values-land/dimens.xml")
        ).firstOrNull(File::isFile)
        assertTrue("Landscape touch-target dimensions must exist", landscapeDimensionFile != null)
        if (landscapeDimensionFile == null) return
        val landscapeDimensions = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(landscapeDimensionFile)
            .getElementsByTagName("dimen")

        val trackButtonHeight = (0 until landscapeDimensions.length)
            .mapNotNull { landscapeDimensions.item(it) as? Element }
            .single { it.getAttribute("name") == "track_action_button_height" }
            .textContent

        assertTrue(buttonElements.isNotEmpty())
        assertTrue(buttonElements.all {
            it.getAttribute("android:layout_height") == "@dimen/track_action_button_height"
        })
        assertTrue(trackButtonHeight == "56dp")
    }

    private fun repoFile(path: String): File = listOf(
        File("src/main/$path"),
        File("ultrasonic/src/main/$path")
    ).first(File::isFile)

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
}
