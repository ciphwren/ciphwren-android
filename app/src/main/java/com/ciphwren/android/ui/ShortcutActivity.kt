/*
 * Copyright © 2026 Ciphwren contributors.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.ui

import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.ciphwren.android.App
import com.ciphwren.android.R
import com.ciphwren.android.syncadapter.requestSync
import com.ciphwren.android.ui.etebase.InvitationsActivity
import com.ciphwren.android.ui.setup.LoginActivity

/**
 * Target of the static launcher shortcuts (res/xml/shortcuts.xml). Shows no UI of its own:
 * it either does its work and finishes, or forwards to the right screen.
 */
class ShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accounts = AccountManager.get(this).getAccountsByType(App.accountType)

        when (intent.action) {
            ACTION_SYNC_NOW ->
                if (accounts.isEmpty())
                    startActivity(Intent(this, LoginActivity::class.java))
                else {
                    for (account in accounts)
                        requestSync(applicationContext, account)
                    Toast.makeText(applicationContext, R.string.shortcut_sync_started, Toast.LENGTH_SHORT).show()
                }
            ACTION_INVITATIONS ->
                startActivity(
                        if (accounts.size == 1)
                            InvitationsActivity.newIntent(this, accounts[0])
                        else
                            Intent(this, AccountsActivity::class.java))
        }
        finish()
    }

    companion object {
        const val ACTION_SYNC_NOW = "com.ciphwren.android.action.SHORTCUT_SYNC_NOW"
        const val ACTION_INVITATIONS = "com.ciphwren.android.action.SHORTCUT_INVITATIONS"
    }
}
