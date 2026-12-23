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
import com.tomclaw.appsend.util.Analytics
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

    interface StoreRouter {

        fun openAppScreen(appId: String, title: String)

        fun openReleaseScreen(ref: String, title: String)

        fun openContentFilterScreen()

    }

}

class StorePresenterImpl(
    private val storeInteractor: StoreInteractor,
    private val categoriesInteractor: CategoriesInteractor,
    private val categoryConverter: CategoryConverter,
    private val dropdownItemConverter: CategoryDropdownItemConverter,
    private val adapterPresenter: Lazy<AdapterPresenter>,
    private val appConverter: AppConverter,
    private val analytics: Analytics,
    private val schedulers: SchedulersFactory,
    state: Bundle?,
    private val preferences: StorePreferencesProvider? = null,
) : StorePresenter {

    private var view: StoreView? = null
    private var router: StorePresenter.StoreRouter? = null
    private val subscriptions = CompositeDisposable()
    private val requests = CompositeDisposable()
    private val sectionRequests = CompositeDisposable()
    private var showAllRecentGrid: Boolean = state?.getBoolean(KEY_SHOW_ALL_RECENT) == true
    private var categorySections: List<StoreCategorySection>? = null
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
            analytics.trackEvent("store-refresh")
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
        sectionRequests.clear()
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
                val sections = categorySections ?: listOf(
                    StoreCategorySection(
                        categoryId = 0,
                        title = view?.getRecentlyUploadedTitle() ?: "Recently uploaded",
                        apps = items,
                    )
                )
                view?.let {
                    it.setCategorySections(sections)
                    it.setItems(items)
                    if (it.isPullRefreshing()) {
                        it.stopPullRefreshing()
                    } else {
                        it.showContent()
                    }
                }
                if (categorySections == null && dropdownItems.size > 1) {
                    loadCategorySections(items)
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
            }
            return
        }
        val item = dropdownItems.find { it.id == categoryId } ?: return
        showAllRecentGrid = false
        category = if (categoryId == 0) {
            analytics.trackEvent("store-category-cleared")
            null
        } else {
            analytics.trackEvent("store-category-selected")
            CategoryItem(id = item.id, title = item.title, icon = item.iconSvg ?: "")
        }
        view?.setSelectedCategory(item)
        view?.scrollToTop()
        invalidateApps()
    }

    private fun loadCategorySections(recentItems: List<AppItem>) {
        sectionRequests.clear()
        val categoriesToLoad = dropdownItems.filter { it.id != 0 }
        if (categoriesToLoad.isEmpty()) return
        val blockedTags = preferences?.getBlockedTags().orEmpty()
        val localContentCodes = if (contentFilter.isEmpty()) {
            preferences?.getLocalContentFilter().orEmpty()
        } else {
            emptySet()
        }
        val needsFilter = hideSuspicious || hideMalware || blockedTags.isNotEmpty() || localContentCodes.isNotEmpty()
        val recentTitle = view?.getRecentlyUploadedTitle() ?: "Recently uploaded"
        val indexedCats = categoriesToLoad.withIndex().toList()
        sectionRequests += Observable.fromIterable(indexedCats)
            .flatMap({ (idx, cat) ->
                storeInteractor.listApps(
                    categoryId = cat.id,
                    openSource = openSource,
                    exclusive = exclusive,
                )
                    .map { page ->
                        val apps = page.entries
                            .let { entries ->
                                if (needsFilter) {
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
                            }
                            .map { appConverter.convert(it) }
                        Triple(idx, cat, apps)
                    }
                    .onErrorReturn { Triple(idx, cat, emptyList()) }
            }, CATEGORY_SECTION_CONCURRENCY)
            .toList()
            .observeOn(schedulers.mainThread())
            .subscribe(
                { results ->
                    val built = mutableListOf<StoreCategorySection>()
                    built.add(
                        StoreCategorySection(
                            categoryId = 0,
                            title = recentTitle,
                            apps = recentItems,
                        )
                    )
                    results.sortedBy { it.first }.forEach { (_, cat, apps) ->
                        if (apps.isNotEmpty()) {
                            built.add(
                                StoreCategorySection(
                                    categoryId = cat.id,
                                    title = cat.title,
                                    apps = apps,
                                )
                            )
                        }
                    }
                    categorySections = built
                    if (shouldShowCategorySections()) {
                        view?.setCategorySections(built)
                    }
                },
                {}
            )
    }

    private fun onOpenSourceChanged(checked: Boolean) {
        if (checked == openSource) return
        openSource = checked
        analytics.trackEvent("store-filter-open-source")
        updateFilterChipCount()
        view?.scrollToTop()
        invalidateApps()
    }

    private fun onExclusiveChanged(checked: Boolean) {
        if (checked == exclusive) return
        exclusive = checked
        analytics.trackEvent("store-filter-exclusive")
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
private const val CATEGORY_SECTION_CONCURRENCY = 3
