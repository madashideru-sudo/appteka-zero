package com.tomclaw.appsend.screen.profile

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tomclaw.appsend.R
import com.tomclaw.appsend.core.LocalAppEntry
import com.tomclaw.appsend.core.LocalProfileStore
import com.tomclaw.appsend.screen.details.createDetailsActivityIntent
import com.tomclaw.appsend.screen.store.adapter.app.formatGridDownloads
import com.tomclaw.appsend.util.FileHelper
import com.tomclaw.imageloader.util.fetch
import java.util.Locale

class LocalAppListActivity : AppCompatActivity() {

    private lateinit var store: LocalProfileStore
    private lateinit var adapter: LocalAppsAdapter
    private lateinit var emptyText: TextView
    private var listType: Int = TYPE_DOWNLOADS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.local_app_list_activity)

        store = LocalProfileStore(this)
        listType = intent.getIntExtra(EXTRA_LIST_TYPE, TYPE_DOWNLOADS)

        val toolbar: Toolbar = findViewById(R.id.toolbar)
        toolbar.setTitle(
            if (listType == TYPE_FAVORITES) R.string.favorite_apps else R.string.download_history
        )
        toolbar.setNavigationOnClickListener { finish() }
        if (listType == TYPE_DOWNLOADS) {
            val clearItem = toolbar.menu.add(0, MENU_CLEAR, 0, R.string.clear_history)
            clearItem.setIcon(R.drawable.ic_delete)
            clearItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            toolbar.setOnMenuItemClickListener { item ->
                if (item.itemId == MENU_CLEAR) {
                    store.clearDownloads()
                    reload()
                    true
                } else {
                    false
                }
            }
        }

        emptyText = findViewById(R.id.empty_text)
        emptyText.setText(
            if (listType == TYPE_FAVORITES) {
                R.string.local_favorites_empty
            } else {
                R.string.local_downloads_empty
            }
        )

        adapter = LocalAppsAdapter(
            showRemove = listType == TYPE_FAVORITES,
            onClick = { entry ->
                startActivity(
                    createDetailsActivityIntent(
                        context = this,
                        appId = entry.appId,
                        label = entry.title,
                        moderation = false,
                        finishOnly = true
                    )
                )
            },
            onRemove = { entry ->
                store.setFavorite(entry, false)
                reload()
            }
        )

        val recycler: RecyclerView = findViewById(R.id.recycler)
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val entries = if (listType == TYPE_FAVORITES) {
            store.getFavorites()
        } else {
            store.getDownloads()
        }
        adapter.submit(entries)
        emptyText.isVisible = entries.isEmpty()
    }

    companion object {
        const val TYPE_DOWNLOADS = 1
        const val TYPE_FAVORITES = 2
        private const val EXTRA_LIST_TYPE = "list_type"
        private const val MENU_CLEAR = 1001
    }
}

fun createLocalAppListActivityIntent(context: Context, listType: Int): Intent =
    Intent(context, LocalAppListActivity::class.java)
        .putExtra("list_type", listType)

private class LocalAppsAdapter(
    private val showRemove: Boolean,
    private val onClick: (LocalAppEntry) -> Unit,
    private val onRemove: (LocalAppEntry) -> Unit,
) : RecyclerView.Adapter<LocalAppsAdapter.ViewHolder>() {

    private val items = mutableListOf<LocalAppEntry>()

    @SuppressLint("NotifyDataSetChanged")
    fun submit(newItems: List<LocalAppEntry>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.local_app_list_item, parent, false)
        return ViewHolder(v)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position], showRemove, onClick, onRemove)
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.app_icon)
        private val name: TextView = view.findViewById(R.id.app_name)
        private val meta: TextView = view.findViewById(R.id.app_meta)
        private val remove: View = view.findViewById(R.id.remove_button)

        fun bind(
            entry: LocalAppEntry,
            showRemove: Boolean,
            onClick: (LocalAppEntry) -> Unit,
            onRemove: (LocalAppEntry) -> Unit,
        ) {
            icon.fetch(entry.icon.orEmpty()) {
                centerCrop()
                placeholder(R.drawable.app_placeholder)
                onLoading { imageView ->
                    imageView.scaleType = ImageView.ScaleType.CENTER_CROP
                    imageView.setImageResource(R.drawable.app_placeholder)
                }
            }
            name.text = entry.title
            val parts = mutableListOf<String>()
            if (!entry.version.isNullOrEmpty()) parts.add(entry.version)
            if (entry.size > 0L) parts.add(FileHelper.formatBytes(itemView.resources, entry.size))
            if (entry.rating > 0f) parts.add(String.format(Locale.getDefault(), "%.1f ★", entry.rating))
            if (entry.downloads > 0) parts.add(formatGridDownloads(entry.downloads))
            meta.text = parts.joinToString(" • ")
            meta.isVisible = parts.isNotEmpty()
            remove.isVisible = showRemove
            remove.setOnClickListener { onRemove(entry) }
            itemView.setOnClickListener { onClick(entry) }
        }
    }
}
