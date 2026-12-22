/*
 * Copyright © 2013 – 2016 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.ui.setup

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.core.content.IntentCompat

import com.ciphwren.android.AccountSettings
import com.ciphwren.android.Constants
import com.ciphwren.android.InvalidAccountException
import com.ciphwren.android.R
import com.ciphwren.android.log.Logger
import com.ciphwren.android.ui.BaseActivity

/**
 * Activity to initially connect to a server and create an account, or to log in to an existing account
 * again ([reauthenticationIntent]).
 */
class LoginActivity : BaseActivity() {


    public override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        padContentForSystemBars()

        val account = IntentCompat.getParcelableExtra(intent, EXTRA_ACCOUNT, Account::class.java)
        if (account != null)
            setTitle(R.string.login_again_title)

        if (savedInstanceState == null) {
            // first call, add fragment
            val fragment =
                    if (account == null)
                        LoginCredentialsFragment()
                    else
                        try {
                            val settings = AccountSettings(this, account)
                            LoginCredentialsFragment.reauthenticate(account, settings.username(), settings.uri)
                        } catch (e: InvalidAccountException) {
                            Logger.log.warning("Can't log in to $account again: the account was removed")
                            finish()
                            return
                        }
            supportFragmentManager.beginTransaction()
                    .replace(android.R.id.content, fragment)
                    .commit()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.activity_login, menu)
        return true
    }

    fun showHelp(item: MenuItem) {
        startActivity(Intent(Intent.ACTION_VIEW, Constants.faqUri))
    }

    companion object {
        private const val EXTRA_ACCOUNT = "account"

        /**
         * Logs in to the existing [account] again, as the same user on the same server, and stores the new
         * session: for when the server no longer accepts the old one (password changed, session expired).
         */
        fun reauthenticationIntent(context: Context, account: Account): Intent =
                Intent(context, LoginActivity::class.java).putExtra(EXTRA_ACCOUNT, account)
    }
}
