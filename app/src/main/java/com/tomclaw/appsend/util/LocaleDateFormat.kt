package com.tomclaw.appsend.util

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.core.os.ConfigurationCompat
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import com.tomclaw.appsend.R
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

fun createLocalizedDateFormat(resources: Resources): DateFormat {
    val pattern = resources.getString(R.string.store_last_update_date_pattern)
    return SimpleDateFormat(pattern, Locale.US)
}

fun createLocalizedDateFormat(context: Context, locale: Locale): DateFormat {
    val config = Configuration(context.resources.configuration).apply {
        setLocale(locale)
    }
    val localizedResources = context.createConfigurationContext(config).resources
    return createLocalizedDateFormat(localizedResources)
}

fun formatLocalizedDate(resources: Resources, timeMillis: Long): String {
    val locale = ConfigurationCompat.getLocales(resources.configuration)[0]
        ?: Locale.getDefault()
    val formatted = createLocalizedDateFormat(resources).format(timeMillis)
    return BidiFormatter.getInstance(locale)
        .unicodeWrap(formatted, TextDirectionHeuristicsCompat.LTR)
}
