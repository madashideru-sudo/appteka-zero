package com.tomclaw.appsend.screen.store

import com.tomclaw.appsend.core.StoreApi
import com.tomclaw.appsend.core.content.ContentFlag
import com.tomclaw.appsend.dto.AppsPage
import com.tomclaw.appsend.util.SchedulersFactory
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Single
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale

data class ContentFilterData(
    val catalog: List<ContentFlag>,
    val hidden: Set<String>,
    val isLocal: Boolean = false,
)

interface StoreInteractor {

    fun listApps(
        offsetAppId: String? = null,
        categoryId: Int? = null,
        openSource: Boolean = false,
        exclusive: Boolean = false
    ): Observable<AppsPage>

    fun loadContentFilter(): Single<ContentFilterData> =
        Single.just(ContentFilterData(emptyList(), emptySet()))

    fun saveContentFilter(codes: Set<String>): Single<Set<String>> =
        Single.just(codes)

    fun getSecurityVerdict(appId: String, ref: String?): Single<String> =
        Single.just("")

    fun getAppMetaSummary(appId: String, ref: String?): Single<AppMetaSummary> =
        getSecurityVerdict(appId, ref).map { verdict -> AppMetaSummary(verdict = verdict) }

}

class StoreInteractorImpl(
    private val api: StoreApi,
    private val locale: Locale,
    private val schedulers: SchedulersFactory,
    private val preferences: StorePreferencesProvider? = null,
) : StoreInteractor {

    override fun listApps(
        offsetAppId: String?,
        categoryId: Int?,
        openSource: Boolean,
        exclusive: Boolean
    ): Observable<AppsPage> {
        return api.getTopList(
            appId = offsetAppId,
            locale = locale.language,
            categoryId = categoryId,
            openSource = true.takeIf { openSource },
            exclusive = true.takeIf { exclusive }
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

    override fun getSecurityVerdict(appId: String, ref: String?): Single<String> {
        return getAppMetaSummary(appId, ref).map { it.verdict }
    }

    override fun getAppMetaSummary(appId: String, ref: String?): Single<AppMetaSummary> {
        return AppMetaFilterCache.get(api, locale, schedulers, appId, ref)
    }

    private companion object {
        val TEXT_PLAIN = "text/plain".toMediaType()
    }

}
