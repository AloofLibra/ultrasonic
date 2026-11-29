package org.moire.ultrasonic.view

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.SearchView

class SearchQueryView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : SearchView(context, attrs) {
    // AppCompat clears drafts when the toolbar removes or expands its action view.
    override fun onActionViewCollapsed() {
        val draft = query.toString()
        super.onActionViewCollapsed()
        setQuery(draft, false)
    }

    override fun onActionViewExpanded() {
        val draft = query.toString()
        super.onActionViewExpanded()
        setQuery(draft, false)
    }
}
