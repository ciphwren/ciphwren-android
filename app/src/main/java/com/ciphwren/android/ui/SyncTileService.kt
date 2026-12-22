/*
 * Copyright © 2026 Ciphwren contributors.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.ui

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.ciphwren.android.App
import com.ciphwren.android.R
import com.ciphwren.android.syncadapter.isSyncActive
import com.ciphwren.android.syncadapter.requestSync
import com.ciphwren.android.syncstatus.SyncStatusStore
import com.ciphwren.android.syncstatus.TileState
import com.ciphwren.android.syncstatus.relativeTime
import com.ciphwren.android.ui.setup.LoginActivity

/**
 * Quick Settings tile: a tap syncs all accounts (or opens the login screen if there is none), the
 * subtitle tells how the last sync went. A long press opens the app (QS_TILE_PREFERENCES on AccountsActivity).
 */
@RequiresApi(Build.VERSION_CODES.N)
class SyncTileService : TileService() {

    private val handler = Handler(Looper.getMainLooper())
    private val update = Runnable { updateTile() }

    private val storeListener = SyncStatusStore.Listener { handler.post(update) }
    private var syncObserverHandle: Any? = null

    override fun onStartListening() {
        super.onStartListening()
        SyncStatusStore.getInstance(this).addListener(storeListener)
        syncObserverHandle = ContentResolver.addStatusChangeListener(ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE) {
            handler.post(update)
        }
        updateTile()
    }

    override fun onStopListening() {
        SyncStatusStore.getInstance(this).removeListener(storeListener)
        syncObserverHandle?.let { ContentResolver.removeStatusChangeListener(it) }
        syncObserverHandle = null
        handler.removeCallbacks(update)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val accounts = AccountManager.get(this).getAccountsByType(App.accountType)
        if (accounts.isEmpty()) {
            openLogin()
            return
        }
        for (account in accounts)
            requestSync(applicationContext, account)
        updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openLogin() {
        val intent = Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        else
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val accounts = AccountManager.get(this).getAccountsByType(App.accountType)
        val store = SyncStatusStore.getInstance(this)
        val state = TileState.of(accounts.map { store.account(it.name) }, isSyncActive(this, accounts))

        val status = when (state.kind) {
            TileState.Kind.NO_ACCOUNT -> getString(R.string.tile_no_account)
            TileState.Kind.SYNCING -> getString(R.string.tile_syncing)
            TileState.Kind.PROBLEM -> getString(R.string.tile_problem)
            TileState.Kind.SYNCED -> getString(R.string.tile_synced, relativeTime(this, state.lastSuccess!!))
            TileState.Kind.NEVER_SYNCED -> getString(R.string.sync_status_never)
        }
        val label = getString(R.string.app_name)

        tile.state = if (state.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = label
            tile.subtitle = status
        } else
            tile.label = status
        tile.contentDescription = getString(R.string.tile_description, label, status)
        tile.updateTile()
    }
}
