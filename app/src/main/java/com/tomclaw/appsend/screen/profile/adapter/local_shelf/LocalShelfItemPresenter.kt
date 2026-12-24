package com.tomclaw.appsend.screen.profile.adapter.local_shelf

import com.tomclaw.appsend.screen.profile.adapter.ItemListener
import com.tomclaw.appsend.util.adapter.ItemPresenter

class LocalShelfItemPresenter(
    private val listener: ItemListener,
) : ItemPresenter<LocalShelfItemView, LocalShelfItem> {

    override fun bindView(view: LocalShelfItemView, item: LocalShelfItem, position: Int) {
        view.bindShelf(item.title, item.subtitle, item.apps)
        view.setOnHeaderClickListener {
            when (item.type) {
                LocalShelfItem.TYPE_DOWNLOADS -> {
                    if (item.isLocal) listener.onLocalDownloadsClick()
                    else listener.onDownloadsClick()
                }
                LocalShelfItem.TYPE_FAVORITES -> {
                    if (item.isLocal) listener.onLocalFavoritesClick()
                    else listener.onFavoritesClick()
                }
            }
        }
        view.setOnAppClickListener { entry ->
            listener.onAppClick(entry.appId, entry.title, entry.ref)
        }
    }
}
