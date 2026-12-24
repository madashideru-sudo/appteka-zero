package com.tomclaw.appsend.screen.profile.adapter.local_shelf

import com.tomclaw.appsend.core.LocalAppEntry
import com.tomclaw.appsend.util.adapter.Item

data class LocalShelfItem(
    override val id: Long,
    val type: Int,
    val title: String,
    val subtitle: String,
    val apps: List<LocalAppEntry>,
    val isLocal: Boolean = true,
) : Item {
    companion object {
        const val TYPE_DOWNLOADS = 1
        const val TYPE_FAVORITES = 2
    }
}
