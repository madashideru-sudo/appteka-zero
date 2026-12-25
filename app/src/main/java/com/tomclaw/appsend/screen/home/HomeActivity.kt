package com.tomclaw.appsend.screen.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import com.google.android.material.appbar.AppBarLayout
import com.tomclaw.appsend.appComponent
import com.tomclaw.appsend.R
import com.tomclaw.appsend.screen.about.createAboutActivityIntent
import com.tomclaw.appsend.screen.bdui.createBduiScreenActivityIntent
import com.tomclaw.appsend.screen.create_chat.createCreateChatActivityIntent
import com.tomclaw.appsend.screen.details.createDetailsActivityIntent
import com.tomclaw.appsend.screen.distro.createDistroActivityIntent
import com.tomclaw.appsend.screen.feed.createFeedActivityIntent
import com.tomclaw.appsend.screen.feed.createFeedFragment
import com.tomclaw.appsend.screen.home.di.HomeModule
import com.tomclaw.appsend.screen.installed.createInstalledActivityIntent
import com.tomclaw.appsend.screen.post.createPostActivityIntent
import com.tomclaw.appsend.screen.profile.createProfileFragment
import com.tomclaw.appsend.screen.search.createSearchActivityIntent
import com.tomclaw.appsend.screen.settings.createSettingsActivityIntent
import com.tomclaw.appsend.screen.store.createStoreFragment
import com.tomclaw.appsend.screen.topics.createTopicsFragment
import com.tomclaw.appsend.screen.upload.createUploadActivityIntent
import javax.inject.Inject
import kotlin.system.exitProcess

class HomeActivity : AppCompatActivity(), HomePresenter.HomeRouter {

    @Inject
    lateinit var presenter: HomePresenter

    private lateinit var homeView: HomeView
    private val handler: Handler = Handler(Looper.getMainLooper())
    private var pendingFragmentRunnable: Runnable? = null
    private var activeTabTag: String? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            presenter.onBackPressed()
        }
    }

    private val postLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                invalidateFragment(result.data)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        val presenterState = savedInstanceState?.getBundle(KEY_PRESENTER_STATE)
        appComponent
            .homeComponent(HomeModule(context = this, startAction = intent.action, presenterState))
            .inject(activity = this)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.home_activity)

        activeTabTag = savedInstanceState?.getString(KEY_ACTIVE_TAB_TAG)
            ?: supportFragmentManager.fragments.firstOrNull { it.id == R.id.frame && !it.isHidden }?.tag

        onBackPressedDispatcher.addCallback(backCallback)

        homeView = HomeViewImpl(this, window.decorView)

        presenter.attachView(homeView)

    }

    override fun showStoreFragment() {
        switchFragment(INDEX_STORE) { createStoreFragment() }
    }

    override fun showFeedFragment() {
        switchFragment(INDEX_FEED) { createFeedFragment() }
    }

    override fun showTopicsFragment() {
        switchFragment(INDEX_DISCUSS) { createTopicsFragment() }
    }

    override fun showProfileFragment() {
        switchFragment(INDEX_PROFILE) { createProfileFragment() }
    }

    fun invalidateFragment(data: Intent?) {
        val pendingRunnable = Runnable {
            val fragment = currentFragment() as? HomeFragment
            fragment?.handleEvent(data)
        }
        handler.post(pendingRunnable)
    }

    override fun openUploadScreen() {
        val intent = createUploadActivityIntent(context = this, pkg = null, apk = null, info = null)
        startActivity(intent)
    }

    override fun openPostScreen() {
        val intent = createPostActivityIntent(context = this)
        postLauncher.launch(intent)
    }

    override fun openCreateChatScreen() {
        val intent = createCreateChatActivityIntent(this)
        startActivity(intent)
    }

    override fun openSearchScreen() {
        val intent = createSearchActivityIntent(this)
        startActivity(intent)
    }

    override fun openFeedScreen() {
        val intent = createFeedActivityIntent(this, userId = 0)
        startActivity(intent)
    }

    override fun openInstalledScreen() {
        val intent = createInstalledActivityIntent(this)
        startActivity(intent)
    }

    override fun openDistroScreen() {
        val intent = createDistroActivityIntent(this)
        startActivity(intent)
    }

    override fun openSettingsScreen() {
        val intent = createSettingsActivityIntent(this)
        startActivity(intent)
    }

    override fun openAboutScreen() {
        val intent = createAboutActivityIntent(this)
        startActivity(intent)
    }

    private fun currentFragment(): Fragment? {
        return activeTabTag?.let { supportFragmentManager.findFragmentByTag(it) }
            ?: supportFragmentManager.fragments.firstOrNull { it.id == R.id.frame && !it.isHidden }
    }

    private fun switchFragment(index: Int, creator: () -> Fragment) {
        val tag = "fragment$index"
        val current = supportFragmentManager.findFragmentByTag(tag)
        // Returning from another screen re-binds the current tab, and so
        // does every status load. Re-running the transaction for the
        // already visible tab is unnecessary work.
        if (activeTabTag == tag && current != null && current.isAdded && !current.isHidden) {
            return
        }

        pendingFragmentRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!isFinishing && !supportFragmentManager.isStateSaved) {
                val transaction = supportFragmentManager
                    .beginTransaction()
                    .setCustomAnimations(0, 0)
                for (existing in supportFragmentManager.fragments) {
                    if (existing.id == R.id.frame && existing.tag != tag && !existing.isHidden) {
                        transaction.hide(existing)
                        transaction.setMaxLifecycle(existing, Lifecycle.State.STARTED)
                    }
                }
                val target = supportFragmentManager.findFragmentByTag(tag)
                if (target == null) {
                    val created = creator()
                    transaction.add(R.id.frame, created, tag)
                    transaction.setMaxLifecycle(created, Lifecycle.State.RESUMED)
                } else {
                    transaction.show(target)
                    transaction.setMaxLifecycle(target, Lifecycle.State.RESUMED)
                }
                activeTabTag = tag
                transaction.runOnCommit {
                    if (!isFinishing) {
                        updateAppBarLiftTarget(supportFragmentManager.findFragmentByTag(tag))
                        refreshBackCallback()
                    }
                }
                transaction.commitAllowingStateLoss()
            }
        }
        pendingFragmentRunnable = runnable
        handler.post(runnable)
    }

    /**
     * The tabs share one app bar, so bind lift-on-scroll to the active
     * tab's recycler instead of a hidden fragment's view, and match its
     * current scroll position immediately.
     */
    private fun updateAppBarLiftTarget(fragment: Fragment?) {
        val appBar = findViewById<AppBarLayout>(R.id.app_bar_layout)
        val recycler = fragment?.view?.findViewById<android.view.View>(R.id.recycler)
        appBar.setLiftOnScrollTargetView(recycler)
        appBar.setLifted(recycler?.canScrollVertically(-1) == true)
    }

    override fun onStart() {
        super.onStart()
        presenter.attachRouter(this)
    }

    override fun onStop() {
        pendingFragmentRunnable?.let { handler.removeCallbacks(it) }
        pendingFragmentRunnable = null
        presenter.detachRouter()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        presenter.onResume()
    }

    override fun onDestroy() {
        presenter.detachView()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(KEY_PRESENTER_STATE, presenter.saveState())
        outState.putString(KEY_ACTIVE_TAB_TAG, activeTabTag)
    }

    override fun openAppScreen(appId: String, title: String) {
        val intent = createDetailsActivityIntent(
            context = this,
            appId = appId,
            label = title,
            moderation = false,
            finishOnly = true
        )
        startActivity(intent)
    }

    override fun openShareUrlDialog(text: String) {
        val intent = Intent().apply {
            setAction(Intent.ACTION_SEND)
            putExtra(Intent.EXTRA_TEXT, text)
            setType("text/plain")
        }
        val chooser = Intent.createChooser(intent, resources.getText(R.string.send_url_to))
        startActivity(chooser)
    }

    override fun openBduiScreen(url: String, title: String?) {
        val intent = createBduiScreenActivityIntent(this, url, title)
        startActivity(intent)
    }

    override fun setBackCallbackEnabled(enabled: Boolean) {
        backCallback.isEnabled = enabled
    }

    override fun canCurrentFragmentHandleBack(): Boolean {
        val fragment = currentFragment() as? HomeFragment
        return fragment?.canHandleBack() == true
    }

    override fun handleCurrentFragmentBack(): Boolean {
        val fragment = currentFragment() as? HomeFragment
        val handled = fragment?.onBackPressed() == true
        refreshBackCallback()
        return handled
    }

    fun refreshBackCallback() {
        val currentTab = currentFragment()?.tag
        backCallback.isEnabled = currentTab != "fragment$INDEX_STORE" || canCurrentFragmentHandleBack()
    }

    override fun leaveScreen() {
        finish()
    }

    override fun exitApp() {
        exitProcess(0)
    }

    override fun onTabReselected() {
        val fragment = currentFragment() as? HomeFragment
        fragment?.onReselect()
    }

}

fun createHomeActivityIntent(
    context: Context,
): Intent = Intent(context, HomeActivity::class.java)

private const val KEY_PRESENTER_STATE = "presenter_state"
private const val KEY_ACTIVE_TAB_TAG = "active_tab_tag"
private const val INDEX_STORE = 0
private const val INDEX_FEED = 1
private const val INDEX_DISCUSS = 2
private const val INDEX_PROFILE = 3
