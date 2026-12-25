package com.tomclaw.appsend.screen.profile.adapter.local_shelf

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tomclaw.appsend.R
import com.tomclaw.appsend.core.LocalAppEntry
import com.tomclaw.appsend.util.adapter.BaseItemViewHolder
import com.tomclaw.appsend.util.adapter.ItemView
import com.tomclaw.imageloader.util.fetch
import java.util.Locale

interface LocalShelfItemView : ItemView {
    fun bindShelf(title: String, subtitle: String, apps: List<LocalAppEntry>)
    fun setOnHeaderClickListener(listener: (() -> Unit)?)
    fun setOnAppClickListener(listener: ((LocalAppEntry) -> Unit)?)
}

class LocalShelfItemViewHolder(view: View) : BaseItemViewHolder(view), LocalShelfItemView {

    private val header: View = view.findViewById(R.id.shelf_header)
    private val titleView: TextView = view.findViewById(R.id.shelf_title)
    private val subtitleView: TextView = view.findViewById(R.id.shelf_subtitle)
    private val recycler: RecyclerView = view.findViewById(R.id.shelf_recycler)

    private var headerClickListener: (() -> Unit)? = null
    private var appClickListener: ((LocalAppEntry) -> Unit)? = null

    private val appsAdapter = LocalShelfAppsAdapter { entry ->
        appClickListener?.invoke(entry)
    }

    init {
        header.setOnClickListener { headerClickListener?.invoke() }
        recycler.layoutManager = LinearLayoutManager(view.context, RecyclerView.HORIZONTAL, false)
        recycler.itemAnimator = null
        recycler.adapter = appsAdapter
    }

    override fun bindShelf(title: String, subtitle: String, apps: List<LocalAppEntry>) {
        titleView.text = title
        subtitleView.text = subtitle
        recycler.isVisible = apps.isNotEmpty()
        appsAdapter.submit(apps)
    }

    override fun setOnHeaderClickListener(listener: (() -> Unit)?) {
        headerClickListener = listener
    }

    override fun setOnAppClickListener(listener: ((LocalAppEntry) -> Unit)?) {
        appClickListener = listener
    }

    override fun onUnbind() {
        headerClickListener = null
        appClickListener = null
    }
}

private class LocalShelfAppsAdapter(
    private val onAppClick: (LocalAppEntry) -> Unit,
) : RecyclerView.Adapter<LocalShelfAppsAdapter.AppViewHolder>() {

    private val items = mutableListOf<LocalAppEntry>()

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long {
        val entry = items[position]
        val key = entry.ref?.takeIf { it.isNotEmpty() } ?: entry.appId
        return key.hashCode().toLong() and 0xFFFFFFFFL
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(newItems: List<LocalAppEntry>) {
        if (items == newItems) return
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.local_shelf_app_item, parent, false)
        return AppViewHolder(v)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(items[position], onAppClick)
    }

    class AppViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.app_icon)
        private val name: TextView = view.findViewById(R.id.app_name)
        private val ratingContainer: View = view.findViewById(R.id.rating_container)
        private val rating: TextView = view.findViewById(R.id.app_rating)

        private var boundIconUrl: String? = null

        fun bind(entry: LocalAppEntry, onClick: (LocalAppEntry) -> Unit) {
            val iconUrl = entry.icon.orEmpty()
            if (iconUrl != boundIconUrl) {
                boundIconUrl = iconUrl
                icon.fetch(iconUrl) {
                    centerCrop()
                    placeholder(R.drawable.app_placeholder)
                    onLoading { imageView ->
                        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                        imageView.setImageResource(R.drawable.app_placeholder)
                    }
                }
            }
            name.text = entry.title
            if (entry.rating > 0f) {
                ratingContainer.isVisible = true
                rating.text = String.format(Locale.getDefault(), "%.1f", entry.rating)
            } else {
                ratingContainer.isVisible = false
            }
            itemView.setOnClickListener { onClick(entry) }
        }
    }
}
