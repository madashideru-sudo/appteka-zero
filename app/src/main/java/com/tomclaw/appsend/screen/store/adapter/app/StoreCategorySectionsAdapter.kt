package com.tomclaw.appsend.screen.store.adapter.app

import android.annotation.SuppressLint
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tomclaw.appsend.R
import com.tomclaw.appsend.core.FileStatus
import com.tomclaw.imageloader.util.fetch

data class StoreCategorySection(
    val categoryId: Int,
    val title: String,
    val apps: List<AppItem>,
)

class StoreCategorySectionsAdapter(
    private val onHeaderClick: (Int) -> Unit,
    private val onAppClick: (AppItem) -> Unit,
    private val onLoadMore: (Int) -> Unit = {},
) : RecyclerView.Adapter<StoreCategorySectionsAdapter.SectionViewHolder>() {

    private val sections = mutableListOf<StoreCategorySection>()
    private val viewPool = RecyclerView.RecycledViewPool()
    private val scrollStates = HashMap<Int, Parcelable?>()

    init {
        setHasStableIds(true)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitSections(newSections: List<StoreCategorySection>) {
        if (sections.isEmpty()) {
            sections.addAll(newSections)
            notifyDataSetChanged()
            return
        }
        val samePrefix = newSections.size >= sections.size &&
            sections.indices.all { i -> sections[i].categoryId == newSections[i].categoryId }
        if (samePrefix) {
            val oldSize = sections.size
            for (i in 0 until oldSize) {
                val oldItem = sections[i]
                val newItem = newSections[i]
                sections[i] = newItem
                if (oldItem.apps.size != newItem.apps.size || !sameIds(oldItem.apps, newItem.apps)) {
                    notifyItemChanged(i, PAYLOAD_APPS)
                } else if (oldItem.title != newItem.title) {
                    notifyItemChanged(i)
                }
            }
            if (newSections.size > oldSize) {
                sections.addAll(newSections.subList(oldSize, newSections.size))
                notifyItemRangeInserted(oldSize, newSections.size - oldSize)
            }
            return
        }
        sections.clear()
        sections.addAll(newSections)
        val activeIds = newSections.mapTo(mutableSetOf()) { it.categoryId }
        scrollStates.keys.retainAll(activeIds)
        notifyDataSetChanged()
    }

    private fun sameIds(a: List<AppItem>, b: List<AppItem>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (a[i].id != b[i].id) return false
        }
        return true
    }

    override fun getItemCount(): Int = sections.size

    override fun getItemId(position: Int): Long = sections[position].categoryId.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SectionViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.store_category_section, parent, false)
        return SectionViewHolder(view, viewPool, onHeaderClick, onAppClick, onLoadMore)
    }

    override fun onBindViewHolder(holder: SectionViewHolder, position: Int) {
        val section = sections[position]
        holder.bind(section, scrollStates.remove(section.categoryId))
    }

    override fun onBindViewHolder(
        holder: SectionViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.contains(PAYLOAD_APPS)) {
            holder.updateApps(sections[position].apps)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onViewRecycled(holder: SectionViewHolder) {
        val categoryId = holder.currentCategoryId
        if (categoryId >= 0) {
            scrollStates[categoryId] = holder.saveScrollState()
        }
        super.onViewRecycled(holder)
    }

    class SectionViewHolder(
        view: View,
        viewPool: RecyclerView.RecycledViewPool,
        private val onHeaderClick: (Int) -> Unit,
        onAppClick: (AppItem) -> Unit,
        private val onLoadMore: (Int) -> Unit,
    ) : RecyclerView.ViewHolder(view) {

        private val header: View = view.findViewById(R.id.section_header)
        private val title: TextView = view.findViewById(R.id.section_title)
        private val recycler: RecyclerView = view.findViewById(R.id.section_recycler)
        private val layoutManager = LinearLayoutManager(view.context, RecyclerView.HORIZONTAL, false)
        private val appsAdapter = HorizontalAppsAdapter(onAppClick)
        var currentCategoryId: Int = -1
            private set

        init {
            recycler.layoutManager = layoutManager
            recycler.itemAnimator = null
            recycler.setRecycledViewPool(viewPool)
            recycler.adapter = appsAdapter
            recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dx <= 0 || currentCategoryId < 0) return
                    val total = layoutManager.itemCount
                    if (total > 0 && layoutManager.findLastVisibleItemPosition() >= total - 2) {
                        onLoadMore(currentCategoryId)
                    }
                }

                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE && currentCategoryId >= 0) {
                        val total = appsAdapter.itemCount
                        if (total > 0 && !recyclerView.canScrollHorizontally(1)) {
                            onLoadMore(currentCategoryId)
                        }
                    }
                }
            })
        }

        fun bind(section: StoreCategorySection, savedState: Parcelable?) {
            val isSameCategory = currentCategoryId == section.categoryId
            currentCategoryId = section.categoryId
            title.text = section.title
            header.setOnClickListener { onHeaderClick(section.categoryId) }
            appsAdapter.submit(section.apps)
            if (!isSameCategory) {
                if (savedState != null) {
                    layoutManager.onRestoreInstanceState(savedState)
                } else {
                    layoutManager.scrollToPosition(0)
                }
            } else if (savedState != null) {
                layoutManager.onRestoreInstanceState(savedState)
            }
        }

        fun updateApps(apps: List<AppItem>) {
            appsAdapter.submit(apps)
        }

        fun saveScrollState(): Parcelable? = layoutManager.onSaveInstanceState()
    }

    private class HorizontalAppsAdapter(
        private val onAppClick: (AppItem) -> Unit,
    ) : RecyclerView.Adapter<HorizontalAppsAdapter.AppViewHolder>() {

        private val items = mutableListOf<AppItem>()

        init {
            setHasStableIds(true)
        }

        @SuppressLint("NotifyDataSetChanged")
        fun submit(newItems: List<AppItem>) {
            if (newItems.size == items.size && items.indices.all { items[it].id == newItems[it].id }) {
                return
            }
            if (newItems.size > items.size && items.indices.all { items[it].id == newItems[it].id }) {
                val start = items.size
                items.addAll(newItems.subList(start, newItems.size))
                notifyItemRangeInserted(start, newItems.size - start)
                return
            }
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun getItemId(position: Int): Long = items[position].id

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.store_horizontal_app_item, parent, false)
            return AppViewHolder(view)
        }

        override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
            holder.bind(items[position], onAppClick)
        }

        class AppViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            private val icon: ImageView = view.findViewById(R.id.app_icon)
            private val name: TextView = view.findViewById(R.id.app_name)

            fun bind(item: AppItem, onAppClick: (AppItem) -> Unit) {
                icon.fetch(item.icon.orEmpty()) {
                    centerCrop()
                    placeholder(R.drawable.app_placeholder)
                    onLoading { imageView ->
                        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                        imageView.setImageResource(R.drawable.app_placeholder)
                    }
                }
                name.text = item.title
                val clickable = item.status != FileStatus.UNLINKED
                itemView.isClickable = clickable
                itemView.alpha = if (clickable) 1f else 0.55f
                if (clickable) {
                    itemView.setOnClickListener { onAppClick(item) }
                } else {
                    itemView.setOnClickListener(null)
                }
            }
        }
    }

    private companion object {
        const val PAYLOAD_APPS = "apps"
    }
}
