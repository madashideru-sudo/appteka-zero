package com.tomclaw.appsend.screen.store

import android.os.Bundle
import com.tomclaw.appsend.categories.CategoriesInteractor
import com.tomclaw.appsend.categories.Category
import com.tomclaw.appsend.categories.CategoryConverter
import com.tomclaw.appsend.categories.CategoryItem
import com.tomclaw.appsend.core.content.ContentFlag
import com.tomclaw.appsend.dto.AppEntity
import com.tomclaw.appsend.dto.AppsPage
import com.tomclaw.appsend.screen.store.adapter.ItemListener
import com.tomclaw.appsend.screen.store.adapter.app.AppItem
import com.tomclaw.appsend.screen.store.adapter.app.StoreCategorySection
import com.tomclaw.appsend.util.SchedulersFactory
import com.tomclaw.appsend.util.adapter.AdapterPresenter
import com.tomclaw.appsend.util.adapter.Item
import com.tomclaw.appsend.util.getParcelableArrayListCompat
import com.tomclaw.appsend.util.getParcelableCompat
import com.tomclaw.appsend.util.retryWhenNonAuthErrors
import dagger.Lazy
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign

interface StorePresenter : ItemListener {

    fun attachView(view: StoreView)

    fun detachView()

    fun attachRouter(router: StoreRouter)

    fun detachRouter()

    fun saveState(): Bundle

    fun invalidateApps()

    fun onUpdate()

    fun scrollToTop()

    fun onResume() {}

    fun hasActiveCategory(): Boolean = false

    fun onBackPressed(): Boolean = false

    interface StoreRouter {

        fun openAppScreen(appId: String, title: String)

        fun openReleaseScreen(ref: String, title: String)

        fun openContentFilterScreen()

        fun onBackStateChanged() {}

    }

}

class StorePresenterImpl(
    private val storeInteractor: StoreInteractor,
    private val categoriesInteractor: CategoriesInteractor,
    private val categoryConverter: CategoryConverter,
    private val dropdownItemConverter: CategoryDropdownItemConverter,
    private val adapterPresenter: Lazy<AdapterPresenter>,
    private val appConverter: AppConverter,
    private val schedulers: SchedulersFactory,
    state: Bundle?,
    private val preferences: StorePreferencesProvider? = null,
) : StorePresenter {

    private var view: StoreView? = null
    private var router: StorePresenter.StoreRouter? = null
    private val subscriptions = CompositeDisposable()
    private val requests = CompositeDisposable()
    private val sectionRequests = CompositeDisposable()
    private val sectionMoreRequests = CompositeDisposable()
    private var showAllRecentGrid: Boolean = state?.getBoolean(KEY_SHOW_ALL_RECENT) == true
    private var categorySections: List<StoreCategorySection>? = null
    private val sectionBuffers = linkedMapOf<Int, SectionBuffer>()
    private var categoriesQueue: List<Pair<Int, CategoryDropdownItem>> = emptyList()
    private var nextCategoryBatchIndex: Int = 0
    private var isLoadingCategoryBatch: Boolean = false
    private var lastGridPref: Boolean = preferences?.isGridLayout() == true

    private var items: List<AppItem>? =
        state?.getParcelableArrayListCompat(KEY_APPS, AppItem::class.java)
    private var isError: Boolean = state?.getBoolean(KEY_ERROR) == true
    private var category: CategoryItem? =
        state?.getParcelableCompat(KEY_CATEGORY_ID, CategoryItem::class.java)
    private var openSource: Boolean = state?.getBoolean(KEY_OPEN_SOURCE) == true
    private var exclusive: Boolean = state?.getBoolean(KEY_EXCLUSIVE) == true
    private var hideSuspicious: Boolean =
        state?.getBoolean(KEY_HIDE_SUSPICIOUS) ?: preferences?.isHideSuspicious() ?: false
    private var hideMalware: Boolean =
        state?.getBoolean(KEY_HIDE_MALWARE) ?: preferences?.isHideMalware() ?: false
    private var lastRawAppId: String? = state?.getString(KEY_LAST_RAW_APP_ID)

    private var contentFilter: List<ContentFlag> =
        state?.getParcelableArrayListCompat(KEY_CONTENT_FILTER, ContentFlag::class.java)
            .orEmpty()
    private var dropdownItems: List<CategoryDropdownItem> =
        state?.getParcelableArrayListCompat(KEY_DROPDOWN_ITEMS, CategoryDropdownItem::class.java)
            ?: emptyList()

    override fun attachView(view: StoreView) {
        this.view = view
        view.showContentFilter(contentFilter)
        updateFilterChipCount()

        subscriptions += view.contentFilterClicks().subscribe {
            openFilterSheet()
        }
        subscriptions += view.filterClicks().subscribe {
            openFilterSheet()
        }
        subscriptions += view.filterApplied().subscribe { selection ->
            onFiltersApplied(selection)
        }
        subscriptions += view.retryClicks().subscribe {
            invalidateApps()
        }
        subscriptions += view.refreshClicks().subscribe {
            invalidateApps()
        }
        subscriptions += view.categorySelectedClicks().subscribe { categoryId ->
            onCategorySelected(categoryId)
        }
        subscriptions += view.openSourceClicks().subscribe { checked ->
            onOpenSourceChanged(checked)
        }
        subscriptions += view.exclusiveClicks().subscribe { checked ->
            onExclusiveChanged(checked)
        }
        subscriptions += view.sectionHeaderClicks().subscribe { categoryId ->
            onSectionHeaderClicked(categoryId)
        }
        subscriptions += view.sectionAppClicks().subscribe { app ->
            openApp(app)
        }
        subscriptions += view.sectionLoadMore().subscribe { categoryId ->
            onSectionLoadMore(categoryId)
        }
        subscriptions += view.sectionListEndReached().subscribe {
            loadNextCategoryBatch()
        }

        view.setFilters(openSource = openSource, exclusive = exclusive)
        if (dropdownItems.isNotEmpty()) {
            view.showCategories(dropdownItems)
            selectedCategoryItem()?.let { view.setSelectedCategory(it) }
        }
        view.setSectionMode(shouldShowCategorySections())
        when {
            isError -> onError()
            items != null -> bindItems()
            else -> loadApps()
        }
    }

    private fun openFilterSheet() {
        view?.openFilterSheet(
            openSource = openSource,
            exclusive = exclusive,
            hideSuspicious = hideSuspicious,
            hideMalware = hideMalware,
        )
        subscriptions += storeInteractor.loadContentFilter()
            .observeOn(schedulers.mainThread())
            .subscribe(
                { data -> view?.showSheetContentFilter(data) },
                { view?.showSheetContentFilterUnavailable() },
            )
    }

    private fun onFiltersApplied(selection: StoreFilterSelection) {
        val localChanged = selection.openSource != openSource ||
            selection.exclusive != exclusive ||
            selection.hideSuspicious != hideSuspicious ||
            selection.hideMalware != hideMalware ||
            selection.blockedTagsChanged

        openSource = selection.openSource
        exclusive = selection.exclusive
        hideSuspicious = selection.hideSuspicious
        hideMalware = selection.hideMalware
        preferences?.setHideSuspicious(hideSuspicious)
        preferences?.setHideMalware(hideMalware)
        updateFilterChipCount()
        view?.setFilters(openSource = openSource, exclusive = exclusive)

        val contentCodes = selection.hiddenContentCodes
        if (contentCodes != null) {
            subscriptions += storeInteractor.saveContentFilter(contentCodes)
                .observeOn(schedulers.mainThread())
                .subscribe(
                    {
                        view?.scrollToTop()
                        invalidateApps()
                    },
                    {
                        view?.showContentFilterSaveError()
                        if (localChanged) {
                            view?.scrollToTop()
                            invalidateApps()
                        }
                    },
                )
        } else if (localChanged) {
            view?.scrollToTop()
            invalidateApps()
        }
    }

    private fun updateFilterChipCount() {
        var count = 0
        if (openSource) count++
        if (exclusive) count++
        if (hideSuspicious) count++
        if (hideMalware) count++
        count += preferences?.getBlockedTags()?.size ?: 0
        val contentCount = if (contentFilter.isNotEmpty()) {
            contentFilter.size
        } else {
            preferences?.getLocalContentFilter()?.size ?: 0
        }
        count += contentCount
        view?.setActiveFilterCount(count)
    }

    override fun detachView() {
        subscriptions.clear()
        requests.clear()
        sectionRequests.clear()
        sectionMoreRequests.clear()
        isLoadingCategoryBatch = false
        sectionBuffers.values.forEach { it.isLoadingMore = false }
        this.view = null
    }

    override fun attachRouter(router: StorePresenter.StoreRouter) {
        this.router = router
    }

    override fun detachRouter() {
        this.router = null
    }

    override fun saveState() = Bundle().apply {
        putParcelableArrayList(KEY_APPS, items?.let { ArrayList(items.orEmpty()) })
        putBoolean(KEY_ERROR, isError)
        putParcelable(KEY_CATEGORY_ID, category)
        putParcelableArrayList(KEY_DROPDOWN_ITEMS, ArrayList(dropdownItems))
        putBoolean(KEY_OPEN_SOURCE, openSource)
        putBoolean(KEY_EXCLUSIVE, exclusive)
        putBoolean(KEY_HIDE_SUSPICIOUS, hideSuspicious)
        putBoolean(KEY_HIDE_MALWARE, hideMalware)
        putString(KEY_LAST_RAW_APP_ID, lastRawAppId)
        putBoolean(KEY_SHOW_ALL_RECENT, showAllRecentGrid)
        putParcelableArrayList(KEY_CONTENT_FILTER, ArrayList(contentFilter))
    }

    override fun invalidateApps() {
        items = null
        lastRawAppId = null
        categorySections = null
        sectionBuffers.clear()
        categoriesQueue = emptyList()
        nextCategoryBatchIndex = 0
        isLoadingCategoryBatch = false
        sectionRequests.clear()
        sectionMoreRequests.clear()
        isError = false
        view?.setSectionMode(shouldShowCategorySections())
        loadApps()
    }

    override fun onResume() {
        val currentGrid = preferences?.isGridLayout() == true
        if (currentGrid != lastGridPref) {
            lastGridPref = currentGrid
            if (!currentGrid) {
                showAllRecentGrid = false
            }
            view?.setSectionMode(shouldShowCategorySections())
            if (items != null) {
                bindItems()
            } else {
                loadApps()
            }
        }
    }

    private fun shouldShowCategorySections(): Boolean {
        return preferences?.isGridLayout() == true && (category == null || category?.id == 0) && !showAllRecentGrid
    }

    private fun onSectionHeaderClicked(categoryId: Int) {
        if (categoryId == 0) {
            showAllRecentGrid = true
            view?.setSectionMode(false)
            view?.scrollToTop()
            bindItems()
            router?.onBackStateChanged()
        } else {
            onCategorySelected(categoryId)
        }
    }

    private fun openApp(app: AppItem) {
        val ref = app.ref
        if (ref != null) {
            router?.openReleaseScreen(ref, app.title)
        } else {
            router?.openAppScreen(app.appId, app.title)
        }
    }

    private fun loadApps() {
        requests.clear()
        val categories = if (dropdownItems.isEmpty()) {
            categoriesInteractor.getCategories()
                .observeOn(schedulers.mainThread())
                .doOnSuccess { onCategoriesLoaded(it) }
                .ignoreElement()
        } else {
            Completable.complete()
        }
        if (view?.isPullRefreshing() == false) view?.showProgress()
        requests += categories.andThen(Observable.defer {
            storeInteractor.listApps(
                categoryId = category?.id,
                openSource = openSource,
                exclusive = exclusive,
            )
        })
            .observeOn(schedulers.mainThread())
            .subscribe(
                { onLoaded(it) },
                { onError() },
            )
    }

    private fun loadApps(offsetAppId: String) {
        requests.clear()
        requests += storeInteractor
            .listApps(offsetAppId, category?.id, openSource, exclusive)
            .observeOn(schedulers.mainThread())
            .retryWhenNonAuthErrors()
            .subscribe(
                { onLoaded(it) },
                { onError() },
            )
    }

    private fun onLoaded(page: AppsPage) {
        isError = false
        contentFilter = page.contentFilter
        view?.showContentFilter(page.contentFilter)
        updateFilterChipCount()
        val entities = page.entries
        if (entities.isNotEmpty()) {
            lastRawAppId = entities.last().appId
        }
        val blockedTags = preferences?.getBlockedTags().orEmpty()
        val localContentCodes = if (page.contentFilter.isEmpty()) {
            preferences?.getLocalContentFilter().orEmpty()
        } else {
            emptySet()
        }
        val needsMetaFilter = hideSuspicious || hideMalware || blockedTags.isNotEmpty() || localContentCodes.isNotEmpty()
        if (entities.isEmpty() || !needsMetaFilter) {
            appendEntities(entities)
            return
        }
        val indexedEntities = entities.withIndex().toList()
        requests += Observable.fromIterable(indexedEntities)
            .flatMap({ indexed ->
                storeInteractor.getAppMetaSummary(indexed.value.appId, indexed.value.ref)
                    .map { summary -> Pair(indexed, summary) }
                    .toObservable()
            }, SECURITY_CHECK_CONCURRENCY)
            .toList()
            .observeOn(schedulers.mainThread())
            .subscribe(
                { results ->
                    val filtered = results
                        .sortedBy { it.first.index }
                        .filter { (_, summary) ->
                            AppMetaFilterCache.shouldKeep(
                                summary = summary,
                                hideSuspicious = hideSuspicious,
                                hideMalware = hideMalware,
                                blockedTags = blockedTags,
                                localHiddenContentCodes = localContentCodes,
                            )
                        }
                        .map { it.first.value }
                    appendEntities(filtered)
                },
                {
                    appendEntities(entities)
                },
            )
    }

    private fun appendEntities(entities: List<AppEntity>) {
        val knownIds = this.items?.mapTo(mutableSetOf()) { it.id } ?: mutableSetOf()
        val newItems = entities
            .map { appConverter.convert(it) }
            .filter { knownIds.add(it.id) }
            .apply { if (isNotEmpty()) last().hasMore = true }
        this.items = this.items
            ?.apply { if (isNotEmpty()) last().hasProgress = false }
            ?.plus(newItems) ?: newItems
        bindItems()
    }

    private fun bindItems() {
        val items = this.items
        val showSections = shouldShowCategorySections()
        view?.setSectionMode(showSections)
        when {
            items.isNullOrEmpty() -> {
                view?.showPlaceholder()
            }
            showSections -> {
                if (sectionBuffers.isEmpty()) {
                    ensureRecentBuffer(items)
                    rebuildSectionsSnapshot()
                }
                val sections = categorySections.orEmpty()
                view?.let {
                    it.setCategorySections(sections)
                    it.setItems(items)
                    if (it.isPullRefreshing()) {
                        it.stopPullRefreshing()
                    } else {
                        it.showContent()
                    }
                }
                if (categoriesQueue.isEmpty() && dropdownItems.size > 1 && nextCategoryBatchIndex == 0) {
                    startCategorySections()
                } else if (!isLoadingCategoryBatch && nextCategoryBatchIndex == 0 && categoriesQueue.isNotEmpty()) {
                    loadNextCategoryBatch()
                }
            }
            else -> {
                adapterPresenter.get().onDataSourceChanged(items)
                view?.let {
                    it.setItems(items)
                    it.contentUpdated()
                    if (it.isPullRefreshing()) {
                        it.stopPullRefreshing()
                    } else {
                        it.showContent()
                    }
                }
            }
        }
    }

    private fun onError() {
        this.isError = true
        view?.showError()
    }

    override fun onUpdate() {
        view?.contentUpdated()
    }

    override fun scrollToTop() {
        view?.scrollToTop()
    }

    override fun hasActiveCategory(): Boolean = category != null || showAllRecentGrid

    override fun onBackPressed(): Boolean {
        if (category != null) {
            onCategorySelected(0)
            return true
        }
        if (showAllRecentGrid) {
            showAllRecentGrid = false
            view?.setSectionMode(shouldShowCategorySections())
            view?.scrollToTop()
            bindItems()
            router?.onBackStateChanged()
            return true
        }
        return false
    }

    override fun onItemClick(item: Item) {
        val app = items?.find { it.id == item.id } ?: return
        openApp(app)
    }

    override fun onLoadMore(item: Item) {
        val app = items?.find { it.id == item.id } ?: return
        loadApps(lastRawAppId ?: app.appId)
    }

    private fun onCategoriesLoaded(categories: List<Category>) {
        val categoryItems = categories.map { categoryConverter.convert(it) }.sortedBy { it.title }
        dropdownItems = dropdownItemConverter.convert(categoryItems)
        view?.showCategories(dropdownItems)
        selectedCategoryItem()?.let { view?.setSelectedCategory(it) }
    }

    private fun selectedCategoryItem(): CategoryDropdownItem? =
        dropdownItems.find { it.id == (category?.id ?: 0) } ?: dropdownItems.firstOrNull()

    private fun onCategorySelected(categoryId: Int) {
        if (categoryId == (category?.id ?: 0)) {
            if (categoryId == 0 && showAllRecentGrid) {
                showAllRecentGrid = false
                view?.setSectionMode(shouldShowCategorySections())
                view?.scrollToTop()
                bindItems()
                router?.onBackStateChanged()
            }
            return
        }
        val item = dropdownItems.find { it.id == categoryId } ?: return
        showAllRecentGrid = false
        category = if (categoryId == 0) {
            null
        } else {
            CategoryItem(id = item.id, title = item.title, icon = item.iconSvg ?: "")
        }
        view?.setSelectedCategory(item)
        view?.scrollToTop()
        router?.onBackStateChanged()
        invalidateApps()
    }

    private data class SectionBuffer(
        val order: Int,
        val categoryId: Int,
        val title: String,
        val loadedApps: MutableList<AppItem>,
        var visibleCount: Int,
        var lastRawAppId: String?,
        var hasMoreRemote: Boolean,
        var isLoadingMore: Boolean = false,
    )

    private data class CategoryBatchResult(
        val order: Int,
        val category: CategoryDropdownItem,
        val apps: List<AppItem>,
        val lastRawAppId: String?,
        val hasMoreRemote: Boolean,
    )

    private fun filterSectionEntries(entries: List<AppEntity>): List<AppItem> {
        val blockedTags = preferences?.getBlockedTags().orEmpty()
        val localContentCodes = if (contentFilter.isEmpty()) {
            preferences?.getLocalContentFilter().orEmpty()
        } else {
            emptySet()
        }
        val needsFilter = hideSuspicious || hideMalware || blockedTags.isNotEmpty() || localContentCodes.isNotEmpty()
        val filtered = if (needsFilter) {
            entries.filter { entry ->
                val cached = AppMetaFilterCache.getCached(entry.appId, entry.ref)
                cached == null || AppMetaFilterCache.shouldKeep(
                    summary = cached,
                    hideSuspicious = hideSuspicious,
                    hideMalware = hideMalware,
                    blockedTags = blockedTags,
                    localHiddenContentCodes = localContentCodes,
                )
            }
        } else {
            entries
        }
        return filtered.map { appConverter.convert(it) }
    }

    private fun ensureRecentBuffer(recentItems: List<AppItem>) {
        if (sectionBuffers.containsKey(0)) return
        val recentTitle = view?.getRecentlyUploadedTitle() ?: "Recently uploaded"
        sectionBuffers[0] = SectionBuffer(
            order = 0,
            categoryId = 0,
            title = recentTitle,
            loadedApps = recentItems.toMutableList(),
            visibleCount = minOf(INITIAL_SECTION_APPS, recentItems.size),
            lastRawAppId = lastRawAppId ?: recentItems.lastOrNull()?.appId,
            hasMoreRemote = recentItems.isNotEmpty(),
        )
    }

    private fun rebuildSectionsSnapshot() {
        categorySections = sectionBuffers.values
            .sortedBy { it.order }
            .map { buffer ->
                StoreCategorySection(
                    categoryId = buffer.categoryId,
                    title = buffer.title,
                    apps = buffer.loadedApps.take(buffer.visibleCount),
                )
            }
    }

    private fun emitSections() {
        rebuildSectionsSnapshot()
        val snapshot = categorySections.orEmpty()
        if (shouldShowCategorySections()) {
            view?.setCategorySections(snapshot)
        }
    }

    private fun startCategorySections() {
        sectionRequests.clear()
        val categoriesToLoad = dropdownItems.filter { it.id != 0 }
        if (categoriesToLoad.isEmpty()) return
        categoriesQueue = categoriesToLoad.mapIndexed { idx, cat -> (idx + 1) to cat }
        nextCategoryBatchIndex = 0
        isLoadingCategoryBatch = false
        loadNextCategoryBatch()
    }

    private fun loadNextCategoryBatch() {
        if (isLoadingCategoryBatch || !shouldShowCategorySections()) return
        if (nextCategoryBatchIndex >= categoriesQueue.size) return
        val start = nextCategoryBatchIndex
        val end = minOf(start + CATEGORIES_BATCH_SIZE, categoriesQueue.size)
        val batch = categoriesQueue.subList(start, end)
        isLoadingCategoryBatch = true

        sectionRequests += Observable.fromIterable(batch)
            .flatMap({ (order, cat) ->
                storeInteractor.listApps(
                    categoryId = cat.id,
                    openSource = openSource,
                    exclusive = exclusive,
                )
                    .map { page ->
                        val apps = filterSectionEntries(page.entries)
                        val rawLastId = page.entries.lastOrNull()?.appId
                        CategoryBatchResult(
                            order = order,
                            category = cat,
                            apps = apps,
                            lastRawAppId = rawLastId,
                            hasMoreRemote = rawLastId != null,
                        )
                    }
                    .onErrorReturn {
                        CategoryBatchResult(
                            order = order,
                            category = cat,
                            apps = emptyList(),
                            lastRawAppId = null,
                            hasMoreRemote = false,
                        )
                    }
            }, CATEGORY_SECTION_CONCURRENCY)
            .observeOn(schedulers.mainThread())
            .subscribe(
                { result ->
                    if (result.apps.isNotEmpty() && !sectionBuffers.containsKey(result.category.id)) {
                        val uniqueApps = result.apps.distinctBy { it.id }
                        sectionBuffers[result.category.id] = SectionBuffer(
                            order = result.order,
                            categoryId = result.category.id,
                            title = result.category.title,
                            loadedApps = uniqueApps.toMutableList(),
                            visibleCount = minOf(INITIAL_SECTION_APPS, uniqueApps.size),
                            lastRawAppId = result.lastRawAppId,
                            hasMoreRemote = result.hasMoreRemote,
                        )
                        emitSections()
                    }
                },
                {
                    isLoadingCategoryBatch = false
                },
                {
                    nextCategoryBatchIndex = end
                    isLoadingCategoryBatch = false
                    if (sectionBuffers.size <= 1 && nextCategoryBatchIndex < categoriesQueue.size) {
                        loadNextCategoryBatch()
                    }
                },
            )
    }

    private fun onSectionLoadMore(categoryId: Int) {
        val buffer = sectionBuffers[categoryId] ?: return
        if (buffer.visibleCount < buffer.loadedApps.size) {
            buffer.visibleCount = minOf(buffer.visibleCount + SECTION_PAGE_STEP, buffer.loadedApps.size)
            emitSections()
            return
        }
        val offsetId = buffer.lastRawAppId
        if (!buffer.hasMoreRemote || buffer.isLoadingMore || offsetId == null) return
        buffer.isLoadingMore = true
        sectionMoreRequests += storeInteractor.listApps(
            offsetAppId = offsetId,
            categoryId = if (categoryId == 0) null else categoryId,
            openSource = openSource,
            exclusive = exclusive,
        )
            .map { page ->
                Pair(page.entries.lastOrNull()?.appId, filterSectionEntries(page.entries))
            }
            .observeOn(schedulers.mainThread())
            .subscribe(
                { (newLastId, newApps) ->
                    buffer.isLoadingMore = false
                    buffer.hasMoreRemote = newLastId != null && newLastId != offsetId
                    if (newLastId != null) {
                        buffer.lastRawAppId = newLastId
                    }
                    val knownIds = buffer.loadedApps.mapTo(mutableSetOf()) { it.id }
                    val uniqueNew = newApps.filter { knownIds.add(it.id) }
                    if (uniqueNew.isNotEmpty()) {
                        buffer.loadedApps.addAll(uniqueNew)
                        buffer.visibleCount = minOf(buffer.visibleCount + SECTION_PAGE_STEP, buffer.loadedApps.size)
                        emitSections()
                    }
                },
                {
                    buffer.isLoadingMore = false
                },
            )
    }

    private fun onOpenSourceChanged(checked: Boolean) {
        if (checked == openSource) return
        openSource = checked
        updateFilterChipCount()
        view?.scrollToTop()
        invalidateApps()
    }

    private fun onExclusiveChanged(checked: Boolean) {
        if (checked == exclusive) return
        exclusive = checked
        updateFilterChipCount()
        view?.scrollToTop()
        invalidateApps()
    }

}

private const val KEY_APPS = "apps"
private const val KEY_CONTENT_FILTER = "content_filter"
private const val KEY_ERROR = "error"
private const val KEY_CATEGORY_ID = "category"
private const val KEY_DROPDOWN_ITEMS = "dropdown_items"
private const val KEY_OPEN_SOURCE = "open_source"
private const val KEY_EXCLUSIVE = "exclusive"
private const val KEY_HIDE_SUSPICIOUS = "hide_suspicious"
private const val KEY_HIDE_MALWARE = "hide_malware"
private const val KEY_LAST_RAW_APP_ID = "last_raw_app_id"
private const val KEY_SHOW_ALL_RECENT = "show_all_recent_grid"
private const val SECURITY_CHECK_CONCURRENCY = 4
private const val CATEGORY_SECTION_CONCURRENCY = 2
private const val INITIAL_SECTION_APPS = 6
private const val SECTION_PAGE_STEP = 6
private const val CATEGORIES_BATCH_SIZE = 4
