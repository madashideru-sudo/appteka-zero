package com.tomclaw.appsend.screen.details.adapter.description

import android.content.res.Resources
import com.tomclaw.appsend.R
import com.tomclaw.appsend.util.formatLocalizedDate
import java.util.Locale

interface DescriptionResourceProvider {

    fun formatFileVersion(versionName: String, versionCode: Int): String

    fun formatDate(value: Long): String

}

class DescriptionResourceProviderImpl(
    val resources: Resources,
    val locale: Locale,
) : DescriptionResourceProvider {

    override fun formatFileVersion(versionName: String, versionCode: Int): String {
        return resources.getString(R.string.app_version_format, versionName, versionCode)
    }

    override fun formatDate(value: Long): String {
        return formatLocalizedDate(resources, value)
    }

}
