package com.tomclaw.appsend.screen.store

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.tomclaw.appsend.R

object BlockedTagsDialog {

    fun showManageDialog(
        context: Context,
        preferences: StorePreferencesProvider,
        onChanged: ((Set<String>) -> Unit)? = null,
    ) {
        val density = context.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val gap = (12 * density).toInt()
        val primaryColor = MaterialColors.getColor(
            context,
            androidx.appcompat.R.attr.colorPrimary,
            0,
        )

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, gap / 2)
        }

        val hint = TextView(context).apply {
            setText(R.string.blocked_tags_hint)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
        }
        root.addView(hint)

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = gap }
        }

        val input = EditText(context).apply {
            setHint(R.string.blocked_tags_input_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addButton = MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.blocked_tags_add)
            if (primaryColor != 0) {
                setTextColor(primaryColor)
            }
        }
        inputRow.addView(input)
        inputRow.addView(addButton)
        root.addView(inputRow)

        val emptyText = TextView(context).apply {
            setText(R.string.blocked_tags_empty)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, gap, 0, gap / 2)
        }
        root.addView(emptyText)

        val chipGroup = ChipGroup(context).apply {
            chipSpacingHorizontal = (8 * density).toInt()
            chipSpacingVertical = (4 * density).toInt()
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = gap / 2 }
            addView(chipGroup)
        }
        root.addView(scroll)

        fun render() {
            val current = preferences.getBlockedTags().sorted()
            chipGroup.removeAllViews()
            emptyText.isVisible = current.isEmpty()
            scroll.isVisible = current.isNotEmpty()
            for (tag in current) {
                val chip = Chip(context).apply {
                    text = tag
                    isCloseIconVisible = true
                    setEnsureMinTouchTargetSize(false)
                    setOnCloseIconClickListener {
                        preferences.removeBlockedTag(tag)
                        onChanged?.invoke(preferences.getBlockedTags())
                        render()
                    }
                }
                chipGroup.addView(chip)
            }
        }

        addButton.setOnClickListener {
            val normalized = normalizeBlockedTag(input.text?.toString().orEmpty())
            if (normalized.isNotEmpty()) {
                preferences.addBlockedTag(normalized)
                input.setText("")
                onChanged?.invoke(preferences.getBlockedTags())
                render()
            }
        }

        render()

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.pref_title_blocked_tags)
            .setView(root)
            .setNeutralButton(R.string.blocked_tags_clear) { _, _ ->
                if (preferences.getBlockedTags().isNotEmpty()) {
                    preferences.setBlockedTags(emptySet())
                    onChanged?.invoke(emptySet())
                }
            }
            .setPositiveButton(R.string.ok, null)
            .show()

        if (primaryColor != 0) {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(primaryColor)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(primaryColor)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(primaryColor)
        }
    }

    fun showToggleTagDialog(
        context: Context,
        preferences: StorePreferencesProvider,
        rawTag: String,
        onChanged: ((blocked: Boolean, tag: String) -> Unit)? = null,
    ) {
        val tag = normalizeBlockedTag(rawTag)
        if (tag.isEmpty()) return
        val currentlyBlocked = preferences.isTagBlocked(tag)
        val titleRes = if (currentlyBlocked) R.string.tag_unblock_title else R.string.tag_block_title
        val msgRes = if (currentlyBlocked) R.string.tag_unblock_message else R.string.tag_block_message
        val actionRes = if (currentlyBlocked) R.string.tag_unblock_action else R.string.tag_block_action
        val primaryColor = MaterialColors.getColor(
            context,
            androidx.appcompat.R.attr.colorPrimary,
            0,
        )

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(titleRes, tag))
            .setMessage(context.getString(msgRes, tag))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(actionRes) { _, _ ->
                if (currentlyBlocked) {
                    preferences.removeBlockedTag(tag)
                } else {
                    preferences.addBlockedTag(tag)
                }
                onChanged?.invoke(!currentlyBlocked, tag)
            }
            .show()

        if (primaryColor != 0) {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(primaryColor)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(primaryColor)
        }
    }

}

fun applyDynamicSwitchColors(source: View, sw: MaterialSwitch) {
    val colorPrimary = MaterialColors.getColor(source, androidx.appcompat.R.attr.colorPrimary, 0)
    if (colorPrimary == 0) return
    val colorOnPrimary = MaterialColors.getColor(source, com.google.android.material.R.attr.colorOnPrimary, 0)
    val colorOnSurface = MaterialColors.getColor(source, com.google.android.material.R.attr.colorOnSurface, 0)
    val colorSurface = MaterialColors.getColor(source, com.google.android.material.R.attr.colorSurface, 0)
    val colorSurfaceHighest = MaterialColors.getColor(
        source,
        com.google.android.material.R.attr.colorSurfaceContainerHighest,
        colorSurface,
    )
    val colorOutline = MaterialColors.getColor(source, com.google.android.material.R.attr.colorOutline, colorOnSurface)

    val trackStates = arrayOf(
        intArrayOf(android.R.attr.state_enabled, android.R.attr.state_checked),
        intArrayOf(android.R.attr.state_enabled, -android.R.attr.state_checked),
        intArrayOf(-android.R.attr.state_enabled, android.R.attr.state_checked),
        intArrayOf(-android.R.attr.state_enabled, -android.R.attr.state_checked),
    )
    sw.trackTintList = ColorStateList(
        trackStates,
        intArrayOf(
            colorPrimary,
            colorSurfaceHighest,
            ColorUtils.setAlphaComponent(colorOnSurface, 31),
            ColorUtils.setAlphaComponent(colorSurfaceHighest, 31),
        ),
    )
    sw.trackDecorationTintList = ColorStateList(
        trackStates,
        intArrayOf(
            colorPrimary,
            colorOutline,
            ColorUtils.setAlphaComponent(colorOnSurface, 31),
            ColorUtils.setAlphaComponent(colorOnSurface, 31),
        ),
    )
    sw.thumbTintList = ColorStateList(
        trackStates,
        intArrayOf(
            colorOnPrimary,
            colorOutline,
            colorSurface,
            ColorUtils.setAlphaComponent(colorOnSurface, 97),
        ),
    )
}
