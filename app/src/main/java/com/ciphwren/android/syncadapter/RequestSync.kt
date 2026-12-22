package com.ciphwren.android.syncadapter

import android.accounts.Account
import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.provider.CalendarContract
import com.ciphwren.android.App
import com.ciphwren.android.utils.TaskProviderHandling


/** The authorities an account of this app syncs: address books, calendars and, if installed, tasks. */
fun syncAuthorities(context: Context): List<String> = listOfNotNull(
        App.addressBooksAuthority,
        CalendarContract.AUTHORITY,
        TaskProviderHandling.getWantedTaskSyncProvider(context)?.authority
)

/** Whether a sync of any of [accounts] is running right now. */
fun isSyncActive(context: Context, accounts: Array<Account>): Boolean {
    val authorities = syncAuthorities(context)
    return accounts.any { account -> authorities.any { ContentResolver.isSyncActive(account, it) } }
}

fun requestSync(context: Context, account: Account?) {
    for (authority in syncAuthorities(context)) {
        val extras = Bundle()
        extras.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)        // manual sync
        extras.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)     // run immediately (don't queue)
        ContentResolver.requestSync(account, authority, extras)
    }
}