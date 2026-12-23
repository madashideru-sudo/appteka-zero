package com.tomclaw.appsend.screen.store

import com.tomclaw.appsend.core.StoreApi
import com.tomclaw.appsend.screen.details.api.SECURITY_VERDICT_MALWARE
import com.tomclaw.appsend.screen.details.api.SECURITY_VERDICT_SUSPICIOUS
import com.tomclaw.appsend.util.SchedulersFactory
import io.reactivex.rxjava3.core.Single
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AppMetaSummary(
    val verdict: String = "",
    val tags: Set<String> = emptySet(),
    val contentFlagCodes: Set<String> = emptySet(),
) {
    companion object {
        val EMPTY = AppMetaSummary()
    }
}

object AppMetaFilterCache {

    private val cache = ConcurrentHashMap<String, AppMetaSummary>()

    fun getCached(appId: String, ref: String?): AppMetaSummary? {
        return cache["$appId|${ref.orEmpty()}"]
    }

    fun get(
        api: StoreApi,
        locale: Locale,
        schedulers: SchedulersFactory,
        appId: String,
        ref: String?,
    ): Single<AppMetaSummary> {
        val key = "$appId|${ref.orEmpty()}"
        cache[key]?.let { cached ->
            return Single.just(cached)
        }
        return api.getInfo(
            appId = appId,
            packageName = null,
            ref = ref,
            locale = locale.language,
        )
            .map { response ->
                val result = response.result
                val summary = AppMetaSummary(
                    verdict = result.security?.verdict.orEmpty(),
                    tags = result.meta?.aiTags
                        ?.mapNotNull { normalizeBlockedTag(it).takeIf(String::isNotEmpty) }
                        ?.toSet()
                        ?: emptySet(),
                    contentFlagCodes = result.meta?.contentFlags
                        ?.map { it.code }
                        ?.toSet()
                        ?: emptySet(),
                )
                cache[key] = summary
                summary
            }
            .onErrorReturnItem(AppMetaSummary.EMPTY)
            .subscribeOn(schedulers.io())
    }

    fun shouldKeep(
        summary: AppMetaSummary,
        hideSuspicious: Boolean,
        hideMalware: Boolean,
        blockedTags: Set<String>,
        localHiddenContentCodes: Set<String>,
    ): Boolean {
        if (hideSuspicious && summary.verdict.equals(SECURITY_VERDICT_SUSPICIOUS, ignoreCase = true)) {
            return false
        }
        if (hideMalware && summary.verdict.equals(SECURITY_VERDICT_MALWARE, ignoreCase = true)) {
            return false
        }
        if (blockedTags.isNotEmpty() && summary.tags.any { it in blockedTags }) {
            return false
        }
        if (localHiddenContentCodes.isNotEmpty() && summary.contentFlagCodes.any { it in localHiddenContentCodes }) {
            return false
        }
        return true
    }

}
