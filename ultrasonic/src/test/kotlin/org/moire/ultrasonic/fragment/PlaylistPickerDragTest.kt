package org.moire.ultrasonic.fragment

import android.app.Activity
import android.app.Application
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.R
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22])
class PlaylistPickerDragTest {
    private lateinit var dialog: BottomSheetDialog
    private lateinit var header: View
    private lateinit var list: ListView
    private val fragment = AddToPlaylistDialog()

    @Before
    fun setup() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.MyWaveTheme)
        dialog = BottomSheetDialog(activity)
        val content = LayoutInflater.from(activity).inflate(R.layout.add_to_playlist, null)
        header = content.findViewById(R.id.playlist_add_header)
        list = content.findViewById(R.id.playlist_add_list)
        list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1,
            (1..40).map { "Playlist $it" })
        dialog.setContentView(content)
        dialog.show()
        fragment.configureSheetDrag(dialog, header)
        dialog.window!!.decorView.apply {
            measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
            layout(0, 0, 400, 800)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun teardown() = dialog.dismiss()

    @Test
    fun listScrollsInBothDirectionsAndCannotDismissTheSheetAtItsTop() {
        swipe(list, -140f)
        val scrolled = list.firstVisiblePosition
        assertTrue("The long list must scroll", scrolled > 0)
        swipe(list, 140f)
        assertTrue("The list must scroll back", list.firstVisiblePosition < scrolled)
        swipe(list, 140f)
        assertTrue(dialog.isShowing)
        assertEquals(0f, dialog.findViewById<View>(
            com.google.android.material.R.id.design_bottom_sheet)!!.translationY)
    }

    @Test
    fun onlyAPullFromTheHeaderDismissesTheSheet() {
        swipe(header, 20f)
        assertTrue(dialog.isShowing)
        swipe(header, 100f, cancel = true)
        assertTrue(dialog.isShowing)
        swipe(header, 100f)
        assertFalse(dialog.isShowing)
    }

    @Test
    fun headerCannotDismissWhileSaving() {
        fragment.isCancelable = false
        swipe(header, 100f)
        assertTrue(dialog.isShowing)
    }

    private fun swipe(target: View, distance: Float, cancel: Boolean = false) {
        val decor = dialog.window!!.decorView
        val location = IntArray(2).also(target::getLocationInWindow)
        val startX = location[0] + target.width / 2f
        val startY = location[1] + if (target === list) target.height / 2f else 12f
        val start = SystemClock.uptimeMillis()
        fun event(action: Int, fraction: Float) {
            MotionEvent.obtain(start, start + (fraction * 800).toLong(), action,
                startX, startY + distance * fraction, 0).also {
                decor.dispatchTouchEvent(it)
                it.recycle()
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }
        event(MotionEvent.ACTION_DOWN, 0f)
        for (step in 1..16) event(MotionEvent.ACTION_MOVE, step / 16f)
        event(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, 1f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
    }
}
