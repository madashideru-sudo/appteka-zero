package com.tomclaw.appsend.screen.profile.adapter.unauthorized

import android.view.View
import android.widget.TextView
import com.tomclaw.appsend.util.adapter.BaseItemViewHolder
import com.tomclaw.appsend.util.adapter.ItemView
import com.tomclaw.appsend.R

interface UnauthorizedItemView : ItemView {

    fun setOnLoginButtonClickListener(listener: (() -> Unit)?)

}

class UnauthorizedItemViewHolder(view: View) : BaseItemViewHolder(view), UnauthorizedItemView {

    private val loginButton: TextView = view.findViewById(R.id.login_button)

    private var loginButtonClickListener: (() -> Unit)? = null

    private val loginCard: View? = view.findViewById(R.id.login_card)

    init {
        loginButton.setOnClickListener { loginButtonClickListener?.invoke() }
        loginCard?.setOnClickListener { loginButtonClickListener?.invoke() }
    }

    override fun setOnLoginButtonClickListener(listener: (() -> Unit)?) {
        this.loginButtonClickListener = listener
    }

    override fun onUnbind() {
        this.loginButtonClickListener = null
    }

}
