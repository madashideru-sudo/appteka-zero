package com.tomclaw.appsend.screen.search

import com.tomclaw.appsend.core.StoreApi
import com.tomclaw.appsend.dto.AppsPage
import com.tomclaw.appsend.screen.store.AppMetaFilterCache
import com.tomclaw.appsend.screen.store.AppMetaSummary
import com.tomclaw.appsend.screen.store.ContentFilterData
import com.tomclaw.appsend.screen.store.StorePreferencesProvider
import com.tomclaw.appsend.util.SchedulersFactory
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale

interface SearchInteractor {

    /**
     * Text and tags are independent filters. Either narrows the catalog
     * on its own; together, tags narrow what the text found.
     */
    fun searchApps(
        query: String,
        tags: List<String>,
        offset: Int = 0
    ): Observable<AppsPage>

    /** Tags carried by enough apps to be worth offering as a starting point. */
    fun loadPopularTags(): Observable<List<String>>

    /** Searches made before, newest first. */
    fun loadHistory(): Observable<List<SearchHistoryEntry>>

    /**
     * Remembers a search, if it is one worth offering again. These three
     * answer with the history as it stands afterwards.
     */
    fun addToHistory(query: String, tags: List<String>): Observable<List<SearchHistoryEntry>>

    fun removeFromHistory(entry: SearchHistoryEntry): Observable<List<SearchHistoryEntry>>

    fun clearHistory(): Observable<List<SearchHistoryEntry>>

    fun loadContentFilter(): Single<ContentFilterData> =
        Single.just(ContentFilterData(emptyList(), emptySet()))

    fun saveContentFilter(codes: Set<String>): Single<Set<String>> =
        Single.just(codes)

    fun getAppMetaSummary(appId: String, ref: String?): Single<AppMetaSummary> =
        Single.just(AppMetaSummary.EMPTY)

}

class SearchInteractorImpl(
    private val api: StoreApi,
    private val historyStorage: SearchHistoryStorage,
    private val locale: Locale,
    private val schedulers: SchedulersFactory,
    private val preferences: StorePreferencesProvider? = null,
) : SearchInteractor {

    override fun searchApps(
        query: String,
        tags: List<String>,
        offset: Int
    ): Observable<AppsPage> {
        return api.searchApps(
            query = query.takeIf { it.isNotBlank() },
            tags = tags.takeIf { it.isNotEmpty() }?.joinToString(separator = ","),
            offset = offset.takeIf { it > 0 },
            locale = locale.language
        )
            .map { list ->
                AppsPage(
                    entries = list.result.files,
                    contentFilter = list.result.contentFilter.orEmpty(),
                )
            }
            .toObservable()
            .subscribeOn(schedulers.io())
    }

    override fun loadPopularTags(): Observable<List<String>> {
        return api.getTags(minCount = POPULAR_TAGS_MIN_COUNT)
            .map { response ->
                response.result.tags
                    .take(POPULAR_TAGS_COUNT)
                    .map { it.tag }
            }
            .toObservable()
            .subscribeOn(schedulers.io())
    }

    override fun loadHistory(): Observable<List<SearchHistoryEntry>> {
        return Observable.fromCallable { historyStorage.load() }
            .subscribeOn(schedulers.io())
    }

    override fun addToHistory(
        query: String,
        tags: List<String>
    ): Observable<List<SearchHistoryEntry>> {
        return Observable.fromCallable { remember(SearchHistoryEntry(query.trim(), tags)) }
            .subscribeOn(schedulers.io())
    }

    override fun removeFromHistory(
        entry: SearchHistoryEntry
    ): Observable<List<SearchHistoryEntry>> {
        return Observable.fromCallable { store(historyStorage.load().filterNot { it == entry }) }
            .subscribeOn(schedulers.io())
    }

    override fun clearHistory(): Observable<List<SearchHistoryEntry>> {
        return Observable.fromCallable { store(emptyList()) }
            .subscribeOn(schedulers.io())
    }

    override fun loadContentFilter(): Single<ContentFilterData> {
        val catalogSingle = api.getContentFlags(locale.language)
            .map { it.result.flags }
        val hiddenSingle = api.getProfile(userId = null)
            .map { response ->
                val remote = response.result.profile.contentFilter.orEmpty().toSet()
                preferences?.setLocalContentFilter(remote)
                remote to false
            }
            .onErrorReturn {
                preferences?.getLocalContentFilter().orEmpty() to true
            }
        return Single.zip(catalogSingle, hiddenSingle) { catalog, (hidden, isLocal) ->
            ContentFilterData(catalog = catalog, hidden = hidden, isLocal = isLocal)
        }
            .subscribeOn(schedulers.io())
    }

    override fun saveContentFilter(codes: Set<String>): Single<Set<String>> {
        preferences?.setLocalContentFilter(codes)
        val value = codes.joinToString(separator = ",")
        return api
            .updateProfile(null, null, null, value.toRequestBody(TEXT_PLAIN))
            .map { response ->
                val remote = response.result.profile.contentFilter.orEmpty().toSet()
                preferences?.setLocalContentFilter(remote)
                remote
            }
            .onErrorReturnItem(codes)
            .subscribeOn(schedulers.io())
    }

    override fun getAppMetaSummary(appId: String, ref: String?): Single<AppMetaSummary> {
        return AppMetaFilterCache.get(api, locale, schedulers, appId, ref)
    }

    private fun remember(entry: SearchHistoryEntry): List<SearchHistoryEntry> {
        val previous = historyStorage.load()
        if (!entry.isWorthRemembering()) return previous
        val head = previous.firstOrNull()
        val kept = (if (head != null && head.isStepTowards(entry)) previous.drop(1) else previous)
            .filterNot { it.isSameSearch(entry) }
        return store(listOf(entry) + kept)
    }

    private fun store(history: List<SearchHistoryEntry>): List<SearchHistoryEntry> {
        return history.take(HISTORY_SIZE).also { historyStorage.save(it) }
    }

    private fun SearchHistoryEntry.isWorthRemembering(): Boolean =
        tags.isNotEmpty() || query.length >= MIN_QUERY_LENGTH

    private fun SearchHistoryEntry.isSameSearch(other: SearchHistoryEntry): Boolean =
        query.equals(other.query, ignoreCase = true) && hasSameTags(other)

    private fun SearchHistoryEntry.isStepTowards(other: SearchHistoryEntry): Boolean =
        query.isNotEmpty() && other.query.startsWith(query, ignoreCase = true) && hasSameTags(other)

    private fun SearchHistoryEntry.hasSameTags(other: SearchHistoryEntry): Boolean =
        tags.sorted() == other.tags.sorted()

    private companion object {
        val TEXT_PLAIN = "text/plain".toMediaType()
    }

}

private const val POPULAR_TAGS_MIN_COUNT = 3
private const val POPULAR_TAGS_COUNT = 300
private const val HISTORY_SIZE = 20
private const val MIN_QUERY_LENGTH = 2
