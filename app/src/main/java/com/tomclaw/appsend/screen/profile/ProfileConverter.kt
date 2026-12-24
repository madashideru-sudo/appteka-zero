package com.tomclaw.appsend.screen.profile

import com.tomclaw.appsend.core.permissions.Capability
import com.tomclaw.appsend.core.permissions.CapabilityAction
import com.tomclaw.appsend.core.permissions.CapabilityPolicy
import com.tomclaw.appsend.util.adapter.Item
import com.tomclaw.appsend.dto.AppEntity
import com.tomclaw.appsend.screen.home.api.ModerationData
import com.tomclaw.appsend.screen.profile.adapter.app.AppItem
import com.tomclaw.appsend.screen.profile.adapter.downloads.DownloadsItem
import com.tomclaw.appsend.screen.profile.adapter.favorites.FavoritesItem
import com.tomclaw.appsend.screen.profile.adapter.feed.FeedItem
import com.tomclaw.appsend.screen.profile.adapter.header.HeaderItem
import com.tomclaw.appsend.screen.profile.adapter.moderation.ModerationItem
import com.tomclaw.appsend.screen.profile.adapter.placeholder.PlaceholderItem
import com.tomclaw.appsend.screen.profile.adapter.review.ReviewItem
import com.tomclaw.appsend.screen.profile.adapter.reviews.ReviewsItem
import com.tomclaw.appsend.core.LocalAppEntry
import com.tomclaw.appsend.screen.profile.adapter.local_shelf.LocalShelfItem
import com.tomclaw.appsend.screen.profile.adapter.unauthorized.UnauthorizedItem
import com.tomclaw.appsend.screen.profile.adapter.uploads.UploadsItem
import com.tomclaw.appsend.screen.profile.api.Profile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

interface ProfileConverter {

    fun convertProfile(
        profile: Profile,
        uploads: List<AppEntity>?,
        moderation: ModerationData?,
        isSelf: Boolean,
        userCapabilities: Map<String, Capability>?,
        downloads: List<AppEntity>? = null,
        favorites: List<AppEntity>? = null,
        downloadsTitle: String? = null,
        downloadsSubtitle: String? = null,
        favoritesTitle: String? = null,
        favoritesSubtitle: String? = null,
    ): List<Item>

    fun unauthorizedProfile(): List<Item>

    fun unauthorizedProfile(
        downloadsTitle: String,
        downloadsSubtitle: String,
        downloads: List<LocalAppEntry>,
        favoritesTitle: String,
        favoritesSubtitle: String,
        favorites: List<LocalAppEntry>,
    ): List<Item> = unauthorizedProfile()

    fun convertApps(uploads: List<AppEntity>?): List<AppItem>

}

class ProfileConverterImpl : ProfileConverter {

    private val id = AtomicLong(1)

    override fun convertProfile(
        profile: Profile,
        uploads: List<AppEntity>?,
        moderation: ModerationData?,
        isSelf: Boolean,
        userCapabilities: Map<String, Capability>?,
        downloads: List<AppEntity>?,
        favorites: List<AppEntity>?,
        downloadsTitle: String?,
        downloadsSubtitle: String?,
        favoritesTitle: String?,
        favoritesSubtitle: String?,
    ): List<Item> {
        val items = mutableListOf<Item>()
        var isInactive = true
        items.add(
            HeaderItem(
                id = id.incrementAndGet(),
                userName = profile.name,
                userEmail = if (isSelf) profile.email else null,
                userBio = profile.bio,
                userIcon = profile.userIcon,
                joinTime = TimeUnit.SECONDS.toMillis(profile.joinTime),
                lastSeen = TimeUnit.SECONDS.toMillis(profile.lastSeen),
                role = profile.role,
                isRegistered = profile.isRegistered,
                isVerified = profile.isVerified,
                isSelf = isSelf,
                isSubscribed = profile.isSubscribed,
                nameRegex = profile.nameRegex,
                primaryBadge = profile.primaryBadge,
                badges = profile.badges,
            )
        )
        if (profile.feedCount + profile.subsCount + profile.pubsCount > 0) {
            items.add(
                FeedItem(
                    id = id.incrementAndGet(),
                    feedCount = profile.feedCount,
                    subsCount = profile.subsCount,
                    pubsCount = profile.pubsCount,
                )
            )
        }
        // Server-resolved capability is the source of truth for showing
        // the moderation entry; legacy `moderation.moderator` flag is
        // kept as the unknown-fallback so old servers (without
        // /user/capabilities) still behave like before.
        val canEnterModeration = CapabilityPolicy.isAllowed(
            action = CapabilityAction.MODERATION_ENTER,
            capabilities = userCapabilities,
            allowOnUnknown = moderation?.moderator == true,
        )
        if (isSelf && canEnterModeration && moderation != null) {
            items.add(
                ModerationItem(
                    id = id.incrementAndGet(),
                    count = moderation.count,
                )
            )
            isInactive = false
        }
        if (profile.filesCount > 0) {
            val appItems = convertApps(uploads)

            items.add(
                UploadsItem(
                    id = id.incrementAndGet(),
                    userId = profile.userId,
                    uploads = profile.filesCount,
                    downloads = profile.totalDownloads,
                    items = appItems
                )
            )
            isInactive = false
        }
        if (profile.reviewsCount > 0 && profile.lastReviews != null) {
            items.add(
                ReviewsItem(
                    id = id.incrementAndGet(),
                    count = profile.reviewsCount,
                    items = profile.lastReviews.map { entity ->
                        ReviewItem(
                            id = id.incrementAndGet(),
                            appId = entity.file.appId,
                            rateId = entity.rating.rateId,
                            icon = entity.file.icon,
                            title = entity.file.title,
                            version = entity.file.verName,
                            rating = entity.rating.score.toFloat(),
                            text = entity.rating.text,
                            time = TimeUnit.SECONDS.toMillis(entity.rating.time),
                        )
                    }
                )
            )
            isInactive = false
        }
        val downloadsCount = profile.downloadsCount ?: 0
        if (downloadsCount > 0 || !downloads.isNullOrEmpty()) {
            if (!downloadsTitle.isNullOrEmpty() && !downloadsSubtitle.isNullOrEmpty()) {
                items.add(
                    LocalShelfItem(
                        id = id.incrementAndGet(),
                        type = LocalShelfItem.TYPE_DOWNLOADS,
                        title = downloadsTitle,
                        subtitle = downloadsSubtitle,
                        apps = downloads.orEmpty().map { it.toLocalAppEntry() },
                        isLocal = false,
                    )
                )
            } else {
                items.add(
                    DownloadsItem(
                        id = id.incrementAndGet(),
                        count = downloadsCount,
                    )
                )
            }
            isInactive = false
        }
        if (profile.favoritesCount > 0 || !favorites.isNullOrEmpty()) {
            if (!favoritesTitle.isNullOrEmpty() && !favoritesSubtitle.isNullOrEmpty()) {
                items.add(
                    LocalShelfItem(
                        id = id.incrementAndGet(),
                        type = LocalShelfItem.TYPE_FAVORITES,
                        title = favoritesTitle,
                        subtitle = favoritesSubtitle,
                        apps = favorites.orEmpty().map { it.toLocalAppEntry() },
                        isLocal = false,
                    )
                )
            } else {
                items.add(
                    FavoritesItem(
                        id = id.incrementAndGet(),
                        count = profile.favoritesCount,
                    )
                )
            }
            isInactive = false
        }
        if (isInactive) {
            items.add(
                PlaceholderItem(id = id.incrementAndGet())
            )
        }
        return items
    }

    override fun unauthorizedProfile(): List<Item> {
        return listOf(
            UnauthorizedItem(id = 1)
        )
    }

    override fun unauthorizedProfile(
        downloadsTitle: String,
        downloadsSubtitle: String,
        downloads: List<LocalAppEntry>,
        favoritesTitle: String,
        favoritesSubtitle: String,
        favorites: List<LocalAppEntry>,
    ): List<Item> {
        return listOf(
            UnauthorizedItem(id = 1),
            LocalShelfItem(
                id = 2,
                type = LocalShelfItem.TYPE_DOWNLOADS,
                title = downloadsTitle,
                subtitle = downloadsSubtitle,
                apps = downloads,
            ),
            LocalShelfItem(
                id = 3,
                type = LocalShelfItem.TYPE_FAVORITES,
                title = favoritesTitle,
                subtitle = favoritesSubtitle,
                apps = favorites,
            ),
        )
    }

    private fun AppEntity.toLocalAppEntry() = LocalAppEntry(
        appId = appId,
        icon = icon,
        title = title,
        rating = rating,
        downloads = downloads,
        version = verName,
        size = size,
        timestamp = time,
        ref = ref,
    )

    override fun convertApps(uploads: List<AppEntity>?): List<AppItem> {
        return uploads.orEmpty().map { entity ->
            AppItem(
                id = id.incrementAndGet(),
                appId = entity.appId,
                ref = entity.ref,
                icon = entity.icon,
                title = entity.title,
                rating = entity.rating
            )
        }
    }

}
