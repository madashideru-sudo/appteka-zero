package com.tomclaw.appsend.screen.store.adapter.app

import android.annotation.SuppressLint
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
) : RecyclerView.Adapter<StoreCategorySectionsAdapter.SectionViewHolder>() {

    private val sections = mutableListOf<StoreCategorySection>()
    private val viewPool = RecyclerView.RecycledViewPool()

    init {
        setHasStableIds(true)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitSections(newSections: List<StoreCategorySection>) {
        sections.clear()
        sections.addAll(newSections)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = sections.size

    override fun getItemId(position: Int): Long = sections[position].categoryId.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SectionViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.store_category_section, parent, false)
        return SectionViewHolder(view, viewPool, onHeaderClick, onAppClick)
    }

    override fun onBindViewHolder(holder: SectionViewHolder, position: Int) {
        holder.bind(sections[position])
    }

    class SectionViewHolder(
        view: View,
        viewPool: RecyclerView.RecycledViewPool,
        private val onHeaderClick: (Int) -> Unit,
        onAppClick: (AppItem) -> Unit,
    ) : RecyclerView.ViewHolder(view) {

        private val header: View = view.findViewById(R.id.section_header)
        private val title: TextView = view.findViewById(R.id.section_title)
        private val recycler: RecyclerView = view.findViewById(R.id.section_recycler)
        private val appsAdapter = HorizontalAppsAdapter(onAppClick)

        init {
            recycler.layoutManager = LinearLayoutManager(view.context, RecyclerView.HORIZONTAL, false)
            recycler.setRecycledViewPool(viewPool)
            recycler.adapter = appsAdapter
        }

        fun bind(section: StoreCategorySection) {
            title.text = section.title
            header.setOnClickListener { onHeaderClick(section.categoryId) }
            appsAdapter.submit(section.apps)
        }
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
}
