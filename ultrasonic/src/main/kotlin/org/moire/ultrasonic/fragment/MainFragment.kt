/*
 * MainFragment.kt
 * Copyright (C) 2009-2022 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.lang.ref.SoftReference
import kotlin.collections.HashMap
import kotlin.collections.hashMapOf
import kotlin.collections.set
import kotlinx.coroutines.launch
import org.koin.androidx.scope.ScopeFragment
import org.moire.ultrasonic.NavigationGraphDirections
import org.moire.ultrasonic.R
import org.moire.ultrasonic.api.subsonic.models.AlbumListType
import org.moire.ultrasonic.service.UltrasonicBus
import org.moire.ultrasonic.util.LayoutType
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.view.EMPTY_CAPABILITIES
import org.moire.ultrasonic.view.FilterButtonBar
import org.moire.ultrasonic.view.SortOrder
import org.moire.ultrasonic.view.ViewCapabilities
import timber.log.Timber

class MainFragment : ScopeFragment() {

    private var filterButtonBar: FilterButtonBar? = null
    private var layoutType: LayoutType = LayoutType.COVER
    private var binding: View? = null

    private lateinit var musicCollectionAdapter: MusicCollectionAdapter
    private lateinit var viewPager: ViewPager2
    private var pageChangeCallback: OnPageChangeCallback? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        Timber.i("onCreate")
        binding = inflater.inflate(R.layout.primary, container, false)
        return binding!!
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Load last layout from settings
        layoutType = LayoutType.from(Settings.lastViewType)

        // Init ViewPager2
        musicCollectionAdapter = MusicCollectionAdapter(this, layoutType)
        viewPager = binding!!.findViewById(R.id.pager)
        viewPager.adapter = musicCollectionAdapter

        filterButtonBar = binding!!.findViewById(R.id.filter_button_bar)
        musicCollectionAdapter.filterButtonBar = filterButtonBar

        filterButtonBar!!.setOnLayoutTypeChangedListener {
            updateLayoutTypeOnCurrentFragment(it)
        }

        filterButtonBar!!.setOnOrderChangedListener {
            updateSortOrderOnCurrentFragment(it)
        }

        // Set layout toggle Chip to correct state
        filterButtonBar!!.setLayoutType(layoutType)

        // Reconfigure available capabilities when we switch between online and offline mode.
        viewLifecycleOwner.lifecycleScope.launch {
            UltrasonicBus.activeServerChanged.collect {
                val frag = findCurrentFragment()
                filterButtonBar!!.configureWithCapabilitiesFromFragment(frag)
            }
        }

        // Listen to changes in the current page (=fragment)
        val navigation = view.findViewById<BottomNavigationView>(R.id.library_navigation)
        val originalNavigationPaddingBottom = navigation.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(navigation) { navView, insets ->
            val bottomInset = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            ).bottom
            val bottomPadding = originalNavigationPaddingBottom + bottomInset
            if (navView.paddingBottom != bottomPadding) {
                navView.setPadding(
                    navView.paddingLeft,
                    navView.paddingTop,
                    navView.paddingRight,
                    bottomPadding
                )
            }
            insets
        }
        val navigationItems = listOf(
            R.id.library_artists,
            R.id.library_albums,
            R.id.library_playlists,
            R.id.library_songs,
            R.id.library_genres
        )
        navigation.setOnItemSelectedListener { item ->
            val position = navigationItems.indexOf(item.itemId)
            if (position < 0) {
                false
            } else {
                if (viewPager.currentItem != position) viewPager.currentItem = position
                true
            }
        }
        pageChangeCallback = object : OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)

                Timber.i("On Page changed $position")
                navigation.selectedItemId = navigationItems[position]

                // This is a bit tricky. We need to configure the FilterButtonBar based on the
                // fragments capabilities. But this function can be called before the fragment has
                // been created, and the ViewPager might create the fragments in arbitrary order.
                // Therefore we store a flag in the Adapter, to signal that the next created
                // fragment of the given position should propagate its capabilities
                val frag = findFragmentAtPosition(childFragmentManager, position)
                if (frag != null) {
                    filterButtonBar!!.configureWithCapabilitiesFromFragment(frag)
                } else {
                    musicCollectionAdapter.propagateCapabilitiesMatcher = position
                }
            }
        }.also(viewPager::registerOnPageChangeCallback)
        navigation.selectedItemId = navigationItems[viewPager.currentItem]
    }

    private fun updateLayoutTypeOnCurrentFragment(it: LayoutType) {
        val curFrag = findCurrentFragment()

        if (curFrag is FilterableFragment) {
            curFrag.setLayoutType(it)
        }

        Settings.lastViewType = layoutType.value
    }

    private fun updateSortOrderOnCurrentFragment(it: SortOrder) {
        val curFrag = findCurrentFragment()

        if (curFrag is FilterableFragment) {
            curFrag.setOrderType(it)
        }
    }

    private fun findCurrentFragment(): Fragment? =
        findFragmentAtPosition(childFragmentManager, viewPager.currentItem)

    private fun findFragmentAtPosition(fragmentManager: FragmentManager, position: Int): Fragment? {
        // If a fragment was recently created and never shown the fragment manager might not
        // hold a reference to it. Fallback on the WeakMap instead.
        return fragmentManager.findFragmentByTag("f${musicCollectionAdapter.getItemId(position)}")
            ?: musicCollectionAdapter.fragmentMap[position]?.get()
    }

    override fun onDestroyView() {
        pageChangeCallback?.let(viewPager::unregisterOnPageChangeCallback)
        pageChangeCallback = null
        viewPager.adapter = null
        filterButtonBar = null
        binding = null
        super.onDestroyView()
    }
}

private fun FilterButtonBar.configureWithCapabilitiesFromFragment(frag: Fragment?) {
    if (frag is FilterableFragment) {
        Timber.w("Setting kapas: ${frag.viewCapabilities}")
        this.configureWithCapabilities(frag.viewCapabilities, frag.getOrderType())
    } else {
        Timber.w("Setting kapas: $EMPTY_CAPABILITIES")
        this.configureWithCapabilities(EMPTY_CAPABILITIES)
    }
}

@Suppress("MagicNumber")
class MusicCollectionAdapter(fragment: Fragment, initialType: LayoutType = LayoutType.LIST) :
    FragmentStateAdapter(fragment) {

    var filterButtonBar: FilterButtonBar? = null
    private var layoutType: LayoutType = initialType

    var propagateCapabilitiesMatcher: Int? = null

    // viewPager.findFragmentAtPosition(childFragmentManager, position) is sometimes delayed..
    var fragmentMap: HashMap<Int, SoftReference<Fragment>> = hashMapOf()

    private val pageIds = listOf(0L, 1L, 4L, 2L, 3L)

    override fun getItemCount(): Int = pageIds.size

    override fun getItemId(position: Int): Long = pageIds[position]

    override fun containsItem(itemId: Long): Boolean = itemId in pageIds

    override fun createFragment(position: Int): Fragment {
        Timber.i("Creating new fragment at position: $position")

        val action = when (position) {
            0 -> NavigationGraphDirections.toArtistList()

            1 -> NavigationGraphDirections.toAlbumList(
                AlbumListType.NEWEST,
                size = Settings.maxAlbums
            )

            2 -> NavigationGraphDirections.toPlaylistFragment()

            3 -> NavigationGraphDirections.toTrackCollection()

            else -> NavigationGraphDirections.toGenreList()
        }

        val fragment = when (position) {
            0 -> ArtistListFragment()
            1 -> AlbumListFragment()
            2 -> PlaylistsFragment()
            3 -> TrackCollectionFragment()
            else -> SelectGenreFragment()
        }

        // Initial state (layout type / sort order overrides) is passed through the arguments,
        // not constructor parameters: OS-driven recreation instantiates fragments with the
        // default constructor, and only the arguments survive that.
        val args = action.arguments
        applyInitialFragmentState(position, args)
        fragment.arguments = args
        fragmentMap[position] = SoftReference(fragment)

        // See comment in onPageSelected
        if (propagateCapabilitiesMatcher == position) {
            Timber.w("Setting capacities while creating, $position")
            propagateCapabilitiesMatcher = null
            filterButtonBar!!.configureWithCapabilitiesFromFragment(fragment)
        }

        return fragment
    }

    private fun applyInitialFragmentState(position: Int, args: Bundle) {
        when (position) {
            1 -> {
                args.putString(AlbumListFragment.ARG_LAYOUT_TYPE, layoutType.name)
                Settings.lastAlbumSortOrder
                    .takeIf { it.isNotEmpty() }
                    ?.let { args.putString(AlbumListFragment.ARG_ORDER_TYPE, it) }
            }

            3 -> {
                val savedOrder = Settings.lastSongsSortOrder
                    .takeIf { it.isNotEmpty() }
                    ?: SortOrder.RANDOM.name
                args.putString(TrackCollectionFragment.ARG_SORT_ORDER, savedOrder)
            }
        }
    }
}

interface FilterableFragment {
    fun setLayoutType(newType: LayoutType) {}
    fun setOrderType(newOrder: SortOrder)
    fun getOrderType(): SortOrder? = null
    var viewCapabilities: ViewCapabilities
}
