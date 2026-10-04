/*
 * AlbumListFragment.kt
 * Copyright (C) 2009-2023 Ultrasonic developers
 *
 * Distributed under terms of the GNU GPLv3 license.
 */

package org.moire.ultrasonic.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.LiveData
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.moire.ultrasonic.NavigationGraphDirections
import org.moire.ultrasonic.R
import org.moire.ultrasonic.adapters.AlbumGridDelegate
import org.moire.ultrasonic.adapters.AlbumRowDelegate
import org.moire.ultrasonic.adapters.PopupMenuFactory
import org.moire.ultrasonic.data.ActiveServerProvider
import org.moire.ultrasonic.domain.Album
import org.moire.ultrasonic.model.AlbumListModel
import org.moire.ultrasonic.util.LayoutType
import org.moire.ultrasonic.util.Settings
import org.moire.ultrasonic.view.FilterButtonBar
import org.moire.ultrasonic.view.SortOrder
import org.moire.ultrasonic.view.ViewCapabilities

/**
 * Displays a list of Albums from the media library
 *
 * Initial layout and sort order are passed through the fragment's arguments, never through
 * constructor parameters: OS-driven recreation instantiates fragments with the default
 * constructor, and only arguments survive that.
 */
class AlbumListFragment :
    EntryListFragment<Album>(),
    FilterableFragment {

    private var layoutType: LayoutType = LayoutType.LIST
    private var orderType: SortOrder? = null

    private val popupMenuFactory: PopupMenuFactory by inject()

    private var filterButtonBar: FilterButtonBar? = null

    /**
     * The ViewModel to use to get the data
     */
    override val listModel: AlbumListModel by viewModel()

    /**
     * The id of the main layout
     */
    override val mainLayout: Int = R.layout.list_layout_generic

    /**
     * Whether to refresh the data onViewCreated
     */
    override val refreshOnCreation: Boolean = false

    private val navArgs: AlbumListFragmentArgs by navArgs()

    private var selectedGenre: String? = null

    /**
     * The central function to pass a query to the model and return a LiveData object
     */
    override fun getLiveData(refresh: Boolean, append: Boolean): LiveData<List<Album>> {
        fetchAlbums(refresh)

        return listModel.list
    }

    private fun fetchAlbums(
        refresh: Boolean = navArgs.refresh,
        append: Boolean = navArgs.append,
        newSortOrderChosen: Boolean = false
    ) {
        // All branching and coroutine handling lives in the model; the fragment only
        // forwards its state.
        listModel.fetchAlbums(
            byArtist = navArgs.byArtist,
            artistId = navArgs.id,
            artistName = navArgs.title,
            orderType = orderType,
            fallbackListType = navArgs.type,
            size = navArgs.size,
            offset = navArgs.offset,
            refresh = refresh,
            append = append,
            selectedGenre = selectedGenre,
            newSortOrderChosen = newSortOrderChosen
        )
    }

    override fun setLayoutType(newType: LayoutType) {
        layoutType = newType
        viewManager = if (layoutType == LayoutType.LIST) {
            LinearLayoutManager(this.context)
        } else {
            GridLayoutManager(this.context, ROWS)
        }

        listView!!.layoutManager = viewManager

        // Attach our onScrollListener
        val scrollListener = object : EndlessScrollListener(viewManager, ALBUM_VISIBLE_THRESHOLD) {
            override fun onLoadMore(page: Int, totalItemsCount: Int, view: RecyclerView?) {
                // Triggered only when new data needs to be appended to the list
                // Add whatever code is needed to append new items to the bottom of the list
                fetchAlbums(append = true)
            }
        }

        listView!!.addOnScrollListener(scrollListener)
    }

    override fun setOrderType(newOrder: SortOrder) {
        orderType = newOrder

        // Persist to the arguments as well: instance state alone is lost on process death,
        // and Settings is only written for the main Albums tab.
        arguments?.putString(ARG_ORDER_TYPE, newOrder.name)

        // Only persist the sort order for the main Albums tab (not artist-specific views)
        if (!navArgs.byArtist) {
            Settings.lastAlbumSortOrder = newOrder.name
        }

        // If we are on an Artist page we just need to reorder the list. Otherwise refetch
        if (navArgs.byArtist) {
            listModel.sortListByOrder(newOrder)
        } else {
            fetchAlbums(refresh = true, append = false, newSortOrderChosen = true)
        }
    }

    override fun getOrderType(): SortOrder? = orderType

    override var viewCapabilities: ViewCapabilities = ViewCapabilities(
        supportsGrid = true,
        supportedSortOrders = getListOfSortOrders()
    )

    @Suppress("ComplexMethod")
    private fun getListOfSortOrders(): List<SortOrder> {
        val useId3 = Settings.id3TagsEnabledOnline
        val useId3Offline = Settings.id3TagsEnabledOffline
        val isOnline = !activeServerProvider.isOffline()

        val supported = mutableListOf<SortOrder>()

        if (isOnline || useId3Offline) {
            supported.add(SortOrder.NEWEST)
        }
        if (isOnline) {
            supported.add(SortOrder.RECENT)
        }
        if (isOnline) {
            supported.add(SortOrder.FREQUENT)
        }
        if (isOnline && !useId3) {
            supported.add(SortOrder.HIGHEST)
        }
        if (isOnline) {
            supported.add(SortOrder.RANDOM)
        }
        if (isOnline) {
            supported.add(SortOrder.STARRED)
        }
        if (isOnline || useId3Offline) {
            supported.add(SortOrder.BY_NAME)
        }
        if (isOnline || useId3Offline) {
            supported.add(SortOrder.BY_ARTIST)
        }
        if (isOnline || useId3Offline) {
            supported.add(SortOrder.BY_GENRE)
        }

        return supported
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initial state comes from the arguments (written by the creator of the fragment
        // and preserved by the OS across recreation), then the instance state wins if present.
        arguments?.let { args ->
            args.getString(ARG_LAYOUT_TYPE)?.let { layoutType = LayoutType.valueOf(it) }
            args.getString(ARG_ORDER_TYPE)?.let { orderType = SortOrder.fromName(it) }
        }
        savedInstanceState?.let { state ->
            state.getString(ARG_ORDER_TYPE)?.let { orderType = SortOrder.fromName(it) }
            selectedGenre = state.getString(ARG_SELECTED_GENRE)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val layout = if (navArgs.byArtist) R.layout.list_layout_filterable else mainLayout
        return inflater.inflate(layout, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Handler for genre selection dialog. Invoked if the user selects "By Genre" in the
        // orderType dropdown menu.
        childFragmentManager.setFragmentResultListener(
            ItemSelectionDialogFragment.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            if (bundle.getBoolean(ItemSelectionDialogFragment.RESULT_CANCELLED)) {
                swipeRefresh?.isRefreshing = false
                return@setFragmentResultListener
            }
            val genreName = bundle.getString(ItemSelectionDialogFragment.RESULT_SELECTED_ITEM)
            if (genreName != null) {
                selectedGenre = genreName
                fetchAlbums(refresh = true, append = false)
            }
        }

        // The model requests the genre selection dialog whenever a fetch needs the user
        // to pick a genre ("By Genre" in the orderType dropdown menu).
        listModel.genreSelectionRequest.observe(viewLifecycleOwner) { genres ->
            if (genres.isEmpty()) return@observe
            if (childFragmentManager.findFragmentByTag(ItemSelectionDialogFragment.TAG) == null) {
                ItemSelectionDialogFragment.create(
                    R.string.main_genres_title,
                    genres.toTypedArray()
                ).show(childFragmentManager, ItemSelectionDialogFragment.TAG)
            }
        }

        // Setup refresh handler
        swipeRefresh = view.findViewById(refreshListId)
        swipeRefresh?.setOnRefreshListener {
            fetchAlbums(refresh = true)
        }

        // In most cases this fragment will be hosted by a ViewPager2 in the MainFragment,
        // which provides its own FilterBar.
        // But when we are looking at the Albums of a specific Artist this Fragment is standalone,
        // so we need to setup the FilterBar here..
        if (navArgs.byArtist) {
            setTitle(navArgs.title)
            setupFilterBar(view)
        }

        // Get a reference to the listView
        listView = view.findViewById(recyclerViewId)

        setLayoutType(layoutType)

        // Magic to switch between different view layouts:
        // We register two delegates, one which layouts grid items and one which layouts row items
        // Based on the current status of the ViewType, the right delegate is picked.
        viewAdapter.register(Album::class).to(
            AlbumRowDelegate(
                ::onItemClick,
                ::onContextMenuItemSelected,
                imageLoaderProvider = imageLoaderProvider,
                popupMenuFactory = popupMenuFactory
            ),
            AlbumGridDelegate(
                ::onItemClick,
                ::onContextMenuItemSelected,
                imageLoaderProvider,
                popupMenuFactory
            )
        ).withKotlinClassLinker { _, _ ->
            when (layoutType) {
                LayoutType.COVER -> AlbumGridDelegate::class
                LayoutType.LIST -> AlbumRowDelegate::class
            }
        }

        emptyTextView.setText(R.string.select_album_empty)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(ARG_ORDER_TYPE, orderType?.name)
        outState.putString(ARG_SELECTED_GENRE, selectedGenre)
    }

    private fun setupFilterBar(view: View) {
        // Load last layout from settings
        layoutType = LayoutType.from(Settings.lastViewType)
        filterButtonBar = view.findViewById(R.id.filter_button_bar)
        filterButtonBar!!.setOnLayoutTypeChangedListener(::setLayoutType)
        filterButtonBar!!.setOnOrderChangedListener(::setOrderType)
        filterButtonBar!!.configureWithCapabilities(
            ViewCapabilities(
                supportsGrid = true,
                supportedSortOrders = listOf(
                    SortOrder.BY_NAME,
                    SortOrder.BY_YEAR
                )
            ),
            orderType
        )

        // Set layout toggle Chip to correct state
        filterButtonBar!!.setLayoutType(layoutType)
    }

    override fun onItemClick(item: Album) {
        val action = NavigationGraphDirections.toTrackCollection(
            item.id,
            isAlbum = item.isDirectory,
            name = item.title,
            parentId = item.parent
        )
        findNavController().navigate(action)
    }

    companion object {
        private const val ROWS = 3
        private const val ALBUM_VISIBLE_THRESHOLD = 20

        /** Key for the initial [LayoutType], stored in the arguments by the creator. */
        const val ARG_LAYOUT_TYPE = "album_list_layout_type"

        /** Key for the sort order override, stored in the arguments and instance state. */
        const val ARG_ORDER_TYPE = "album_list_order_type"
        private const val ARG_SELECTED_GENRE = "album_list_selected_genre"
    }
}
