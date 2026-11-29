package org.moire.ultrasonic.fragment

import android.app.Application
import android.view.LayoutInflater
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.constraintlayout.widget.ConstraintLayout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.R
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22])
class EmptyStateLayoutTest {
    @Test
    fun emptyStateKeepsListContainerContractAndLoadsVectorOnAndroid51() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.MyWaveTheme)
        val view = LayoutInflater.from(context).inflate(R.layout.list_parts_empty_view, null)
        assertTrue(view.findViewById<android.view.View>(R.id.empty_list_view) is ConstraintLayout)
        assertNotNull(view.findViewById<TextView>(R.id.empty_list_text).compoundDrawables[1])
    }
}
