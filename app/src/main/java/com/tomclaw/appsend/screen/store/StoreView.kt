package com.tomclaw.appsend.screen.store

import android.annotation.SuppressLint
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.ViewFlipper
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.jakewharton.rxrelay3.PublishRelay
import com.tomclaw.appsend.R
import com.tomclaw.appsend.core.content.ContentFlag
import com.tomclaw.appsend.screen.store.adapter.ItemListener
import com.tomclaw.appsend.screen.store.adapter.app.AppGridAdapter
import com.tomclaw.appsend.screen.store.adapter.app.AppItem
import com.tomclaw.appsend.screen.store.adapter.app.StoreCategorySection
import com.tomclaw.appsend.screen.store.adapter.app.StoreCategorySectionsAdapter
import com.tomclaw.appsend.util.ActionItem
import com.tomclaw.appsend.util.ActionsAdapter
import com.tomclaw.appsend.util.adapter.SimpleRecyclerAdapter
import com.tomclaw.appsend.util.clicks
import com.tomclaw.appsend.util.hideWithAlphaAnimation
import com.tomclaw.appsend.util.showWithAlphaAnimation
import com.tomclaw.appsend.util.svgToDrawable
import io.reactivex.rxjava3.core.Observable

data class StoreFilterSelection(
    val openSource: Boolean,
    val exclusive: Boolean,
    val hideSuspicious: Boolean,
    val hideMalware: Boolean,
    val hiddenContentCodes: Set<String>?,
    val blockedTagsChanged: Boolean = false,
)

interface StoreView {

    fun showProgress()

    fun showContent()

    fun contentUpdated()

    fun contentUpdated(position: Int)

    fun setItems(items: List<AppItem>) {}

    fun setCategorySections(sections: List<StoreCategorySection>) {}

    fun setSectionMode(enabled: Boolean) {}

    fun sectionHeaderClicks(): Observable<Int> = Observable.never()

    fun sectionAppClicks(): Observable<AppItem> = Observable.never()

    fun sectionLoadMore(): Observable<Int> = Observable.never()

    fun sectionListEndReached(): Observable<Unit> = Observable.never()

    fun getRecentlyUploadedTitle(): String = "Recently uploaded"

    fun showPlaceholder()

    fun showError()

    fun showCategories(items: List<CategoryDropdownItem>)

    fun setSelectedCategory(item: CategoryDropdownItem)

    fun setFilters(openSource: Boolean, exclusive: Boolean)

    fun setActiveFilterCount(count: Int)

    fun scrollToTop()

    fun stopPullRefreshing()

    fun isPullRefreshing(): Boolean

    fun retryClicks(): Observable<Unit>

    fun refreshClicks(): Observable<Unit>

    fun categorySelectedClicks(): Observable<Int>

    fun openSourceClicks(): Observable<Boolean>

    fun exclusiveClicks(): Observable<Boolean>

    fun showContentFilter(flags: List<ContentFlag>)

    fun contentFilterClicks(): Observable<Unit>

    fun filterClicks(): Observable<Unit>

    fun filterApplied(): Observable<StoreFilterSelection>

    fun openFilterSheet(
        openSource: Boolean,
        exclusive: Boolean,
        hideSuspicious: Boolean,
        hideMalware: Boolean,
    )

    fun showSheetContentFilter(data: ContentFilterData)

    fun showSheetContentFilterUnavailable()

    fun showContentFilterSaveError()

}

class StoreViewImpl(
    private val view: View,
    filters: View,
    private val preferences: StorePreferencesProvider,
    private val adapter: SimpleRecyclerAdapter,
    itemListener: ItemListener,
) : StoreView {

    private val context = view.context
    private val refresher: SwipeRefreshLayout = view.findViewById(R.id.swipe_refresh)
    private val flipper: ViewFlipper = view.findViewById(R.id.view_flipper)
    private val overlayProgress: View = view.findViewById(R.id.overlay_progress)
    private val recycler: RecyclerView = view.findViewById(R.id.recycler)
    private val error: TextView = view.findViewById(R.id.error_text)
    private val retryButton: View = view.findViewById(R.id.button_retry)
    private val categoryChip: Chip = filters.findViewById(R.id.chip_category)
    private val filterChip: Chip = filters.findViewById(R.id.chip_filter)

    private val retryRelay = PublishRelay.create<Unit>()
    private val refreshRelay = PublishRelay.create<Unit>()
    private val categorySelectedRelay = PublishRelay.create<Int>()
    private val openSourceRelay = PublishRelay.create<Boolean>()
    private val exclusiveRelay = PublishRelay.create<Boolean>()
    private val contentFilterRelay = PublishRelay.create<Unit>()
    private val filterRelay = PublishRelay.create<Unit>()
    private val filterAppliedRelay = PublishRelay.create<StoreFilterSelection>()

    private val gridAdapter = AppGridAdapter(itemListener)
    private var isGridMode: Boolean? = null
    private var isSectionMode: Boolean = false
    private val sectionHeaderRelay = PublishRelay.create<Int>()
    private val sectionAppRelay = PublishRelay.create<AppItem>()
    private val sectionLoadMoreRelay = PublishRelay.create<Int>()
    private val sectionListEndReachedRelay = PublishRelay.create<Unit>()
    private val sectionsAdapter = StoreCategorySectionsAdapter(
        onHeaderClick = { categoryId -> sectionHeaderRelay.accept(categoryId) },
        onAppClick = { app -> sectionAppRelay.accept(app) },
        onLoadMore = { categoryId -> sectionLoadMoreRelay.accept(categoryId) },
    )

    private var categories: List<CategoryDropdownItem> = emptyList()

    private var activeSheetDialog: BottomSheetDialog? = null
    private var sheetProgress: ProgressBar? = null
    private var sheetMessage: TextView? = null
    private var sheetSwitchesContainer: LinearLayout? = null
    private var sheetContentCatalog: List<ContentFlag> = emptyList()
    private var sheetContentHidden: MutableSet<String> = mutableSetOf()
    private var sheetContentLoaded: Boolean = false
    private var sheetContentChanged: Boolean = false

    init {
        adapter.setHasStableIds(true)
        applyLayoutMode()
        if (!(preferences.isGridLayout() && isSectionMode)) {
            recycler.itemAnimator = DefaultItemAnimator()
            recycler.itemAnimator?.changeDuration = DURATION_MEDIUM
        } else {
            recycler.itemAnimator = null
        }
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || isGridMode != true || !isSectionMode) return
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val total = lm.itemCount
                if (total > 0 && lm.findLastVisibleItemPosition() >= total - 2) {
                    sectionListEndReachedRelay.accept(Unit)
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE && isGridMode == true && isSectionMode) {
                    val total = sectionsAdapter.itemCount
                    if (total > 0 && !recyclerView.canScrollVertically(1)) {
                        sectionListEndReachedRelay.accept(Unit)
                    }
                }
            }
        })
        refresher.setOnRefreshListener { refreshRelay.accept(Unit) }
        retryButton.clicks(retryRelay)
        categoryChip.setOnClickListener { showCategoryPicker() }
        filterChip.setOnClickListener { filterRelay.accept(Unit) }
    }

    fun applyLayoutMode(force: Boolean = false) {
        val grid = preferences.isGridLayout()
        val showSections = grid && isSectionMode
        if (!force && isGridMode == grid && ((showSections && recycler.adapter === sectionsAdapter) || (!showSections && grid && recycler.adapter === gridAdapter) || (!grid && recycler.adapter === adapter))) {
            return
        }
        isGridMode = grid
        val density = context.resources.displayMetrics.density
        val sidePad = if (grid && !showSections) (4 * density).toInt() else 0
        recycler.setPadding(sidePad, recycler.paddingTop, sidePad, recycler.paddingBottom)
        when {
            showSections -> {
                recycler.itemAnimator = null
                recycler.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
                recycler.adapter = sectionsAdapter
            }
            grid -> {
                recycler.itemAnimator = DefaultItemAnimator()
                recycler.itemAnimator?.changeDuration = DURATION_MEDIUM
                val spanCount = if (context.resources.configuration.screenWidthDp >= 360) 5 else 4
                recycler.layoutManager = GridLayoutManager(context, spanCount)
                recycler.adapter = gridAdapter
            }
            else -> {
                recycler.itemAnimator = DefaultItemAnimator()
                recycler.itemAnimator?.changeDuration = DURATION_MEDIUM
                recycler.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
                recycler.adapter = adapter
            }
        }
    }

    override fun setSectionMode(enabled: Boolean) {
        isSectionMode = enabled
        applyLayoutMode(force = true)
    }

    override fun setCategorySections(sections: List<StoreCategorySection>) {
        sectionsAdapter.submitSections(sections)
    }

    override fun sectionHeaderClicks(): Observable<Int> = sectionHeaderRelay

    override fun sectionAppClicks(): Observable<AppItem> = sectionAppRelay

    override fun sectionLoadMore(): Observable<Int> = sectionLoadMoreRelay

    override fun sectionListEndReached(): Observable<Unit> = sectionListEndReachedRelay

    override fun getRecentlyUploadedTitle(): String = context.getString(R.string.recently_uploaded)

    override fun showContentFilter(flags: List<ContentFlag>) {
        // Displayed inside the Filter bottom sheet and reflected in filter chip count.
    }

    override fun contentFilterClicks(): Observable<Unit> = contentFilterRelay

    override fun filterClicks(): Observable<Unit> = filterRelay

    override fun filterApplied(): Observable<StoreFilterSelection> = filterAppliedRelay

    override fun setActiveFilterCount(count: Int) {
        filterChip.text = if (count > 0) {
            context.getString(R.string.store_filter_count, count)
        } else {
            context.getString(R.string.store_filter)
        }
    }

    override fun openFilterSheet(
        openSource: Boolean,
        exclusive: Boolean,
        hideSuspicious: Boolean,
        hideMalware: Boolean,
    ) {
        activeSheetDialog?.dismiss()
        sheetContentLoaded = false
        sheetContentChanged = false
        sheetContentCatalog = emptyList()
        sheetContentHidden = mutableSetOf()

        val dialog = BottomSheetDialog(context)
        val sheet = View.inflate(context, R.layout.bottom_sheet_store_filters, null)

        val switchOpenSource: MaterialSwitch = sheet.findViewById(R.id.switch_open_source)
        val switchExclusive: MaterialSwitch = sheet.findViewById(R.id.switch_exclusive)
        val switchHideSuspicious: MaterialSwitch = sheet.findViewById(R.id.switch_hide_suspicious)
        val switchHideMalware: MaterialSwitch = sheet.findViewById(R.id.switch_hide_malware)
        val resetButton: MaterialButton = sheet.findViewById(R.id.button_reset_filters)
        val applyButton: MaterialButton = sheet.findViewById(R.id.button_apply_filters)

        sheetProgress = sheet.findViewById(R.id.content_filter_progress)
        sheetMessage = sheet.findViewById(R.id.content_filter_message)
        sheetSwitchesContainer = sheet.findViewById(R.id.content_filter_switches)
        val blockedTagsSummary: TextView = sheet.findViewById(R.id.blocked_tags_summary)
        val manageBlockedTagsButton: MaterialButton = sheet.findViewById(R.id.button_manage_blocked_tags)
        val initialBlockedTags = preferences.getBlockedTags()

        fun updateBlockedSummary() {
            val count = preferences.getBlockedTags().size
            blockedTagsSummary.text = if (count == 0) {
                context.getString(R.string.blocked_tags_none)
            } else {
                context.getString(R.string.blocked_tags_count, count)
            }
        }
        updateBlockedSummary()
        manageBlockedTagsButton.setOnClickListener {
            BlockedTagsDialog.showManageDialog(context, preferences) {
                updateBlockedSummary()
            }
        }

        switchOpenSource.isChecked = openSource
        switchExclusive.isChecked = exclusive
        switchHideSuspicious.isChecked = hideSuspicious
        switchHideMalware.isChecked = hideMalware

        resetButton.setOnClickListener {
            switchOpenSource.isChecked = false
            switchExclusive.isChecked = false
            switchHideSuspicious.isChecked = false
            switchHideMalware.isChecked = false
            if (sheetContentLoaded) {
                if (sheetContentHidden.isNotEmpty()) {
                    sheetContentChanged = true
                }
                sheetContentHidden.clear()
                renderSheetContentSwitches()
            }
        }

        applyButton.setOnClickListener {
            val contentCodes = if (sheetContentLoaded && sheetContentChanged) {
                sheetContentHidden.toSet()
            } else {
                null
            }
            val blockedChanged = preferences.getBlockedTags() != initialBlockedTags
            dialog.dismiss()
            filterAppliedRelay.accept(
                StoreFilterSelection(
                    openSource = switchOpenSource.isChecked,
                    exclusive = switchExclusive.isChecked,
                    hideSuspicious = switchHideSuspicious.isChecked,
                    hideMalware = switchHideMalware.isChecked,
                    hiddenContentCodes = contentCodes,
                    blockedTagsChanged = blockedChanged,
                )
            )
        }

        dialog.setOnDismissListener {
            activeSheetDialog = null
            sheetProgress = null
            sheetMessage = null
            sheetSwitchesContainer = null
        }

        activeSheetDialog = dialog
        dialog.setContentView(sheet)
        dialog.show()
    }

    override fun showSheetContentFilter(data: ContentFilterData) {
        val progress = sheetProgress ?: return
        val message = sheetMessage ?: return
        val container = sheetSwitchesContainer ?: return

        progress.isVisible = false
        sheetContentCatalog = data.catalog
        sheetContentHidden = data.hidden.toMutableSet()
        sheetContentLoaded = true

        if (data.catalog.isEmpty()) {
            message.isVisible = true
            message.setText(R.string.pref_summary_content_nothing_hidden)
            container.isVisible = false
            return
        }

        if (data.isLocal) {
            message.isVisible = true
            message.setText(R.string.content_filter_local_hint)
        } else {
            message.isVisible = false
        }
        container.isVisible = true
        renderSheetContentSwitches()
    }

    override fun showSheetContentFilterUnavailable() {
        sheetProgress?.isVisible = false
        sheetSwitchesContainer?.isVisible = false
        sheetMessage?.apply {
            isVisible = true
            setText(R.string.pref_summary_content_sign_in)
        }
    }

    override fun showContentFilterSaveError() {
        Snackbar.make(view, R.string.pref_content_filter_failed, Snackbar.LENGTH_SHORT).show()
    }

    private fun renderSheetContentSwitches() {
        val container = sheetSwitchesContainer ?: return
        container.removeAllViews()
        val density = context.resources.displayMetrics.density
        val minHeight = (48 * density).toInt()
        val allCodes = sheetContentCatalog.map { it.code }.toSet()

        val familySwitch = MaterialSwitch(container.context).apply {
            text = context.getString(R.string.pref_title_family_friendly)
            this.minimumHeight = minHeight
            isChecked = allCodes.isNotEmpty() && allCodes.all { it in sheetContentHidden }
        }
        applyDynamicSwitchColors(container, familySwitch)
        container.addView(familySwitch)

        val flagSwitches = mutableListOf<Pair<String, MaterialSwitch>>()
        for (flag in sheetContentCatalog) {
            val flagSwitch = MaterialSwitch(container.context).apply {
                text = flag.name
                this.minimumHeight = minHeight
                isChecked = flag.code !in sheetContentHidden
            }
            applyDynamicSwitchColors(container, flagSwitch)
            flagSwitch.setOnCheckedChangeListener { _, isShown ->
                val changed = if (isShown) {
                    sheetContentHidden.remove(flag.code)
                } else {
                    sheetContentHidden.add(flag.code)
                }
                if (changed) sheetContentChanged = true
                familySwitch.setOnCheckedChangeListener(null)
                familySwitch.isChecked = allCodes.isNotEmpty() && allCodes.all { it in sheetContentHidden }
                bindFamilySwitchListener(familySwitch, allCodes, flagSwitches)
            }
            flagSwitches.add(flag.code to flagSwitch)
            container.addView(flagSwitch)
        }

        bindFamilySwitchListener(familySwitch, allCodes, flagSwitches)
    }

    private fun bindFamilySwitchListener(
        familySwitch: MaterialSwitch,
        allCodes: Set<String>,
        flagSwitches: List<Pair<String, MaterialSwitch>>,
    ) {
        familySwitch.setOnCheckedChangeListener { _, enabled ->
            sheetContentChanged = true
            if (enabled) {
                sheetContentHidden.addAll(allCodes)
            } else {
                sheetContentHidden.removeAll(allCodes)
            }
            for ((code, sw) in flagSwitches) {
                sw.setOnCheckedChangeListener(null)
                sw.isChecked = code !in sheetContentHidden
                sw.setOnCheckedChangeListener { _, isShown ->
                    val changed = if (isShown) {
                        sheetContentHidden.remove(code)
                    } else {
                        sheetContentHidden.add(code)
                    }
                    if (changed) sheetContentChanged = true
                    familySwitch.setOnCheckedChangeListener(null)
                    familySwitch.isChecked = allCodes.isNotEmpty() && allCodes.all { it in sheetContentHidden }
                    bindFamilySwitchListener(familySwitch, allCodes, flagSwitches)
                }
            }
        }
    }

    override fun showProgress() {
        refresher.isEnabled = false
        flipper.displayedChild = CHILD_CONTENT
        overlayProgress.showWithAlphaAnimation(animateFully = true)
    }

    override fun showContent() {
        refresher.isEnabled = true
        flipper.displayedChild = CHILD_CONTENT
        overlayProgress.hideWithAlphaAnimation(animateFully = false)
    }

    override fun showPlaceholder() {
        refresher.isRefreshing = false
        refresher.isEnabled = true
        overlayProgress.hideWithAlphaAnimation(animateFully = false)
        flipper.displayedChild = CHILD_PLACEHOLDER
    }

    override fun showError() {
        refresher.isRefreshing = false
        overlayProgress.hideWithAlphaAnimation(animateFully = false)
        refresher.isEnabled = true
        flipper.displayedChild = CHILD_ERROR
        error.setText(R.string.load_files_error)
    }

    override fun showCategories(items: List<CategoryDropdownItem>) {
        categories = items
    }

    override fun setSelectedCategory(item: CategoryDropdownItem) {
        categoryChip.text = item.title
        when {
            item.iconSvg != null -> categoryChip.chipIcon = svgToDrawable(item.iconSvg, context.resources)
            item.iconRes != 0 -> categoryChip.setChipIconResource(item.iconRes)
            else -> categoryChip.setChipIconResource(R.drawable.ic_category)
        }
    }

    override fun setFilters(openSource: Boolean, exclusive: Boolean) {
        // Reflected in the Filter chip badge count.
    }

    private fun showCategoryPicker() {
        if (categories.isEmpty()) return
        val dialog = BottomSheetDialog(context)
        val sheet = View.inflate(context, R.layout.bottom_sheet_actions, null)
        val recycler: RecyclerView = sheet.findViewById(R.id.actions_recycler)
        val actions = categories.map { ActionItem(it.id, it.title, it.iconRes, it.iconSvg) }
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.adapter = ActionsAdapter(actions) { categoryId ->
            dialog.dismiss()
            categorySelectedRelay.accept(categoryId)
        }
        dialog.setContentView(sheet)
        dialog.show()
    }

    override fun scrollToTop() {
        recycler.scrollToPosition(0)
    }

    override fun setItems(items: List<AppItem>) {
        gridAdapter.submitItems(items)
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun contentUpdated() {
        when {
            isGridMode == true && isSectionMode -> sectionsAdapter.notifyDataSetChanged()
            isGridMode == true -> gridAdapter.notifyDataSetChanged()
            else -> adapter.notifyDataSetChanged()
        }
    }

    override fun contentUpdated(position: Int) {
        when {
            isGridMode == true && isSectionMode -> sectionsAdapter.notifyItemChanged(position)
            isGridMode == true -> gridAdapter.notifyItemChanged(position)
            else -> adapter.notifyItemChanged(position)
        }
    }

    override fun stopPullRefreshing() {
        refresher.isRefreshing = false
    }

    override fun isPullRefreshing(): Boolean = refresher.isRefreshing

    override fun retryClicks(): Observable<Unit> = retryRelay

    override fun refreshClicks(): Observable<Unit> = refreshRelay

    override fun categorySelectedClicks(): Observable<Int> = categorySelectedRelay

    override fun openSourceClicks(): Observable<Boolean> = openSourceRelay

    override fun exclusiveClicks(): Observable<Boolean> = exclusiveRelay

}

private const val DURATION_MEDIUM = 300L
private const val CHILD_CONTENT = 0
private const val CHILD_PLACEHOLDER = 1
private const val CHILD_ERROR = 2
