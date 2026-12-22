/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import com.ciphwren.android.model.CollectionType

/**
 * The sync status of one collection, kept on the phone only. Times are milliseconds since the epoch.
 *
 * A sync *completes* when it runs to the end, even if it had to discard local changes ([resultKind]
 * [SyncResultKind.CONFLICT]); it *fails* when it stops early.
 */
data class CollectionSyncStatus(
    val collectionUid: String,
    val type: CollectionType,
    /** When the last sync ended. */
    val lastAttempt: Long,
    /** When the last completed sync ended; null if none has completed yet. */
    val lastSuccess: Long?,
    /** How the last sync ended. */
    val resultKind: SyncResultKind,
    /** Syncs in a row that failed; 0 after a completed sync. */
    val consecutiveFailures: Int,
    /** Items in the local collection after the last completed sync; null if none has completed yet or it couldn't be counted. */
    val itemCount: Long?,
) {
    /** Whether the last sync ended with a problem the user should see. */
    val hasProblem: Boolean
        get() = resultKind != SyncResultKind.SUCCESS

    companion object {
        /** The status after a sync that completed [at] with [itemCount] items (null if they couldn't be counted). */
        fun completed(collectionUid: String, type: CollectionType, at: Long, kind: SyncResultKind, itemCount: Long?) =
                CollectionSyncStatus(collectionUid, type, lastAttempt = at, lastSuccess = at, resultKind = kind,
                        consecutiveFailures = 0, itemCount = itemCount)

        /** The status after a sync of [previous] (null if never synced) that failed [at]. */
        fun failed(previous: CollectionSyncStatus?, collectionUid: String, type: CollectionType, at: Long, kind: SyncResultKind) =
                CollectionSyncStatus(collectionUid, type, lastAttempt = at, lastSuccess = previous?.lastSuccess, resultKind = kind,
                        consecutiveFailures = (previous?.consecutiveFailures ?: 0) + 1, itemCount = previous?.itemCount)
    }
}

/** The sync status of all collections of one account that have been synced at least once. */
data class AccountSyncStatus(
    val accountName: String,
    val collections: List<CollectionSyncStatus>,
) {
    /** When the newest completed sync of any collection ended; null if none has completed. */
    val lastSuccess: Long?
        get() = collections.mapNotNull { it.lastSuccess }.maxOrNull()

    /** When the newest sync of any collection ended; null if none has been synced. */
    val lastAttempt: Long?
        get() = collections.maxOfOrNull { it.lastAttempt }

    /** The collection whose last sync ended with a problem most recently; null if all last syncs went fine. */
    val latestProblem: CollectionSyncStatus?
        get() = collections.filter { it.hasProblem }.maxByOrNull { it.lastAttempt }

    fun collection(collectionUid: String): CollectionSyncStatus? = collections.find { it.collectionUid == collectionUid }

    fun ofType(type: CollectionType): List<CollectionSyncStatus> = collections.filter { it.type == type }

    /**
     * The items per type in the collections [collectionUids] (those the account has now), from the counts of
     * their last completed syncs. Types without any counted collection are left out.
     */
    fun itemTotals(collectionUids: Set<String>): Map<CollectionType, Long> =
            collections.filter { it.collectionUid in collectionUids }
                    .mapNotNull { record -> record.itemCount?.let { record.type to it } }
                    .groupBy({ it.first }, { it.second })
                    .mapValues { (_, counts) -> counts.sum() }
}
