package com.tomclaw.appsend.screen.search

import android.os.Bundle
import java.text.Normalizer
import com.tomclaw.appsend.categories.CategoriesInteractor
import com.tomclaw.appsend.categories.Category
import com.tomclaw.appsend.categories.CategoryConverter
import com.tomclaw.appsend.categories.CategoryItem
import com.tomclaw.appsend.core.content.ContentFlag
import com.tomclaw.appsend.dto.AppEntity
import com.tomclaw.appsend.dto.AppsPage
import com.tomclaw.appsend.screen.store.AppConverter
import com.tomclaw.appsend.screen.store.AppMetaFilterCache
import com.tomclaw.appsend.screen.store.CategoryDropdownItem
import com.tomclaw.appsend.screen.store.CategoryDropdownItemConverter
import com.tomclaw.appsend.screen.store.StoreFilterSelection
import com.tomclaw.appsend.screen.store.StorePreferencesProvider
import com.tomclaw.appsend.screen.store.adapter.ItemListener
import com.tomclaw.appsend.screen.store.adapter.app.AppItem
import com.tomclaw.appsend.screen.store.normalizeBlockedTag
import com.tomclaw.appsend.util.SchedulersFactory
import com.tomclaw.appsend.util.adapter.AdapterPresenter
import com.tomclaw.appsend.util.adapter.Item
import com.tomclaw.appsend.util.getParcelableArrayListCompat
import com.tomclaw.appsend.util.getParcelableCompat
import com.tomclaw.appsend.util.logDebug
import com.tomclaw.appsend.util.retryWhenNonAuthErrors
import dagger.Lazy
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.kotlin.plusAssign
import io.reactivex.rxjava3.subjects.PublishSubject
import java.util.concurrent.TimeUnit

interface SearchPresenter : ItemListener {

    fun attachView(view: SearchView)

    fun detachView()

    fun attachRouter(router: SearchRouter)

    fun detachRouter()

    fun saveState(): Bundle

    fun invalidateSearch()

    fun onBackPressed()

    fun onBlockedTagToggled(tag: String, blocked: Boolean)

    interface SearchRouter {

        fun openAppScreen(appId: String, title: String)

        fun openContentFilterScreen()

        fun openBlockTagDialog(tag: String)

        fun setBackCallbackEnabled(enabled: Boolean)

        fun leaveScreen()

    }

}

class SearchPresenterImpl(
    private val searchInteractor: SearchInteractor,
    private val categoriesInteractor: CategoriesInteractor,
    private val categoryConverter: CategoryConverter,
    private val dropdownItemConverter: CategoryDropdownItemConverter,
    private val adapterPresenter: Lazy<AdapterPresenter>,
    private val appConverter: AppConverter,
    private val schedulers: SchedulersFactory,
    private val preferences: StorePreferencesProvider,
    initialTags: List<String>,
    state: Bundle?,
) : SearchPresenter {

    private var view: SearchView? = null
    private var router: SearchPresenter.SearchRouter? = null

    private val subscriptions = CompositeDisposable()
    private var searchDisposable: Disposable? = null
    private var pageDisposable: Disposable? = null
    private var metaFilterDisposable: Disposable? = null
    private val rememberActions = PublishSubject.create<Unit>()

    private var rawEntities: MutableList<AppEntity> =
        state?.getParcelableArrayListCompat(KEY_RAW_APPS, AppEntity::class.java)
            ?.toMutableList() ?: mutableListOf()
    private var hasMoreRaw: Boolean = state?.getBoolean(KEY_HAS_MORE_RAW, false) ?: false
    private var items: List<AppItem>? =
        state?.getParcelableArrayListCompat(KEY_APPS, AppItem::class.java)
    private var isError: Boolean = state?.getBoolean(KEY_ERROR) == true

    private var category: CategoryItem? =
        state?.getParcelableCompat(KEY_CATEGORY, CategoryItem::class.java)
    private var dropdownItems: List<CategoryDropdownItem> =
        state?.getParcelableArrayListCompat(KEY_DROPDOWN_ITEMS, CategoryDropdownItem::class.java)
            ?: emptyList()
    private var openSource: Boolean = state?.getBoolean(KEY_OPEN_SOURCE) == true
    private var exclusive: Boolean = state?.getBoolean(KEY_EXCLUSIVE) == true
    private var hideSuspicious: Boolean =
        state?.getBoolean(KEY_HIDE_SUSPICIOUS) ?: preferences.isHideSuspicious()
    private var hideMalware: Boolean =
        state?.getBoolean(KEY_HIDE_MALWARE) ?: preferences.isHideMalware()
    private var sortOrder: SearchSortOrder = state?.getString(KEY_SORT_ORDER)
        ?.let { name -> SearchSortOrder.values().find { it.name == name } }
        ?: SearchSortOrder.LAST_UPDATE

    private var contentFilter: List<ContentFlag> =
        state?.getParcelableArrayListCompat(KEY_CONTENT_FILTER, ContentFlag::class.java)
            .orEmpty()

    private var query: String = state?.getString(KEY_QUERY).orEmpty()
    private var tags: List<String> =
        state?.getStringArrayList(KEY_TAGS) ?: initialTags

    private var popularTags: List<String>? =
        state?.getStringArrayList(KEY_POPULAR_TAGS)
    private var isLoadingPopularTags: Boolean = false

    private var popularTagsShown: Int =
        state?.getInt(KEY_POPULAR_TAGS_SHOWN, POPULAR_TAGS_PAGE) ?: POPULAR_TAGS_PAGE

    private var history: List<SearchHistoryEntry> = emptyList()

    private var historyShown: Int =
        state?.getInt(KEY_HISTORY_SHOWN, HISTORY_PAGE) ?: HISTORY_PAGE

    private val hasCriteria: Boolean
        get() = query.isNotBlank() || tags.isNotEmpty()

    override fun attachView(view: SearchView) {
        this.view = view

        view.showContentFilter(contentFilter)
        view.setSortOrder(sortOrder)
        updateFilterChipCount()
        if (dropdownItems.isNotEmpty()) {
            view.showCategories(dropdownItems)
            selectedCategoryItem()?.let { view.setSelectedCategory(it) }
        } else {
            loadCategories()
        }

        subscriptions += view.contentFilterClicks().subscribe {
            openFilterSheet()
        }
        subscriptions += view.filterClicks().subscribe {
            openFilterSheet()
        }
        subscriptions += view.filterApplied().subscribe { selection ->
            onFiltersApplied(selection)
        }
        subscriptions += view.categorySelectedClicks().subscribe { categoryId ->
            onCategorySelected(categoryId)
        }
        subscriptions += view.sortOrderClicks().subscribe { order ->
            onSortOrderSelected(order)
        }
        subscriptions += view.navigationClicks().subscribe {
            onBackPressed()
        }
        subscriptions += view.retryClicks().subscribe {
            performSearch()
        }
        subscriptions += view.refreshClicks().subscribe {
            invalidateSearch()
        }
        subscriptions += view.queryTextChanges()
            .subscribe { text ->
                if (text == query) return@subscribe
                query = text
                onCriteriaChanged(debounce = true)
            }
        subscriptions += view.tagRemoveClicks().subscribe { tag ->
            tags = tags.filterNot { it == tag }
            onCriteriaChanged()
        }
        subscriptions += view.tagSuggestionClicks().subscribe { tag ->
            addTag(tag)
        }
        subscriptions += view.tagLongClicks().subscribe { tag ->
            router?.openBlockTagDialog(tag)
        }
        subscriptions += view.customTagClicks().subscribe { tag ->
            addTag(tag)
        }
        subscriptions += view.popularTagClicks().subscribe { tag ->
            addTag(tag)
        }
        subscriptions += view.moreTagsClicks().subscribe {
            popularTagsShown += POPULAR_TAGS_PAGE
            bindTags()
        }
        subscriptions += view.searchActions().subscribe {
            rememberActions.onNext(Unit)
        }
        subscriptions += view.historyClicks().subscribe { item ->
            applyHistoryItem(item)
        }
        subscriptions += view.historyRemoveClicks().subscribe { item ->
            bindHistoryFrom(searchInteractor.removeFromHistory(item.toEntry()))
        }
        subscriptions += view.historyClearClicks().subscribe {
            bindHistoryFrom(searchInteractor.clearHistory())
        }
        subscriptions += view.moreHistoryClicks().subscribe {
            historyShown += HISTORY_PAGE_MORE
            bindHistory()
        }

        if (query.isNotEmpty()) {
            view.setQueryText(query)
        }
        bindTags()
        loadPopularTags()
        bindHistoryFrom(searchInteractor.loadHistory())

        when {
            isError -> onError()
            items != null -> {
                bindItems()
                observeHistoryIntent(Observable.just(!items.isNullOrEmpty()))
            }
            hasCriteria -> performSearch()
            else -> showPlaceholder()
        }
    }

    override fun detachView() {
        searchDisposable?.dispose()
        searchDisposable = null
        pageDisposable?.dispose()
        pageDisposable = null
        metaFilterDisposable?.dispose()
        metaFilterDisposable = null
        subscriptions.clear()
        this.view = null
    }

    override fun attachRouter(router: SearchPresenter.SearchRouter) {
        this.router = router
        router.setBackCallbackEnabled(hasCriteria)
    }

    override fun detachRouter() {
        this.router = null
    }

    override fun saveState() = Bundle().apply {
        putParcelableArrayList(KEY_RAW_APPS, ArrayList(rawEntities))
        putBoolean(KEY_HAS_MORE_RAW, hasMoreRaw)
        putParcelableArrayList(KEY_APPS, items?.let { ArrayList(it) })
        putBoolean(KEY_ERROR, isError)
        putString(KEY_QUERY, query)
        putStringArrayList(KEY_TAGS, ArrayList(tags))
        putParcelable(KEY_CATEGORY, category)
        putParcelableArrayList(KEY_DROPDOWN_ITEMS, ArrayList(dropdownItems))
        putBoolean(KEY_OPEN_SOURCE, openSource)
        putBoolean(KEY_EXCLUSIVE, exclusive)
        putBoolean(KEY_HIDE_SUSPICIOUS, hideSuspicious)
        putBoolean(KEY_HIDE_MALWARE, hideMalware)
        putString(KEY_SORT_ORDER, sortOrder.name)
        popularTags?.let { putStringArrayList(KEY_POPULAR_TAGS, ArrayList(it)) }
        putInt(KEY_POPULAR_TAGS_SHOWN, popularTagsShown)
        putInt(KEY_HISTORY_SHOWN, historyShown)
        putParcelableArrayList(KEY_CONTENT_FILTER, ArrayList(contentFilter))
    }

    override fun invalidateSearch() {
        rawEntities.clear()
        hasMoreRaw = false
        items = null
        isError = false
        if (hasCriteria) performSearch() else showPlaceholder()
    }

    override fun onBlockedTagToggled(tag: String, blocked: Boolean) {
        view?.showTagBlockedMessage(tag, blocked)
        updateFilterChipCount()
        bindTags()
        if (hasCriteria && rawEntities.isNotEmpty()) {
            applyFiltersAndBind(scrollToTop = false)
        }
    }

    private fun loadCategories() {
        subscriptions += categoriesInteractor.getCategories()
            .observeOn(schedulers.mainThread())
            .subscribe(
                { categories -> onCategoriesLoaded(categories) },
                { logDebug("Search categories unavailable: ${it.javaClass.simpleName}") },
            )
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
        if (categoryId == (category?.id ?: 0)) return
        val item = dropdownItems.find { it.id == categoryId } ?: return
        category = if (categoryId == 0) {
            null
        } else {
            CategoryItem(id = item.id, title = item.title, icon = item.iconSvg ?: "")
        }
        view?.setSelectedCategory(item)
        if (hasCriteria && rawEntities.isNotEmpty()) {
            applyFiltersAndBind(scrollToTop = true)
        }
    }

    private fun onSortOrderSelected(order: SearchSortOrder) {
        if (order == sortOrder) return
        sortOrder = order
        view?.setSortOrder(order)
        if (hasCriteria && rawEntities.isNotEmpty()) {
            applyFiltersAndBind(scrollToTop = true)
        }
    }

    private fun openFilterSheet() {
        view?.openFilterSheet(
            openSource = openSource,
            exclusive = exclusive,
            hideSuspicious = hideSuspicious,
            hideMalware = hideMalware,
        )
        subscriptions += searchInteractor.loadContentFilter()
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
        preferences.setHideSuspicious(hideSuspicious)
        preferences.setHideMalware(hideMalware)
        updateFilterChipCount()
        bindTags()

        val contentCodes = selection.hiddenContentCodes
        if (contentCodes != null) {
            subscriptions += searchInteractor.saveContentFilter(contentCodes)
                .observeOn(schedulers.mainThread())
                .subscribe(
                    {
                        if (hasCriteria) {
                            view?.scrollToTop()
                            invalidateSearch()
                        }
                    },
                    {
                        view?.showContentFilterSaveError()
                        if (localChanged && hasCriteria) {
                            applyFiltersAndBind(scrollToTop = true)
                        }
                    },
                )
        } else if (localChanged && hasCriteria && rawEntities.isNotEmpty()) {
            applyFiltersAndBind(scrollToTop = true)
        }
    }

    private fun updateFilterChipCount() {
        var count = 0
        if (openSource) count++
        if (exclusive) count++
        if (hideSuspicious) count++
        if (hideMalware) count++
        count += preferences.getBlockedTags().size
        val contentCount = if (contentFilter.isNotEmpty()) {
            contentFilter.size
        } else {
            preferences.getLocalContentFilter().size
        }
        count += contentCount
        view?.setActiveFilterCount(count)
    }

    private fun addTag(tag: String) {
        if (tags.any { it.equals(tag, ignoreCase = true) }) return
        tags = tags + tag
        if (query.isNotEmpty()) {
            query = ""
            view?.setQueryText("")
        }
        onCriteriaChanged()
    }

    override fun onBackPressed() {
        if (!hasCriteria) {
            router?.leaveScreen()
            return
        }
        query = ""
        tags = emptyList()
        view?.setQueryText("")
        onCriteriaChanged()
    }

    private fun onCriteriaChanged(debounce: Boolean = false) {
        bindTags()
        router?.setBackCallbackEnabled(hasCriteria)
        if (hasCriteria) performSearch(if (debounce) DEBOUNCE_DELAY_MS else 0L) else showPlaceholder()
    }

    private fun bindTags() {
        val view = this.view ?: return
        val blocked = preferences.getBlockedTags()
        val available = popularTags.orEmpty().filterNot { tag ->
            isSelected(tag) || normalizeBlockedTag(tag) in blocked
        }
        val text = normalizeTag(query)
        val suggestions = when {
            !hasCriteria -> emptyList()
            text.isEmpty() -> available
            else -> available
                .filter { it.contains(text, ignoreCase = true) }
                .sortedBy { if (it.startsWith(text, ignoreCase = true)) 0 else 1 }
        }.take(SUGGESTIONS_COUNT)
        val custom = text.takeIf { it.isNotEmpty() && !isKnownTag(it) }
        view.showTags(selected = tags, suggestions = suggestions, custom = custom)
        val popular = available.take(popularTagsShown)
        view.showPopularTags(popular, hasMore = available.size > popular.size)
    }

    private fun isSelected(tag: String): Boolean =
        tags.any { it.equals(tag, ignoreCase = true) }

    private fun isKnownTag(tag: String): Boolean =
        isSelected(tag) || popularTags.orEmpty().any { it.equals(tag, ignoreCase = true) }

    private fun normalizeTag(raw: String): String =
        raw.replace(TAG_SEPARATORS, " ").trim().lowercase()

    private fun performSearch(delayMillis: Long = 0L) {
        searchDisposable?.dispose()
        pageDisposable?.dispose()
        metaFilterDisposable?.dispose()
        if (!hasCriteria) {
            showPlaceholder()
            return
        }
        rawEntities.clear()
        hasMoreRaw = false
        items = null
        isError = false
        val criteria = SearchHistoryEntry(query.trim(), tags.toList())
        if (view?.isPullRefreshing() == false) view?.showProgress()
        val results = Observable.merge(
            Observable.timer(delayMillis, TimeUnit.MILLISECONDS, schedulers.mainThread()).map { Unit },
            rememberActions,
        ).take(1)
            .flatMap { searchInteractor.searchApps(criteria.query, criteria.tags) }
            .observeOn(schedulers.mainThread())
            .doOnNext { onLoaded(it, isNewSearch = true) }
            .map { it.entries.isNotEmpty() }
            .doOnError { onError() }
            .onErrorComplete()
        observeHistoryIntent(results, delayMillis, criteria)
    }

    private fun observeHistoryIntent(
        results: Observable<Boolean>,
        delayMillis: Long = 0L,
        criteria: SearchHistoryEntry = SearchHistoryEntry(query.trim(), tags.toList()),
    ) {
        val intent = Observable.merge(
            Observable.timer(delayMillis + HISTORY_DELAY_MS, TimeUnit.MILLISECONDS, schedulers.mainThread()).map { Unit },
            rememberActions,
        ).take(1)
        searchDisposable = Observable.combineLatest(intent, results) { _, found -> found }
            .take(1)
            .filter { it }
            .flatMap { searchInteractor.addToHistory(criteria.query, criteria.tags) }
            .observeOn(schedulers.mainThread())
            .subscribe(
                { entries ->
                    history = entries
                    bindHistory()
                },
                { logDebug("Search history unavailable: ${it.javaClass.simpleName}") },
            )
    }

    private fun loadMore(offset: Int) {
        if (!hasCriteria) return

        pageDisposable?.dispose()
        pageDisposable = searchInteractor.searchApps(query.trim(), tags, offset)
            .observeOn(schedulers.mainThread())
            .retryWhenNonAuthErrors()
            .subscribe(
                { onLoaded(it, isNewSearch = false) },
                { onError() }
            )
    }

    private fun onLoaded(page: AppsPage, isNewSearch: Boolean) {
        isError = false
        contentFilter = page.contentFilter
        view?.showContentFilter(page.contentFilter)
        updateFilterChipCount()
        hasMoreRaw = page.entries.isNotEmpty()
        if (isNewSearch) {
            rawEntities = page.entries.toMutableList()
        } else {
            val knownIds = rawEntities.mapTo(mutableSetOf()) { it.appId }
            rawEntities.addAll(page.entries.filter { knownIds.add(it.appId) })
        }
        applyFiltersAndBind(scrollToTop = isNewSearch)
    }

    private fun applyFiltersAndBind(scrollToTop: Boolean) {
        metaFilterDisposable?.dispose()
        val selectedCategoryId = category?.id
        val localFiltered = rawEntities.filter { entity ->
            (selectedCategoryId == null || selectedCategoryId == 0 || entity.category?.id == selectedCategoryId) &&
                (!openSource || !entity.sourceUrl.isNullOrBlank()) &&
                (!exclusive || entity.exclusive)
        }
        val blockedTags = preferences.getBlockedTags()
        val localContentCodes = if (contentFilter.isEmpty()) {
            preferences.getLocalContentFilter()
        } else {
            emptySet()
        }
        val needsMetaFilter = hideSuspicious || hideMalware || blockedTags.isNotEmpty() || localContentCodes.isNotEmpty()
        if (localFiltered.isEmpty() || !needsMetaFilter) {
            finishBind(sortEntities(localFiltered), scrollToTop)
            return
        }
        val indexed = localFiltered.withIndex().toList()
        metaFilterDisposable = Observable.fromIterable(indexed)
            .flatMap({ item ->
                searchInteractor.getAppMetaSummary(item.value.appId, item.value.ref)
                    .map { summary -> Pair(item, summary) }
                    .toObservable()
            }, META_CHECK_CONCURRENCY)
            .toList()
            .observeOn(schedulers.mainThread())
            .subscribe(
                { results ->
                    val kept = results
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
                    finishBind(sortEntities(kept), scrollToTop)
                },
                {
                    finishBind(sortEntities(localFiltered), scrollToTop)
                },
            )
    }

    private fun sortEntities(entities: List<AppEntity>): List<AppEntity> = when (sortOrder) {
        SearchSortOrder.RELEVANCE -> sortByRelevance(entities, query)
        SearchSortOrder.LAST_UPDATE -> entities.sortedByDescending { it.time }
        SearchSortOrder.DOWNLOADS -> entities.sortedByDescending { it.downloads }
        SearchSortOrder.RATING -> entities.sortedByDescending { it.rating }
        SearchSortOrder.SIZE -> entities.sortedByDescending { it.size }
    }

    private fun sortByRelevance(entities: List<AppEntity>, rawQuery: String): List<AppEntity> {
        val normalizedQuery = normalizeSearchText(rawQuery)
        if (normalizedQuery.isEmpty()) return entities
        val tokens = normalizedQuery.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        return entities.sortedWith(
            compareByDescending<AppEntity> { relevanceScore(it, normalizedQuery, tokens) }
                .thenByDescending { it.downloads }
                .thenByDescending { it.time }
        )
    }

    private fun relevanceScore(
        entity: AppEntity,
        normalizedQuery: String,
        tokens: List<String>,
    ): Int {
        val title = normalizeSearchText(entity.title)
        val pkg = normalizeSearchText(entity.packageName)
        val titleTokens = title.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        val pkgTokens = pkg.split(TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
        var score = 0

        // App name (title) matches have highest priority
        when {
            title == normalizedQuery -> score += 1000
            title.startsWith(normalizedQuery) -> score += 700
            titleTokens.any { it == normalizedQuery } -> score += 550
            title.contains(normalizedQuery) -> score += 400
        }

        // Package name matches come right after title matches
        when {
            pkg == normalizedQuery -> score += 350
            pkgTokens.any { it == normalizedQuery } -> score += 280
            pkg.contains(normalizedQuery) -> score += 180
        }

        // Multi-word token matching
        if (tokens.size > 1) {
            var matchedTitleTokens = 0
            for (token in tokens) {
                when {
                    titleTokens.any { it == token } -> {
                        score += 120
                        matchedTitleTokens++
                    }
                    title.contains(token) -> {
                        score += 60
                        matchedTitleTokens++
                    }
                }
                when {
                    pkgTokens.any { it == token } -> score += 45
                    pkg.contains(token) -> score += 20
                }
            }
            if (matchedTitleTokens == tokens.size) {
                score += 200
            }
        }

        return score
    }

    private fun normalizeSearchText(text: String): String {
        val decomposed = Normalizer.normalize(text.trim().lowercase(), Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "")
    }

    private fun finishBind(entities: List<AppEntity>, scrollToTop: Boolean) {
        val mapped = entities
            .map { appConverter.convert(it) }
            .apply {
                if (isNotEmpty() && hasMoreRaw) {
                    last().hasMore = true
                }
            }
        this.items = mapped
        bindItems(scrollToTop = scrollToTop)
    }

    private fun bindItems(scrollToTop: Boolean = false) {
        val items = this.items
        if (items.isNullOrEmpty()) {
            view?.showEmptyResult()
            return
        }
        adapterPresenter.get().onDataSourceChanged(items)
        view?.let {
            it.contentUpdated()
            if (scrollToTop) {
                it.scrollToTop()
            }
            if (it.isPullRefreshing()) {
                it.stopPullRefreshing()
            } else {
                it.showContent()
            }
        }
    }

    private fun showPlaceholder() {
        searchDisposable?.dispose()
        pageDisposable?.dispose()
        metaFilterDisposable?.dispose()
        isError = false
        rawEntities.clear()
        hasMoreRaw = false
        items = null
        view?.showPlaceholder()
        loadPopularTags()
    }

    private fun loadPopularTags() {
        if (popularTags != null || isLoadingPopularTags) return
        isLoadingPopularTags = true
        subscriptions += searchInteractor.loadPopularTags()
            .observeOn(schedulers.mainThread())
            .doFinally { isLoadingPopularTags = false }
            .subscribe(
                { loadedTags ->
                    popularTags = loadedTags
                    bindTags()
                },
                { }
            )
    }

    private fun applyHistoryItem(item: SearchHistoryItem) {
        query = item.query
        tags = item.tags
        view?.setQueryText(item.query)
        onCriteriaChanged()
    }

    private fun bindHistory() {
        val shown = history.take(historyShown)
        view?.showHistory(shown.map { it.toItem() }, hasMore = history.size > shown.size)
    }

    private fun SearchHistoryEntry.toItem(): SearchHistoryItem {
        val joined = tags.joinToString(separator = ", ")
        return SearchHistoryItem(
            query = query,
            tags = tags,
            title = query.ifEmpty { joined },
            subtitle = joined.takeIf { query.isNotEmpty() && tags.isNotEmpty() },
        )
    }

    private fun SearchHistoryItem.toEntry() = SearchHistoryEntry(query, tags)

    private fun bindHistoryFrom(source: Observable<List<SearchHistoryEntry>>) {
        subscriptions += source
            .observeOn(schedulers.mainThread())
            .subscribe(
                { entries ->
                    history = entries
                    bindHistory()
                },
                { }
            )
    }

    private fun onError() {
        this.isError = true
        view?.showError()
    }

    override fun onItemClick(item: Item) {
        val app = items?.find { it.id == item.id } ?: return
        rememberActions.onNext(Unit)
        router?.openAppScreen(app.appId, app.title)
    }

    override fun onLoadMore(item: Item) {
        if (!hasMoreRaw) return
        loadMore(rawEntities.size)
    }

}

private const val KEY_RAW_APPS = "raw_apps"
private const val KEY_HAS_MORE_RAW = "has_more_raw"
private const val KEY_APPS = "apps"
private const val KEY_CONTENT_FILTER = "content_filter"
private const val KEY_ERROR = "error"
private const val KEY_QUERY = "query"
private const val KEY_TAGS = "tags"
private const val KEY_CATEGORY = "category"
private const val KEY_DROPDOWN_ITEMS = "dropdown_items"
private const val KEY_OPEN_SOURCE = "open_source"
private const val KEY_EXCLUSIVE = "exclusive"
private const val KEY_HIDE_SUSPICIOUS = "hide_suspicious"
private const val KEY_HIDE_MALWARE = "hide_malware"
private const val KEY_SORT_ORDER = "sort_order"
private const val KEY_POPULAR_TAGS = "popular_tags"
private const val KEY_POPULAR_TAGS_SHOWN = "popular_tags_shown"
private const val KEY_HISTORY_SHOWN = "history_shown"
private const val DEBOUNCE_DELAY_MS = 500L
private const val HISTORY_DELAY_MS = 4000L
private const val HISTORY_PAGE = 4
private const val HISTORY_PAGE_MORE = 8
private const val POPULAR_TAGS_PAGE = 30
private const val SUGGESTIONS_COUNT = 8
private const val META_CHECK_CONCURRENCY = 4
private val TAG_SEPARATORS = Regex("[,\\s]+")
private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
private val TOKEN_SPLIT_REGEX = Regex("[\\s._\\-:]+")
