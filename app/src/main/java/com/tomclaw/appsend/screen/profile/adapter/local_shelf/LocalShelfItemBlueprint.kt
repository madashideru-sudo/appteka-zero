package com.tomclaw.appsend.screen.profile.adapter.local_shelf

import com.tomclaw.appsend.R
import com.tomclaw.appsend.util.adapter.Item
import com.tomclaw.appsend.util.adapter.ItemBlueprint
import com.tomclaw.appsend.util.adapter.ItemPresenter
import com.tomclaw.appsend.util.adapter.ViewHolderBuilder

class LocalShelfItemBlueprint(
    override val presenter: ItemPresenter<LocalShelfItemView, LocalShelfItem>,
) : ItemBlueprint<LocalShelfItemView, LocalShelfItem> {

    override val viewHolderProvider = ViewHolderBuilder.ViewHolderProvider(
        layoutId = R.layout.profile_block_local_shelf,
        creator = { _, view -> LocalShelfItemViewHolder(view) }
    )

    override fun isRelevantItem(item: Item): Boolean = item is LocalShelfItem
}
