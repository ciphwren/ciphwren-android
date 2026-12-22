/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import com.ciphwren.android.R
import com.ciphwren.android.log.Logger
import com.ciphwren.android.model.CollectionType
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The sync status records of all accounts, kept on the phone only (a private preferences file, one JSON
 * value per account); nothing of it goes to the server. The sync adapters write it, screens read and observe it.
 *
 * Records are written only for existing accounts ([accountExists]), so a sync still running while its account
 * is removed doesn't bring the account's records back.
 */
class SyncStatusStore @VisibleForTesting constructor(
        context: Context,
        prefsName: String,
        private val accountExists: (accountName: String) -> Boolean
) {

    /** Called on the main thread after the records of an account changed or were removed. */
    fun interface Listener {
        fun onSyncStatusChanged(accountName: String)
    }

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<Listener>()

    // SharedPreferences keeps only a weak reference to its listeners
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null)
            listeners.forEach { it.onSyncStatusChanged(key) }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    /* reading */

    /** The records of all collections of [accountName]; empty if none has been synced. */
    fun account(accountName: String): AccountSyncStatus =
            AccountSyncStatus(accountName, read(accountName).values.toList())

    /** The record of one collection; null if it hasn't been synced. */
    fun collection(accountName: String, collectionUid: String): CollectionSyncStatus? =
            read(accountName)[collectionUid]

    /** The records of every account that has some. */
    fun accounts(): List<AccountSyncStatus> = prefs.all.keys.map { account(it) }

    /** The records of [accountName], updated whenever they change while observed. */
    fun observe(accountName: String): LiveData<AccountSyncStatus> = AccountStatusLiveData(accountName)

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    /* writing (by the sync adapters) */

    /** Records a sync of a collection that ran to the end [at], leaving [itemCount] items (null if unknown) in the local collection. */
    fun recordCompleted(accountName: String, collectionUid: String, type: CollectionType, kind: SyncResultKind, itemCount: Long?, at: Long = System.currentTimeMillis()) =
            update(accountName) { records ->
                records[collectionUid] = CollectionSyncStatus.completed(collectionUid, type, at, kind, itemCount)
            }

    /** Records a sync of a collection that stopped early [at]. */
    fun recordFailed(accountName: String, collectionUid: String, type: CollectionType, kind: SyncResultKind, at: Long = System.currentTimeMillis()) =
            update(accountName) { records ->
                records[collectionUid] = CollectionSyncStatus.failed(records[collectionUid], collectionUid, type, at, kind)
            }

    /**
     * Records a failed sync for the collections of [type] of [accountName] that haven't been synced since
     * [startedAt]: a sync that failed before or between its collections. Only collections synced before have a
     * record to update.
     */
    fun recordFailedOfType(accountName: String, type: CollectionType, kind: SyncResultKind, startedAt: Long, at: Long = System.currentTimeMillis()) =
            update(accountName) { records ->
                for (record in records.values.filter { it.type == type && it.lastAttempt < startedAt })
                    records[record.collectionUid] = CollectionSyncStatus.failed(record, record.collectionUid, type, at, kind)
            }

    /** Removes the record of a collection that is no longer synced. */
    fun removeCollection(accountName: String, collectionUid: String) =
            update(accountName) { records -> records.remove(collectionUid) }

    /** Removes all records of [accountName]. */
    fun removeAccount(accountName: String) = synchronized(this) {
        prefs.edit { remove(accountName) }
    }

    /** Removes the records of all accounts except [accountNames]. */
    fun retainAccounts(accountNames: Collection<String>) = synchronized(this) {
        val obsolete = prefs.all.keys - accountNames.toSet()
        if (obsolete.isNotEmpty())
            prefs.edit { obsolete.forEach { remove(it) } }
    }

    /* storage */

    private fun update(accountName: String, change: (MutableMap<String, CollectionSyncStatus>) -> Unit) = synchronized(this) {
        if (!accountExists(accountName)) {
            Logger.log.info("Not recording the sync status of $accountName: the account was removed")
            return@synchronized
        }
        val records = read(accountName).toMutableMap()
        change(records)
        val json = JSONObject()
        for (record in records.values)
            json.put(record.collectionUid, record.toJson())
        prefs.edit { putString(accountName, json.toString()) }
    }

    private fun read(accountName: String): Map<String, CollectionSyncStatus> {
        val stored = prefs.getString(accountName, null) ?: return emptyMap()
        return try {
            val json = JSONObject(stored)
            json.keys().asSequence().associateWith { uid -> json.getJSONObject(uid).toRecord(uid) }
        } catch (e: JSONException) {
            Logger.log.warning("Ignoring unreadable sync status of $accountName: $e")
            emptyMap()
        } catch (e: IllegalArgumentException) {
            // unknown collection type
            Logger.log.warning("Ignoring unreadable sync status of $accountName: $e")
            emptyMap()
        }
    }

    private fun CollectionSyncStatus.toJson() = JSONObject().apply {
        put(KEY_TYPE, type.name)
        put(KEY_LAST_ATTEMPT, lastAttempt)
        lastSuccess?.let { put(KEY_LAST_SUCCESS, it) }
        put(KEY_RESULT_KIND, resultKind.name)
        put(KEY_CONSECUTIVE_FAILURES, consecutiveFailures)
        itemCount?.let { put(KEY_ITEM_COUNT, it) }
    }

    private fun JSONObject.toRecord(collectionUid: String) = CollectionSyncStatus(
            collectionUid = collectionUid,
            type = CollectionType.valueOf(getString(KEY_TYPE)),
            lastAttempt = getLong(KEY_LAST_ATTEMPT),
            lastSuccess = if (has(KEY_LAST_SUCCESS)) getLong(KEY_LAST_SUCCESS) else null,
            // a kind removed in a later version reads as OTHER
            resultKind = SyncResultKind.entries.find { it.name == optString(KEY_RESULT_KIND) } ?: SyncResultKind.OTHER,
            consecutiveFailures = getInt(KEY_CONSECUTIVE_FAILURES),
            itemCount = if (has(KEY_ITEM_COUNT)) getLong(KEY_ITEM_COUNT) else null,
    )

    private inner class AccountStatusLiveData(private val accountName: String) : LiveData<AccountSyncStatus>(), Listener {
        override fun onActive() {
            addListener(this)
            value = account(accountName)
        }

        override fun onInactive() {
            removeListener(this)
        }

        override fun onSyncStatusChanged(accountName: String) {
            if (accountName == this.accountName)
                value = account(accountName)
        }
    }

    companion object {
        private const val PREFS_NAME = "sync_status"

        private const val KEY_TYPE = "type"
        private const val KEY_LAST_ATTEMPT = "lastAttempt"
        private const val KEY_LAST_SUCCESS = "lastSuccess"
        private const val KEY_RESULT_KIND = "resultKind"
        private const val KEY_CONSECUTIVE_FAILURES = "consecutiveFailures"
        private const val KEY_ITEM_COUNT = "itemCount"

        @Volatile
        private var instance: SyncStatusStore? = null

        fun getInstance(context: Context): SyncStatusStore =
                instance ?: synchronized(this) {
                    instance ?: create(context.applicationContext).also { instance = it }
                }

        // the app's own account type needs no permission
        @SuppressLint("MissingPermission")
        private fun create(context: Context): SyncStatusStore {
            val accountManager = AccountManager.get(context)
            val accountType = context.getString(R.string.account_type)
            return SyncStatusStore(context, PREFS_NAME) { accountName ->
                accountManager.getAccountsByType(accountType).any { it.name == accountName }
            }
        }
    }
}
