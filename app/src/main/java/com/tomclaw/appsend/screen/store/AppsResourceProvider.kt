package com.tomclaw.appsend.screen.store

import android.content.res.Resources
import androidx.core.os.ConfigurationCompat
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import com.tomclaw.appsend.R
import com.tomclaw.appsend.util.FileHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

interface AppsResourceProvider {

    fun formatFileSize(size: Long): String

    fun getStatusUpdatableString(): String

    fun getStatusInstalledString(): String

    fun getStatusBlockedString(): String

    fun getStatusPrivateString(): String

    fun getStatusModerationString(): String

    fun formatLastUpdate(timestampSeconds: Long): String

}

class AppsResourceProviderImpl(val resources: Resources) : AppsResourceProvider {

    override fun formatFileSize(size: Long): String {
        return FileHelper.formatBytes(resources, size)
    }

    override fun getStatusUpdatableString(): String {
        return resources.getString(R.string.store_app_update)
    }

    override fun getStatusInstalledString(): String {
        return resources.getString(R.string.store_app_installed)
    }

    override fun getStatusBlockedString(): String {
        return resources.getString(R.string.status_unlinked)
    }

    override fun getStatusPrivateString(): String {
        return resources.getString(R.string.status_private)
    }

    override fun getStatusModerationString(): String {
        return resources.getString(R.string.status_on_moderation)
    }

    override fun formatLastUpdate(timestampSeconds: Long): String {
        val locale = ConfigurationCompat.getLocales(resources.configuration)[0]
            ?: Locale.getDefault()
        val pattern = resources.getString(R.string.store_last_update_date_pattern)
        val date = SimpleDateFormat(pattern, Locale.US).format(
            Date(TimeUnit.SECONDS.toMillis(timestampSeconds))
        )
        val wrappedDate = BidiFormatter.getInstance(locale)
            .unicodeWrap(date, TextDirectionHeuristicsCompat.LTR)
        return resources.getString(R.string.store_last_update, wrappedDate)
    }

}
