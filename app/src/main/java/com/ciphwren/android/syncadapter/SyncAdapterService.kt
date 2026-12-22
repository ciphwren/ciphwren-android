/*
 * Copyright © 2013 – 2016 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.syncadapter

import android.accounts.Account
import android.app.PendingIntent
import android.app.Service
import android.content.*
import android.database.sqlite.SQLiteException
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import at.bitfire.ical4android.CalendarStorageException
import at.bitfire.vcard4android.ContactsStorageException
import com.etebase.client.EtebaseException
import com.etebase.client.FetchOptions
import com.ciphwren.android.*
import com.ciphwren.android.Constants.COLLECTION_TYPES
import com.ciphwren.android.log.Logger
import com.ciphwren.android.model.CollectionType
import com.ciphwren.android.syncstatus.SyncResultKind
import com.ciphwren.android.syncstatus.SyncStatusStore
import com.ciphwren.android.syncstatus.logLevel
import com.ciphwren.android.ui.AccountActivity
import com.ciphwren.android.utils.NotificationUtils
import java.lang.Math.abs
import java.util.*
import java.util.logging.Level

abstract class SyncAdapterService : Service() {

    protected abstract fun syncAdapter(): AbstractThreadedSyncAdapter

    override fun onBind(intent: Intent): IBinder? {
        return syncAdapter().syncAdapterBinder
    }

    abstract class SyncAdapter(context: Context) : AbstractThreadedSyncAdapter(context, false) {
        /** The type of the collections this adapter syncs. */
        protected abstract val collectionType: CollectionType

        abstract fun onPerformSyncDo(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, syncResult: SyncResult)

        /** The Ciphwren account a sync of [account] (the sync adapter's account) belongs to; null if it can't be found. */
        protected open fun mainAccount(account: Account): Account? = account

        /**
         * Records [kind] in the sync status of the collections this sync of [account] (the sync adapter's
         * account) covers but hasn't synced since [startedAt]: for failures before or between collection syncs,
         * which record their own outcome. By default these are the collections of [collectionType] of [account].
         */
        protected open fun recordSyncFailure(account: Account, kind: SyncResultKind, startedAt: Long) {
            SyncStatusStore.getInstance(context).recordFailedOfType(account.name, collectionType, kind, startedAt)
        }

        /**
         * Logs, records and notifies a sync of [account] that failed as [kind] with [error] (null if the
         * framework reported it without one) before or between collection syncs.
         */
        private fun onSyncFailed(account: Account, authority: String, kind: SyncResultKind, error: Throwable?, startedAt: Long) {
            Logger.log.log(kind.logLevel, "$authority sync of $account failed: $kind", error)
            recordSyncFailure(account, kind, startedAt)

            val mainAccount = mainAccount(account) ?: return
            // the collections just marked failed; none if the account has never been synced
            val failures = SyncStatusStore.getInstance(context).account(mainAccount.name).ofType(collectionType)
                    .filter { it.resultKind == kind }
                    .maxOfOrNull { it.consecutiveFailures } ?: 1
            SyncProblemNotification(context, mainAccount, collectionType)
                    .showFailure(kind, failures, error, authority, R.string.sync_phase_journals)
        }

        override fun onPerformSync(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, syncResult: SyncResult) {
            Logger.log.log(Level.INFO, "$authority sync of $account has been initiated.", extras.keySet().toTypedArray())
            val startedAt = System.currentTimeMillis()

            // required for dav4android (ServiceLoader)
            Thread.currentThread().contextClassLoader = context.classLoader

            try {
                // Android can start a second sync of the same account and authority while one runs (e.g.
                // just after an address book is made): run them one after the other, as two at once
                // both add the items they download
                synchronized(syncLock(account, authority)) {
                    onPerformSyncDo(account, extras, authority, provider, syncResult)
                }
            } catch (e: SecurityException) {
                // Shouldn't be needed - not sure why it doesn't fail
                Logger.log.log(Level.WARNING, "Security exception during $authority sync of $account", e)
                onSecurityException(account, extras, authority, syncResult)
                return
            } catch (e: EtebaseException.TemporaryServerException) {
                syncResult.stats.numIoExceptions++
                syncResult.delayUntil = Constants.DEFAULT_RETRY_DELAY
                onSyncFailed(account, authority, SyncResultKind.of(e), e, startedAt)
                return
            } catch (e: EtebaseException.Connection) {
                syncResult.stats.numIoExceptions++
                syncResult.delayUntil = Constants.DEFAULT_RETRY_DELAY
                onSyncFailed(account, authority, SyncResultKind.of(e), e, startedAt)
                return
            } catch (e: Exception) {
                // couldn't prepare the local collections
                if (e is ContactsStorageException || e is CalendarStorageException || e is SQLiteException)
                    syncResult.databaseError = true
                onSyncFailed(account, authority, SyncResultKind.of(e), e, startedAt)
                return
            } catch (e: OutOfMemoryError) {
                onSyncFailed(account, authority, SyncResultKind.of(e), e, startedAt)
                return
            }

            // the collection syncs recorded their outcome: the notification goes once none of them has a problem
            mainAccount(account)?.let { SyncProblemNotification(context, it, collectionType).cancelIfSolved() }
        }

        override fun onSecurityException(account: Account, extras: Bundle, authority: String, syncResult: SyncResult) {
            Logger.log.log(Level.WARNING, "Security exception when opening content provider for $authority")
            syncResult.databaseError = true
            onSyncFailed(account, authority, SyncResultKind.PERMISSION_MISSING, null, System.currentTimeMillis())
        }

        /**
         * EteSync 1.0 accounts can't be synchronized anymore: notifies the user that the account
         * has to be removed and added again with an Etebase server.
         *
         * @return whether the account can be synchronized
         */
        protected fun checkAccountSupported(account: Account, settings: AccountSettings): Boolean {
            if (!settings.isEteSync1Account)
                return true

            Logger.log.warning("Not syncing ${account.name}: EteSync 1.0 accounts aren't supported anymore")
            val intent = Intent(context, AccountActivity::class.java)
            intent.putExtra(AccountActivity.EXTRA_ACCOUNT, account)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            val text = context.getString(R.string.sync_error_etesync1_unsupported_text)
            val notify = NotificationUtils.newBuilder(context, NotificationUtils.CHANNEL_SYNC_ERRORS)
                    .setSmallIcon(R.drawable.ic_error_light)
                    .setContentTitle(context.getString(R.string.sync_error_etesync1_unsupported, account.name))
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    .setCategory(NotificationCompat.CATEGORY_ERROR)
                    .build()
            NotificationUtils.notifyIfPermitted(context, account.name, Constants.NOTIFICATION_ETESYNC1_UNSUPPORTED, notify)
            return false
        }

        protected fun checkSyncConditions(settings: AccountSettings): Boolean {
            if (settings.syncWifiOnly) {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val capabilities = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                if (capabilities == null) {
                    Logger.log.info("No network available, stopping")
                    return false
                }
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    Logger.log.info("Not on connected WiFi, stopping")
                    return false
                }

                var onlySSID = settings.syncWifiOnlySSID
                if (onlySSID != null) {
                    onlySSID = "\"" + onlySSID + "\""
                    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                    @Suppress("DEPRECATION")    // the replacement (NetworkCapabilities.transportInfo) requires API 29
                    val info = wifi.connectionInfo
                    if (info == null || onlySSID != info.ssid) {
                        Logger.log.info("Connected to wrong WiFi network (" + info!!.ssid + ", required: " + onlySSID + "), ignoring")
                        return false
                    }
                }
            }
            return true
        }

        inner class RefreshCollections internal constructor(private val account: Account, private val serviceType: CollectionType) {
            private val context: Context

            init {
                context = getContext()
            }

            @Throws(InvalidAccountException::class)
            internal fun run() {
                Logger.log.info("Refreshing " + serviceType + " collections of service #" + serviceType.toString())

                val settings = AccountSettings(context, account)
                val etebaseLocalCache = EtebaseLocalCache.getInstance(context, account.name)
                synchronized(etebaseLocalCache) {
                    val cacheAge = 5 * 1000 // 5 seconds - it's just a hack for burst fetching
                    val now = System.currentTimeMillis()
                    val lastCollectionsFetch = collectionLastFetchMap[account.name] ?: 0

                    if (abs(now - lastCollectionsFetch) <= cacheAge) {
                        return@synchronized
                    }

                    // close even when the fetch fails, or the certificate service binding leaks
                    HttpClient.Builder(context).setForeground(false).build().use { httpClient ->
                        EtebaseLocalCache.getEtebase(context, httpClient.okHttpClient, settings).use { etebase ->
                            etebase.collectionManager().use { colMgr ->
                                var stoken = etebaseLocalCache.loadStoken()
                                var done = false
                                while (!done) {
                                    val colList = colMgr.listMulti(COLLECTION_TYPES, FetchOptions(stoken = stoken))
                                    for (col in colList.data) {
                                        // Only the cache keeps the collection
                                        col.use { etebaseLocalCache.collectionSet(colMgr, it) }
                                    }

                                    for (col in colList.removedMemberships) {
                                        etebaseLocalCache.collectionUnset(colMgr, col.uid)
                                    }

                                    stoken = colList.stoken
                                    done = colList.done
                                    if (stoken != null) {
                                        etebaseLocalCache.saveStoken(stoken)
                                    }
                                }
                            }
                        }
                    }
                    collectionLastFetchMap[account.name] = now
                }
            }
        }
    }

    companion object {
        var collectionLastFetchMap = HashMap<String, Long>()

        private val syncLocks = HashMap<Pair<Account, String>, Any>()

        /** The lock that syncs of [account] and [authority] hold while they run. */
        private fun syncLock(account: Account, authority: String) = synchronized(syncLocks) {
            syncLocks.getOrPut(Pair(account, authority)) { Any() }
        }
    }
}
