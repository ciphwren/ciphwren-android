/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import com.ciphwren.android.model.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncStatusTest {

    private fun completed(uid: String, at: Long, kind: SyncResultKind = SyncResultKind.SUCCESS, count: Long = 3) =
            CollectionSyncStatus.completed(uid, CollectionType.CALENDAR, at, kind, count)

    @Test
    fun failureKeepsLastSuccessAndCount() {
        val failed = CollectionSyncStatus.failed(completed("a", 100), "a", CollectionType.CALENDAR, 200, SyncResultKind.NETWORK)
        assertEquals(200L, failed.lastAttempt)
        assertEquals(100L, failed.lastSuccess)
        assertEquals(3L, failed.itemCount)
        assertEquals(SyncResultKind.NETWORK, failed.resultKind)
        assertEquals(1, failed.consecutiveFailures)
    }

    @Test
    fun failuresCountUntilACompletedSync() {
        var status = CollectionSyncStatus.failed(null, "a", CollectionType.TASKS, 100, SyncResultKind.NETWORK)
        status = CollectionSyncStatus.failed(status, "a", CollectionType.TASKS, 200, SyncResultKind.SERVER_TEMPORARY)
        assertEquals(2, status.consecutiveFailures)
        assertNull(status.lastSuccess)
        assertNull(status.itemCount)

        status = completed("a", 300, SyncResultKind.CONFLICT)
        assertEquals(0, status.consecutiveFailures)
        assertEquals(300L, status.lastSuccess)
    }

    @Test
    fun accountShowsNewestSuccessAndLatestProblem() {
        val account = AccountSyncStatus("user", listOf(
                completed("a", 100),
                completed("b", 300),
                CollectionSyncStatus.failed(completed("c", 50), "c", CollectionType.CALENDAR, 200, SyncResultKind.AUTHENTICATION_FAILED),
                CollectionSyncStatus.failed(null, "d", CollectionType.CALENDAR, 150, SyncResultKind.NETWORK),
        ))
        assertEquals(300L, account.lastSuccess)
        assertEquals(300L, account.lastAttempt)
        assertEquals("c", account.latestProblem?.collectionUid)
    }

    @Test
    fun accountWithoutProblems() {
        val account = AccountSyncStatus("user", listOf(completed("a", 100)))
        assertNull(account.latestProblem)
        assertNull(AccountSyncStatus("user", emptyList()).lastSuccess)
    }

    @Test
    fun totalsCountCurrentCollectionsByType() {
        val account = AccountSyncStatus("user", listOf(
                CollectionSyncStatus.completed("book", CollectionType.ADDRESS_BOOK, 100, SyncResultKind.SUCCESS, 10),
                completed("work", 100, count = 4),
                // a failed sync keeps the count of the sync before
                CollectionSyncStatus.failed(completed("home", 100, count = 5), "home", CollectionType.CALENDAR, 200, SyncResultKind.NETWORK),
                // never completed: no count
                CollectionSyncStatus.failed(null, "list", CollectionType.TASKS, 200, SyncResultKind.NETWORK),
                // no longer in the account
                completed("gone", 100, count = 100),
        ))
        assertEquals(
                mapOf(CollectionType.ADDRESS_BOOK to 10L, CollectionType.CALENDAR to 9L),
                account.itemTotals(setOf("book", "work", "home", "list")))
    }
}
