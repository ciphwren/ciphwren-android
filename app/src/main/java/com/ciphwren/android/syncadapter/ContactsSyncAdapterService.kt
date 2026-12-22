/*
 * Copyright © 2013 – 2015 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */
package com.ciphwren.android.syncadapter

import android.accounts.Account
import android.content.*
import android.os.Bundle
import at.bitfire.vcard4android.ContactsStorageException
import com.ciphwren.android.AccountSettings
import com.ciphwren.android.Constants
import com.ciphwren.android.InvalidAccountException
import com.ciphwren.android.R
import com.ciphwren.android.log.Logger
import com.ciphwren.android.model.CollectionType
import com.ciphwren.android.resource.LocalAddressBook
import com.ciphwren.android.syncstatus.SyncResultKind
import com.ciphwren.android.syncstatus.SyncStatusStore
import java.util.logging.Level

class ContactsSyncAdapterService : SyncAdapterService() {

    override fun syncAdapter(): AbstractThreadedSyncAdapter {
        return ContactsSyncAdapter(this)
    }


    private class ContactsSyncAdapter(context: Context) : SyncAdapterService.SyncAdapter(context) {
        override val collectionType = CollectionType.ADDRESS_BOOK

        /** [account] is the account of one address book: its main account is the Ciphwren account. */
        override fun mainAccount(account: Account): Account? =
                try {
                    LocalAddressBook(context, account, null).mainAccount
                } catch (e: IllegalStateException) {
                    Logger.log.log(Level.WARNING, "Address book $account has no main account", e)
                    null
                }

        /** [account] is the account of one address book, so this records the failure for its collection. */
        override fun recordSyncFailure(account: Account, kind: SyncResultKind, startedAt: Long) {
            try {
                val addressBook = LocalAddressBook(context, account, null)
                val store = SyncStatusStore.getInstance(context)
                val mainAccountName = addressBook.mainAccount.name
                val record = store.collection(mainAccountName, addressBook.url)
                if (record == null || record.lastAttempt < startedAt)
                    store.recordFailed(mainAccountName, addressBook.url, CollectionType.ADDRESS_BOOK, kind)
            } catch (e: IllegalStateException) {
                // address book account without main account or URL
                Logger.log.log(Level.WARNING, "Couldn't record the sync status of address book $account", e)
            }
        }

        override fun onPerformSyncDo(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, syncResult: SyncResult) {
            val addressBook = LocalAddressBook(context, account, provider)

            val settings: AccountSettings
            try {
                settings = AccountSettings(context, addressBook.mainAccount)
            } catch (e: InvalidAccountException) {
                Logger.log.info("Skipping sync due to invalid account.")
                Logger.log.info(e.localizedMessage)
                return
            } catch (e: ContactsStorageException) {
                Logger.log.info("Skipping sync due to invalid account.")
                Logger.log.info(e.localizedMessage)
                return
            }

            if (!checkAccountSupported(addressBook.mainAccount, settings))
                return
            if (!extras.containsKey(ContentResolver.SYNC_EXTRAS_MANUAL) && !checkSyncConditions(settings))
                return

            Logger.log.info("Synchronizing address book: " + addressBook.url)
            Logger.log.info("Taking settings from: " + addressBook.mainAccount)

            ContactsSyncManager(context, account, settings, extras, authority, provider, syncResult, addressBook).use {
                it.performSync()
            }

            Logger.log.info("Contacts sync complete")
        }
    }

}
