package com.tomclaw.appsend.screen.search

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.ViewFlipper
import androidx.annotation.LayoutRes
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.jakewharton.rxrelay3.PublishRelay
import com.tomclaw.appsend.R
import com.tomclaw.appsend.core.content.ContentFlag
import com.tomclaw.appsend.screen.store.BlockedTagsDialog
import com.tomclaw.appsend.screen.store.CategoryDropdownItem
import com.tomclaw.appsend.screen.store.adapter.ItemListener
import com.tomclaw.appsend.screen.store.adapter.app.AppItem
import com.tomclaw.appsend.screen.store.applyDynamicSwitchColors
import com.tomclaw.appsend.screen.store.ContentFilterData
import com.tomclaw.appsend.screen.store.StoreFilterSelection
import com.tomclaw.appsend.screen.store.StorePreferencesProvider
import com.tomclaw.appsend.util.ActionItem
import com.tomclaw.appsend.util.ActionsAdapter
import com.tomclaw.appsend.util.adapter.SimpleRecyclerAdapter
import com.tomclaw.appsend.util.applyBottomInsetsWithIme
import com.tomclaw.appsend.util.bind
import com.tomclaw.appsend.util.changes
import com.tomclaw.appsend.util.clicks
import com.tomclaw.appsend.util.hideWithAlphaAnimation
import com.tomclaw.appsend.util.showWithAlphaAnimation
import com.tomclaw.appsend.util.svgToDrawable
import io.reactivex.rxjava3.core.Observable

enum class SearchSortOrder(val labelRes: Int) {
    RELEVANCE(R.string.search_sort_relevance),
    LAST_UPDATE(R.string.search_sort_last_update),
    DOWNLOADS(R.string.search_sort_downloads),
    RATING(R.string.search_sort_rating),
    SIZE(R.string.search_sort_size),
}

interface SearchView {

    fun showProgress()

    fun showContent()

    fun contentUpdated()

    /** A fresh result set starts at the top, not where the last one was left. */
    fun scrollToTop()

    /** Nothing searched for yet — the state that offers popular tags. */
    fun showPlaceholder()

    /** Searched, and nothing matched. */
    fun showEmptyResult()

    fun showError()

    fun stopPullRefreshing()

    fun isPullRefreshing(): Boolean

    fun setQueryText(query: String)

    fun requestQueryFocus()

    /** Puts the keyboard away, and answers whether it was up at all. */
    fun hideKeyboard(): Boolean

    fun showCategories(items: List<CategoryDropdownItem>)

    fun setSelectedCategory(item: CategoryDropdownItem)

    fun setActiveFilterCount(count: Int)

    fun setSortOrder(order: SearchSortOrder)

    fun openFilterSheet(
        openSource: Boolean,
        exclusive: Boolean,
        hideSuspicious: Boolean,
        hideMalware: Boolean,
    )

    fun showSheetContentFilter(data: ContentFilterData)

    fun showSheetContentFilterUnavailable()

    fun showContentFilterSaveError()

    fun showTagBlockedMessage(tag: String, blocked: Boolean)

    fun showTags(selected: List<String>, suggestions: List<String>, custom: String?)

    fun showContentFilter(flags: List<ContentFlag>)

    fun contentFilterClicks(): Observable<Unit>

    fun filterClicks(): Observable<Unit>

    fun filterApplied(): Observable<StoreFilterSelection>

    fun categorySelectedClicks(): Observable<Int>

    fun sortOrderClicks(): Observable<SearchSortOrder>

    fun showPopularTags(tags: List<String>, hasMore: Boolean)

    fun showHistory(items: List<SearchHistoryItem>, hasMore: Boolean)

    fun navigationClicks(): Observable<Unit>

    fun retryClicks(): Observable<Unit>

    fun refreshClicks(): Observable<Unit>

    fun queryTextChanges(): Observable<String>

    /** The search key on the keyboard: this query, and no more typing. */
    fun searchActions(): Observable<Unit>

    fun tagRemoveClicks(): Observable<String>

    fun tagSuggestionClicks(): Observable<String>

    fun tagLongClicks(): Observable<String>

    fun customTagClicks(): Observable<String>

    fun popularTagClicks(): Observable<String>

    fun moreTagsClicks(): Observable<Unit>

    fun historyClicks(): Observable<SearchHistoryItem>

    fun historyRemoveClicks(): Observable<SearchHistoryItem>

    fun historyClearClicks(): Observable<Unit>

    fun moreHistoryClicks(): Observable<Unit>

}

class SearchViewImpl(
    private val context: Context,
    private val rootView: View,
    private val preferences: StorePreferencesProvider,
    private val adapter: SimpleRecyclerAdapter,
    itemListener: ItemListener,
) : SearchView {

    private val toolbar: Toolbar = rootView.findViewById(R.id.toolbar)
    private val refresher: SwipeRefreshLayout = rootView.findViewById(R.id.swipe_refresh)
    private val flipper: ViewFlipper = rootView.findViewById(R.id.view_flipper)
    private val overlayProgress: View = rootView.findViewById(R.id.overlay_progress)
    private val recycler: RecyclerView = rootView.findViewById(R.id.recycler)
    private val error: TextView = rootView.findViewById(R.id.error_text)
    private val retryButton: View = rootView.findViewById(R.id.button_retry)
    private val queryEdit: EditText = rootView.findViewById(R.id.query_edit)
    private val categoryChip: Chip = rootView.findViewById(R.id.chip_search_category)
    private val filterChip: Chip = rootView.findViewById(R.id.chip_search_filter)
    private val sortChip: Chip = rootView.findViewById(R.id.chip_search_sort)
    private val tagsScroll: View = rootView.findViewById(R.id.tags_scroll)
    private val contentFilterChip: Chip = rootView.findViewById(R.id.chip_content_filter)
    private val tagsGroup: ChipGroup = rootView.findViewById(R.id.tags)
    private val popularTagsTitle: View = rootView.findViewById(R.id.popular_tags_title)
    private val popularTags: ChipGroup = rootView.findViewById(R.id.popular_tags)
    private val historyBlock: View = rootView.findViewById(R.id.history_block)
    private val historyItems: ViewGroup = rootView.findViewById(R.id.history_items)
    private val historyClear: View = rootView.findViewById(R.id.history_clear)
    private val historyMore: View = rootView.findViewById(R.id.history_more)

    private var categories: List<CategoryDropdownItem> = emptyList()
    private var currentSortOrder: SearchSortOrder = SearchSortOrder.LAST_UPDATE
    private var activeSheetDialog: BottomSheetDialog? = null
    private var sheetProgress: ProgressBar? = null
    private var sheetMessage: TextView? = null
    private var sheetSwitchesContainer: LinearLayout? = null
    private var sheetContentCatalog: List<ContentFlag> = emptyList()
    private var sheetContentHidden: MutableSet<String> = mutableSetOf()
    private var sheetContentLoaded: Boolean = false
    private var sheetContentChanged: Boolean = false

    private val navigationRelay = PublishRelay.create<Unit>()
    private val retryRelay = PublishRelay.create<Unit>()
    private val refreshRelay = PublishRelay.create<Unit>()
    private val queryTextRelay = PublishRelay.create<String>()
    private val searchActionRelay = PublishRelay.create<Unit>()
    private val tagRemoveRelay = PublishRelay.create<String>()
    private val tagSuggestionRelay = PublishRelay.create<String>()
    private val tagLongClickRelay = PublishRelay.create<String>()
    private val customTagRelay = PublishRelay.create<String>()
    private val popularTagRelay = PublishRelay.create<String>()
    private val contentFilterRelay = PublishRelay.create<Unit>()
    private val filterRelay = PublishRelay.create<Unit>()
    private val filterAppliedRelay = PublishRelay.create<StoreFilterSelection>()
    private val categorySelectedRelay = PublishRelay.create<Int>()
    private val sortOrderRelay = PublishRelay.create<SearchSortOrder>()
    private val moreTagsRelay = PublishRelay.create<Unit>()
    private val historyRelay = PublishRelay.create<SearchHistoryItem>()
    private val historyRemoveRelay = PublishRelay.create<SearchHistoryItem>()
    private val historyClearRelay = PublishRelay.create<Unit>()
    private val moreHistoryRelay = PublishRelay.create<Unit>()

    init {
        adapter.setHasStableIds(true)
        recycler.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
        recycler.adapter = adapter
        recycler.itemAnimator = DefaultItemAnimator()
        recycler.itemAnimator?.changeDuration = DURATION_MEDIUM

        toolbar.setNavigationOnClickListener { navigationRelay.accept(Unit) }

        categoryChip.setOnClickListener { showCategoryPicker() }
        filterChip.setOnClickListener { filterRelay.accept(Unit) }
        sortChip.setOnClickListener { showSortPicker() }
        contentFilterChip.setOnClickListener { contentFilterRelay.accept(Unit) }

        refresher.setOnRefreshListener { refreshRelay.accept(Unit) }

        queryEdit.changes { text ->
            queryTextRelay.accept(text)
        }
        queryEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                searchActionRelay.accept(Unit)
                true
            } else {
                false
            }
        }

        historyClear.clicks(historyClearRelay)
        historyMore.clicks(moreHistoryRelay)

        recycler.applyBottomInsetsWithIme()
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
        refresher.isEnabled = false
        flipper.displayedChild = CHILD_PLACEHOLDER
        overlayProgress.hideWithAlphaAnimation(animateFully = false)
    }

    override fun showEmptyResult() {
        refresher.isRefreshing = false
        refresher.isEnabled = true
        flipper.displayedChild = CHILD_EMPTY
        overlayProgress.hideWithAlphaAnimation(animateFully = false)
    }

    override fun showError() {
        refresher.isEnabled = true
        flipper.displayedChild = CHILD_ERROR

        error.setText(R.string.load_files_error)
        retryButton.clicks(retryRelay)
    }

    override fun contentUpdated() {
        adapter.notifyDataSetChanged()
    }

    override fun scrollToTop() {
        recycler.scrollToPosition(0)
    }

    override fun stopPullRefreshing() {
        refresher.isRefreshing = false
    }

    override fun isPullRefreshing(): Boolean = refresher.isRefreshing

    override fun setQueryText(query: String) {
        queryEdit.setText(query)
        queryEdit.setSelection(query.length)
    }

    override fun requestQueryFocus() {
        queryEdit.requestFocus()
    }

    override fun hideKeyboard(): Boolean {
        val shown = ViewCompat.getRootWindowInsets(queryEdit)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(queryEdit.windowToken, 0)
        return shown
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

    override fun setActiveFilterCount(count: Int) {
        filterChip.text = if (count > 0) {
            context.getString(R.string.store_filter_count, count)
        } else {
            context.getString(R.string.store_filter)
        }
    }

    override fun setSortOrder(order: SearchSortOrder) {
        currentSortOrder = order
        sortChip.setText(order.labelRes)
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

    private fun showSortPicker() {
        val dialog = BottomSheetDialog(context)
        val sheet = View.inflate(context, R.layout.bottom_sheet_actions, null)
        val recycler: RecyclerView = sheet.findViewById(R.id.actions_recycler)
        val orders = SearchSortOrder.values()
        val actions = orders.mapIndexed { idx, order ->
            ActionItem(
                id = idx,
                title = context.getString(order.labelRes),
                iconRes = R.drawable.ic_sort_order,
                iconSvg = null,
            )
        }
        recycler.layoutManager = LinearLayoutManager(context)
        recycler.adapter = ActionsAdapter(actions) { id ->
            dialog.dismiss()
            orders.getOrNull(id)?.let { sortOrderRelay.accept(it) }
        }
        dialog.setContentView(sheet)
        dialog.show()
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
        val blockedTagsSummary: TextView = sheet.findViewById(R.id.blocked_tags_summary)
        val manageBlockedTagsButton: MaterialButton = sheet.findViewById(R.id.button_manage_blocked_tags)
        val initialBlockedTags = preferences.getBlockedTags()

        sheetProgress = sheet.findViewById(R.id.content_filter_progress)
        sheetMessage = sheet.findViewById(R.id.content_filter_message)
        sheetSwitchesContainer = sheet.findViewById(R.id.content_filter_switches)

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
            setText(R.string.pref_content_filter_failed)
        }
    }

    override fun showContentFilterSaveError() {
        Snackbar.make(rootView, R.string.pref_content_filter_failed, Snackbar.LENGTH_SHORT).show()
    }

    override fun showTagBlockedMessage(tag: String, blocked: Boolean) {
        val resId = if (blocked) R.string.tag_blocked_snackbar else R.string.tag_unblocked_snackbar
        Snackbar.make(rootView, context.getString(resId, tag), Snackbar.LENGTH_SHORT).show()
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
            sheetContentHidden.clear()
            if (enabled) {
                sheetContentHidden.addAll(allCodes)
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

    override fun showContentFilter(flags: List<ContentFlag>) {
        contentFilterChip.isVisible = flags.isNotEmpty()
        if (flags.isEmpty()) return
        val names = flags.joinToString { it.name }
        contentFilterChip.text = context.getString(R.string.content_filter_active, names)
    }

    override fun contentFilterClicks(): Observable<Unit> = contentFilterRelay

    override fun filterClicks(): Observable<Unit> = filterRelay

    override fun filterApplied(): Observable<StoreFilterSelection> = filterAppliedRelay

    override fun categorySelectedClicks(): Observable<Int> = categorySelectedRelay

    override fun sortOrderClicks(): Observable<SearchSortOrder> = sortOrderRelay

    override fun showTags(selected: List<String>, suggestions: List<String>, custom: String?) {
        tagsGroup.removeAllViews()
        for (tag in selected) {
            val chip = inflateChip(R.layout.search_selected_tag_chip, tagsGroup, tag)
            chip.setOnCloseIconClickListener { tagRemoveRelay.accept(tag) }
            chip.setOnLongClickListener {
                tagLongClickRelay.accept(tag)
                true
            }
            tagsGroup.addView(chip)
        }
        for (tag in suggestions) {
            val chip = inflateChip(R.layout.search_tag_chip, tagsGroup, tag)
            chip.setOnClickListener { tagSuggestionRelay.accept(tag) }
            chip.setOnLongClickListener {
                tagLongClickRelay.accept(tag)
                true
            }
            tagsGroup.addView(chip)
        }
        if (custom != null) {
            val label = context.getString(R.string.search_add_tag, custom)
            val chip = inflateChip(R.layout.search_custom_tag_chip, tagsGroup, label)
            chip.setOnClickListener { customTagRelay.accept(custom) }
            tagsGroup.addView(chip)
        }
        tagsScroll.isVisible = tagsGroup.childCount > 0
    }

    override fun showPopularTags(tags: List<String>, hasMore: Boolean) {
        popularTagsTitle.isVisible = tags.isNotEmpty()
        popularTags.removeAllViews()
        for (tag in tags) {
            val chip = inflateChip(R.layout.search_tag_chip, popularTags, tag)
            chip.setOnClickListener { popularTagRelay.accept(tag) }
            chip.setOnLongClickListener {
                tagLongClickRelay.accept(tag)
                true
            }
            popularTags.addView(chip)
        }
        if (hasMore) {
            val label = context.getString(R.string.search_more_tags)
            val chip = inflateChip(R.layout.search_more_tags_chip, popularTags, label)
            chip.setOnClickListener { moreTagsRelay.accept(Unit) }
            popularTags.addView(chip)
        }
    }

    override fun showHistory(items: List<SearchHistoryItem>, hasMore: Boolean) {
        historyBlock.isVisible = items.isNotEmpty()
        historyMore.isVisible = hasMore
        historyItems.removeAllViews()
        for (item in items) {
            historyItems.addView(inflateHistoryItem(item))
        }
    }

    private fun inflateHistoryItem(item: SearchHistoryItem): View {
        val view = LayoutInflater.from(context)
            .inflate(R.layout.search_history_item, historyItems, false)
        view.findViewById<TextView>(R.id.history_query).text = item.title
        view.findViewById<TextView>(R.id.history_tags).bind(item.subtitle)
        view.setOnClickListener { historyRelay.accept(item) }
        view.findViewById<View>(R.id.history_remove).setOnClickListener {
            historyRemoveRelay.accept(item)
        }
        return view
    }

    private fun inflateChip(@LayoutRes layout: Int, group: ChipGroup, text: String): Chip {
        val chip = LayoutInflater.from(context).inflate(layout, group, false) as Chip
        chip.text = text
        chip.setEnsureMinTouchTargetSize(false)
        return chip
    }

    override fun navigationClicks(): Observable<Unit> = navigationRelay

    override fun retryClicks(): Observable<Unit> = retryRelay

    override fun refreshClicks(): Observable<Unit> = refreshRelay

    override fun queryTextChanges(): Observable<String> = queryTextRelay

    override fun searchActions(): Observable<Unit> = searchActionRelay

    override fun tagRemoveClicks(): Observable<String> = tagRemoveRelay

    override fun tagSuggestionClicks(): Observable<String> = tagSuggestionRelay

    override fun tagLongClicks(): Observable<String> = tagLongClickRelay

    override fun customTagClicks(): Observable<String> = customTagRelay

    override fun popularTagClicks(): Observable<String> = popularTagRelay

    override fun moreTagsClicks(): Observable<Unit> = moreTagsRelay

    override fun historyClicks(): Observable<SearchHistoryItem> = historyRelay

    override fun historyRemoveClicks(): Observable<SearchHistoryItem> = historyRemoveRelay

    override fun historyClearClicks(): Observable<Unit> = historyClearRelay

    override fun moreHistoryClicks(): Observable<Unit> = moreHistoryRelay

}

data class SearchHistoryItem(
    val query: String,
    val tags: List<String>,
    val title: String,
    val subtitle: String?,
)

private const val DURATION_MEDIUM = 300L
private const val CHILD_CONTENT = 0
private const val CHILD_PLACEHOLDER = 1
private const val CHILD_EMPTY = 2
private const val CHILD_ERROR = 3
