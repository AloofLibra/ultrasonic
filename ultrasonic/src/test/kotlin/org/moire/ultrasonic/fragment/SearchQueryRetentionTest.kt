package org.moire.ultrasonic.fragment

import android.app.Application
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.moire.ultrasonic.R
import org.moire.ultrasonic.activity.NavigationActivity
import org.moire.ultrasonic.app.UApp
import org.moire.ultrasonic.view.SearchQueryView
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [22], manifest = Config.NONE)
class SearchQueryRetentionTest {
    private var previousApp: UApp? = null

    @Before
    fun setup() {
        previousApp = UApp.instance
        val context = RuntimeEnvironment.getApplication()
        UApp.instance = mock<UApp>().also { whenever(it.applicationContext).thenReturn(context) }
    }

    @After
    fun teardown() {
        UApp.instance = previousApp
    }

    @Test
    fun unfinishedTextSurvivesMenuRemovalAndRecreation() {
        val activity = activity()
        val first = searchField(activity)
        first.setQuery("girugamesh incomplete", false)
        assertEquals("girugamesh incomplete", activity.searchQuery)
        first.onActionViewCollapsed()
        assertEquals("girugamesh incomplete", activity.searchQuery)
        val restored = searchField(activity)
        assertEquals("girugamesh incomplete", restored.query.toString())
        assertEquals("girugamesh incomplete", activity.searchQuery)
        assertFalse(restored.hasFocus())
    }

    @Test
    fun expandingAndCollapsingNeverSubmitsOrClearsTheDraft() {
        val activity = activity()
        val field = SearchQueryView(activity)
        var submitted = 0
        field.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextChange(newText: String) = false
            override fun onQueryTextSubmit(query: String): Boolean {
                submitted++
                return true
            }
        })
        field.setQuery("unfinished draft", false)
        repeat(2) {
            field.onActionViewExpanded()
            field.onActionViewCollapsed()
            assertEquals("unfinished draft", field.query.toString())
        }
        assertEquals(0, submitted)
    }

    @Test
    fun clearingTheFieldDoesNotResurrectThePreviousQuery() {
        val activity = activity()
        val field = searchField(activity)
        field.setQuery("old query", false)
        field.setQuery("", false)
        field.onActionViewCollapsed()
        assertEquals("", activity.searchQuery)
        assertEquals("", searchField(activity).query.toString())
    }

    private fun activity() = Robolectric.buildActivity(NavigationActivity::class.java).get().apply {
        setTheme(R.style.MyWaveTheme)
    }

    private fun searchField(activity: NavigationActivity): SearchQueryView {
        val toolbar = Toolbar(activity)
        toolbar.inflateMenu(R.menu.search_view_menu)
        activity.setupSearchField(toolbar.menu)
        return toolbar.menu.findItem(R.id.action_search).actionView as SearchQueryView
    }
}
