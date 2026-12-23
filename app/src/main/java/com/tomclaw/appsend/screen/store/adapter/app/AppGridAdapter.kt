package com.tomclaw.appsend.screen.store.adapter.app

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.tomclaw.appsend.R
import com.tomclaw.appsend.core.FileStatus
import com.tomclaw.appsend.screen.store.adapter.ItemListener
import com.tomclaw.imageloader.util.fetch
import java.util.Locale

class AppGridAdapter(
    private val listener: ItemListener,
) : RecyclerView.Adapter<AppGridAdapter.ViewHolder>() {

    private val items = mutableListOf<AppItem>()

    init {
        setHasStableIds(true)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitItems(newItems: List<AppItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.store_grid_item, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position], listener)
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.unbind()
        super.onViewRecycled(holder)
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {

        private val icon: ImageView = view.findViewById(R.id.app_icon)
        private val title: TextView = view.findViewById(R.id.app_name)
        private val ratingContainer: View = view.findViewById(R.id.rating_container)
        private val rating: TextView = view.findViewById(R.id.app_rating)
        private val downloads: TextView = view.findViewById(R.id.app_downloads)
        private val progress: View = view.findViewById(R.id.item_progress)

        fun bind(item: AppItem, listener: ItemListener) {
            if (item.hasMore) {
                item.hasMore = false
                item.hasProgress = true
                listener.onLoadMore(item)
            }

            icon.fetch(item.icon.orEmpty()) {
                centerCrop()
                placeholder(R.drawable.app_placeholder)
                onLoading { imageView ->
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                    imageView.setImageResource(R.drawable.app_placeholder)
                }
            }

            title.text = item.title

            val ratingValue = item.rating.takeIf { it > 0f }
            if (ratingValue != null) {
                ratingContainer.isVisible = true
                rating.text = String.format(Locale.getDefault(), "%.1f", ratingValue)
            } else {
                ratingContainer.isVisible = false
            }

            downloads.text = formatGridDownloads(item.downloads)
            progress.isVisible = item.hasProgress

            val clickable = item.status != FileStatus.UNLINKED
            itemView.isClickable = clickable
            itemView.alpha = if (clickable) 1f else 0.55f
            if (clickable) {
                itemView.setOnClickListener { listener.onItemClick(item) }
            } else {
                itemView.setOnClickListener(null)
            }
        }

        fun unbind() {
            itemView.setOnClickListener(null)
        }

    }

}

fun formatGridDownloads(downloads: Int): String {
    return if (downloads >= 10_000) {
        "+${downloads / 1_000}k"
    } else {
        downloads.toString()
    }
}
