package com.ciphwren.android.syncadapter

import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import com.ciphwren.android.App
import com.ciphwren.android.utils.TaskProviderHandling


/** The authorities an account of this app syncs: address books, calendars and, if installed, tasks. */
fun syncAuthorities(context: Context): List<String> = listOfNotNull(
        App.addressBooksAuthority,
        CalendarContract.AUTHORITY,
        TaskProviderHandling.getWantedTaskSyncProvider(context)?.authority
)

/**
 * Whether a sync of any of [accounts] is running right now, including the contacts syncs that run
 * on the address-book accounts (see AddressBooksSyncAdapterService).
 */
fun isSyncActive(context: Context, accounts: Array<Account>): Boolean {
    val authorities = syncAuthorities(context)
    return accounts.any { account -> authorities.any { ContentResolver.isSyncActive(account, it) } } ||
            AccountManager.get(context).getAccountsByType(App.addressBookAccountType)
                    .any { ContentResolver.isSyncActive(it, ContactsContract.AUTHORITY) }
}

fun requestSync(context: Context, account: Account?) {
    for (authority in syncAuthorities(context)) {
        val extras = Bundle()
        extras.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)        // manual sync
        extras.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)     // run immediately (don't queue)
        ContentResolver.requestSync(account, authority, extras)
    }
}