/*
 * Copyright © 2013 – 2016 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.ui.setup

import android.content.Intent
import android.os.Bundle
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.EditText
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.fragment.app.replace
import com.ciphwren.android.BuildConfig
import com.ciphwren.android.Constants
import com.ciphwren.android.R
import com.ciphwren.android.ui.etebase.SignupFragment
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

class LoginCredentialsFragment : Fragment() {
    internal lateinit var editUserName: EditText
    internal lateinit var editUrlPassword: TextInputLayout

    internal lateinit var serverSettings: ServerSettings

    internal var initialUsername: String? = null
    internal var initialPassword: String? = null
    internal var initialServer: String? = null


    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val v = inflater.inflate(R.layout.login_credentials_fragment, container, false)

        editUserName = v.findViewById<TextInputEditText>(R.id.user_name)
        editUrlPassword = v.findViewById<TextInputLayout>(R.id.url_password)
        serverSettings = ServerSettings(v)

        if (savedInstanceState == null) {
            editUserName.setText(initialUsername ?: "")
            editUrlPassword.editText?.setText(initialPassword ?: "")
            serverSettings.setInitial(initialServer)
        }

        v.findViewById<View>(R.id.forgot_password).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Constants.forgotPasswordUri))
        }

        val createAccount = v.findViewById<View>(R.id.create_account) as Button
        createAccount.setOnClickListener {
            val customServer = serverSettings.customServer
            if (customServer.isEmpty()) {
                openHostedSignup()
            } else {
                parentFragmentManager.commit {
                    replace(android.R.id.content, SignupFragment.newInstance(editUserName.text.toString(), editUrlPassword.editText?.text.toString(), customServer))
                }
            }
        }

        val login = v.findViewById<View>(R.id.login) as Button
        login.setOnClickListener {
            val credentials = validateLoginData()
            if (credentials != null)
                DetectConfigurationFragment.newInstance(credentials).show(parentFragmentManager, null)
        }

        return v
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        serverSettings.onViewStateRestored(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::serverSettings.isInitialized)
            serverSettings.onSaveInstanceState(outState)
    }

    protected fun validateLoginData(): LoginCredentials? {
        var valid = true

        val userName = editUserName.text.toString()
        if (userName.isEmpty()) {
            editUserName.error = getString(R.string.login_email_address_error)
            valid = false
        } else {
            editUserName.error = null
        }

        val password = editUrlPassword.editText?.text.toString()
        if (password.isEmpty()) {
            editUrlPassword.error = getString(R.string.login_password_required)
            valid = false
        } else {
            editUrlPassword.error = null
        }

        val uri = serverSettings.parse()

        return if (valid && uri != null) LoginCredentials(uri, userName, password) else null
    }

    companion object {
        fun newInstance(initialUsername: String?, initialPassword: String?, initialServer: String?): LoginCredentialsFragment {
            val ret = LoginCredentialsFragment()
            ret.initialUsername = initialUsername
            ret.initialPassword = initialPassword
            ret.initialServer = initialServer
            return ret
        }
    }
}

/**
 * Opens the hosted service's signup page in the browser: its server refuses signups from the app,
 * so the in-app signup form is only for a server set under advanced settings.
 */
internal fun Fragment.openHostedSignup() {
    startActivity(Intent(Intent.ACTION_VIEW, Constants.signupUri))
}

/**
 * The server choice of the login and signup screens (layout `login_server_settings`): the hosted
 * Ciphwren server ([Constants.defaultServerUrl]) unless the user turns on advanced settings and
 * enters a server there.
 */
internal class ServerSettings(v: View) {
    private val showAdvanced: CheckedTextView = v.findViewById(R.id.show_advanced)
    private val advancedLayout: View = v.findViewById(R.id.advanced_layout)
    private val server: EditText = v.findViewById(R.id.server)

    init {
        showAdvanced.setOnClickListener {
            showAdvanced.isChecked = !showAdvanced.isChecked
            (advancedLayout.parent as? ViewGroup)?.let { TransitionManager.beginDelayedTransition(it) }
            updateVisibility()
        }
    }

    /** Fills in [initialServer] (or the debug build's server); advanced settings start open when there's one. */
    fun setInitial(initialServer: String?) {
        val text = initialServer ?: BuildConfig.DEBUG_REMOTE_URL ?: ""
        server.setText(text)
        showAdvanced.isChecked = text.isNotBlank()
        updateVisibility()
    }

    fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_SHOW_ADVANCED, showAdvanced.isChecked)
    }

    fun onViewStateRestored(savedInstanceState: Bundle?) {
        if (savedInstanceState != null)
            showAdvanced.isChecked = savedInstanceState.getBoolean(KEY_SHOW_ADVANCED)
        updateVisibility()
    }

    /** The server set under advanced settings, or "" for the hosted server. */
    val customServer: String
        get() = if (showAdvanced.isChecked) server.text.toString().trim() else ""

    /**
     * Returns the server to use. Sets the field error and returns null when the entered URL is
     * invalid.
     */
    fun parse(): URI? {
        val text = customServer
        if (text.isEmpty()) {
            server.error = null
            return URI(Constants.defaultServerUrl)
        }
        val url = text.toHttpUrlOrNull()
        server.error = if (url == null) server.context.getString(R.string.login_custom_server_error) else null
        return url?.toUri()
    }

    private fun updateVisibility() {
        advancedLayout.visibility = if (showAdvanced.isChecked) View.VISIBLE else View.GONE
    }

    private companion object {
        const val KEY_SHOW_ADVANCED = "show_advanced_server"
    }
}
