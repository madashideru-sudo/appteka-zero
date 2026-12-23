package com.tomclaw.appsend.screen.search

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.tomclaw.appsend.R
import com.tomclaw.appsend.appComponent
import com.tomclaw.appsend.core.StoreApi
import com.tomclaw.appsend.core.content.ContentFlag
import com.tomclaw.appsend.screen.search.di.SearchModule
import com.tomclaw.appsend.screen.store.BlockedTagsDialog
import com.tomclaw.appsend.screen.store.StorePreferencesProvider
import com.tomclaw.appsend.screen.store.applyDynamicSwitchColors
import com.tomclaw.appsend.util.SchedulersFactory
import com.tomclaw.appsend.util.ZipParcelable
import com.tomclaw.appsend.util.adapter.AdapterPresenter
import com.tomclaw.appsend.util.adapter.ItemBinder
import com.tomclaw.appsend.util.adapter.SimpleRecyclerAdapter
import com.tomclaw.appsend.util.getParcelableCompat
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.kotlin.plusAssign
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import javax.inject.Inject

class SearchActivity : AppCompatActivity(), SearchPresenter.SearchRouter {

    @Inject
    lateinit var presenter: SearchPresenter

    @Inject
    lateinit var adapterPresenter: AdapterPresenter

    @Inject
    lateinit var binder: ItemBinder

    @Inject
    lateinit var storeApi: StoreApi

    @Inject
    lateinit var locale: Locale

    @Inject
    lateinit var schedulers: SchedulersFactory

    @Inject
    lateinit var preferences: StorePreferencesProvider

    private val filterDisposables = CompositeDisposable()

    private val initialTags: List<String> by lazy {
        intent.getStringArrayListExtra(EXTRA_TAGS).orEmpty()
    }

    private lateinit var searchView: SearchViewImpl

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (searchView.hideKeyboard()) return
            presenter.onBackPressed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val presenterState = savedInstanceState
            ?.getParcelableCompat(KEY_PRESENTER_STATE, ZipParcelable::class.java)
            ?.restore<Bundle>()
        appComponent
            .searchComponent(
                SearchModule(
                    context = this,
                    initialTags = initialTags,
                    state = presenterState
                )
            )
            .inject(activity = this)

        setContentView(R.layout.activity_search)

        onBackPressedDispatcher.addCallback(backCallback)

        setupToolbar()

        val adapter = SimpleRecyclerAdapter(adapterPresenter, binder)
        searchView = SearchViewImpl(this, window.decorView, preferences, adapter, presenter)

        presenter.attachView(searchView)
    }

    private fun setupToolbar() {
        val toolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.apply {
            setDisplayShowHomeEnabled(true)
            setDisplayHomeAsUpEnabled(true)
            setDisplayShowTitleEnabled(false)
        }
    }

    override fun onStart() {
        super.onStart()
        presenter.attachRouter(this)
    }

    override fun onStop() {
        presenter.detachRouter()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (initialTags.isEmpty()) {
            searchView.requestQueryFocus()
        }
    }

    override fun onDestroy() {
        filterDisposables.clear()
        presenter.detachView()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(KEY_PRESENTER_STATE, ZipParcelable(presenter.saveState()))
    }

    override fun setBackCallbackEnabled(enabled: Boolean) {
        backCallback.isEnabled = enabled
    }

    override fun leaveScreen() {
        finish()
    }

    override fun openBlockTagDialog(tag: String) {
        BlockedTagsDialog.showToggleTagDialog(this, preferences, tag) { blocked, normalizedTag ->
            presenter.onBlockedTagToggled(normalizedTag, blocked)
        }
    }

    override fun openContentFilterScreen() {
        val dialog = BottomSheetDialog(this)
        val sheet = View.inflate(this, R.layout.bottom_sheet_content_filter, null)
        val progress: ProgressBar = sheet.findViewById(R.id.content_filter_progress)
        val message: TextView = sheet.findViewById(R.id.content_filter_message)
        val container: LinearLayout = sheet.findViewById(R.id.content_filter_switches)
        val cancelBtn: MaterialButton = sheet.findViewById(R.id.button_cancel)
        val applyBtn: MaterialButton = sheet.findViewById(R.id.button_apply)
        val hidden = mutableSetOf<String>()

        cancelBtn.setOnClickListener { dialog.dismiss() }
        dialog.setContentView(sheet)
        dialog.show()

        val catalogSingle = storeApi.getContentFlags(locale.language).map { it.result.flags }
        val savedSingle = storeApi.getProfile(userId = null)
            .map { response ->
                val remote = response.result.profile.contentFilter.orEmpty().toSet()
                preferences.setLocalContentFilter(remote)
                remote to false
            }
            .onErrorReturn { preferences.getLocalContentFilter() to true }

        filterDisposables += Single.zip(catalogSingle, savedSingle) { catalog: List<ContentFlag>, savedPair: Pair<Set<String>, Boolean> ->
            Triple(catalog, savedPair.first, savedPair.second)
        }
            .subscribeOn(schedulers.io())
            .observeOn(schedulers.mainThread())
            .subscribe(
                { (catalog, saved, isLocal) ->
                    progress.isVisible = false
                    hidden.clear()
                    hidden.addAll(saved)
                    if (catalog.isEmpty()) {
                        message.isVisible = true
                        message.setText(R.string.pref_summary_content_nothing_hidden)
                        return@subscribe
                    }
                    if (isLocal) {
                        message.isVisible = true
                        message.setText(R.string.content_filter_local_hint)
                    } else {
                        message.isVisible = false
                    }
                    container.isVisible = true
                    applyBtn.isEnabled = true
                    val minHeight = (48 * resources.displayMetrics.density).toInt()
                    for (flag in catalog) {
                        val sw = MaterialSwitch(container.context).apply {
                            text = flag.name
                            this.minimumHeight = minHeight
                            isChecked = flag.code !in hidden
                        }
                        applyDynamicSwitchColors(container, sw)
                        sw.setOnCheckedChangeListener { _, isShown ->
                            if (isShown) hidden.remove(flag.code) else hidden.add(flag.code)
                        }
                        container.addView(sw)
                    }
                    applyBtn.setOnClickListener {
                        applyBtn.isEnabled = false
                        preferences.setLocalContentFilter(hidden.toSet())
                        val body = hidden.joinToString(",").toRequestBody("text/plain".toMediaType())
                        filterDisposables += storeApi.updateProfile(null, null, null, body)
                            .map { response ->
                                response.result.profile.contentFilter.orEmpty().toSet()
                                    .also { preferences.setLocalContentFilter(it) }
                            }
                            .onErrorReturnItem(hidden.toSet())
                            .subscribeOn(schedulers.io())
                            .observeOn(schedulers.mainThread())
                            .subscribe(
                                {
                                    dialog.dismiss()
                                    presenter.invalidateSearch()
                                },
                                {
                                    dialog.dismiss()
                                    presenter.invalidateSearch()
                                }
                            )
                    }
                },
                {
                    progress.isVisible = false
                    message.isVisible = true
                    message.setText(R.string.pref_content_filter_failed)
                }
            )
    }

    override fun openAppScreen(appId: String, title: String) {
        val intent = com.tomclaw.appsend.screen.details.createDetailsActivityIntent(
            context = this,
            appId = appId,
            label = title,
            moderation = false,
            finishOnly = true
        )
        startActivity(intent)
    }

}

fun createSearchActivityIntent(context: Context, tags: List<String> = emptyList()): Intent =
    Intent(context, SearchActivity::class.java)
        .apply {
            if (tags.isNotEmpty()) {
                putStringArrayListExtra(EXTRA_TAGS, ArrayList(tags))
            }
        }

private const val EXTRA_TAGS = "tags"
private const val KEY_PRESENTER_STATE = "presenter_state"
