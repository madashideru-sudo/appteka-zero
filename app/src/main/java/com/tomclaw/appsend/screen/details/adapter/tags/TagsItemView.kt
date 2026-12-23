package com.tomclaw.appsend.screen.details.adapter.tags

import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.tomclaw.appsend.R
import com.tomclaw.appsend.screen.store.StorePreferencesProviderImpl
import com.tomclaw.appsend.util.adapter.BaseItemViewHolder
import com.tomclaw.appsend.util.adapter.ItemView

interface TagsItemView : ItemView {

    fun showTags(tags: List<String>)

    fun setOnTagClickListener(listener: ((String) -> Unit)?)

    fun setOnTagLongClickListener(listener: ((String) -> Unit)?)

}

class TagsItemViewHolder(view: View) : BaseItemViewHolder(view), TagsItemView {

    private val chips: ChipGroup = view.findViewById(R.id.tags_chips)
    private val storePreferences = StorePreferencesProviderImpl(view.context)

    private var tagClickListener: ((String) -> Unit)? = null
    private var tagLongClickListener: ((String) -> Unit)? = null

    override fun showTags(tags: List<String>) {
        chips.removeAllViews()
        val blocked = storePreferences.getBlockedTags()
        val inflater = LayoutInflater.from(itemView.context)
        for (tag in tags) {
            val chip = inflater.inflate(R.layout.details_tag_chip, chips, false) as Chip
            chip.text = tag
            chip.setEnsureMinTouchTargetSize(false)
            val isBlocked = tag.replace(Regex("[,\\s]+"), " ").trim().lowercase() in blocked
            if (isBlocked) {
                chip.paintFlags = chip.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                chip.alpha = 0.55f
            } else {
                chip.paintFlags = chip.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                chip.alpha = 1f
            }
            chip.setOnClickListener { tagClickListener?.invoke(tag) }
            chip.setOnLongClickListener {
                tagLongClickListener?.invoke(tag)
                true
            }
            chips.addView(chip)
        }
    }

    override fun setOnTagClickListener(listener: ((String) -> Unit)?) {
        this.tagClickListener = listener
    }

    override fun setOnTagLongClickListener(listener: ((String) -> Unit)?) {
        this.tagLongClickListener = listener
    }

    override fun onUnbind() {
        this.tagClickListener = null
        this.tagLongClickListener = null
    }

}
