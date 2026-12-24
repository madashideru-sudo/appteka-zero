package com.tomclaw.appsend.screen.about

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.tomclaw.appsend.appComponent
import com.tomclaw.appsend.R
import com.tomclaw.appsend.screen.about.di.AboutModule
import javax.inject.Inject
import androidx.core.net.toUri

class AboutActivity : AppCompatActivity(), AboutPresenter.AboutRouter {

    @Inject
    lateinit var presenter: AboutPresenter

    override fun onCreate(savedInstanceState: Bundle?) {
        val presenterState = savedInstanceState?.getBundle(KEY_PRESENTER_STATE)
        appComponent
            .aboutComponent(AboutModule(context = this, presenterState))
            .inject(activity = this)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.about_activity)

        val view = AboutViewImpl(window.decorView)

        presenter.attachView(view)

    }

    override fun onStart() {
        super.onStart()
        presenter.attachRouter(this)
    }

    override fun onStop() {
        presenter.detachRouter()
        super.onStop()
    }

    override fun onDestroy() {
        presenter.detachView()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(KEY_PRESENTER_STATE, presenter.saveState())
    }

    override fun openSourceCodeLink() {
        openUrl(url = "https://github.com/madashideru-sudo/appteka-zero")
    }

    override fun openTelegramGroupLink() {
        openUrl(url = getString(R.string.telegram_group_url))
    }

    override fun openLegalInfoLink() {
        openUrl(url = getString(R.string.legal_info_url))
    }

    override fun leaveScreen() {
        finish()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (ignored: Throwable) {
        }
    }

}

fun createAboutActivityIntent(
    context: Context,
): Intent = Intent(context, AboutActivity::class.java)

private const val KEY_PRESENTER_STATE = "presenter_state"
