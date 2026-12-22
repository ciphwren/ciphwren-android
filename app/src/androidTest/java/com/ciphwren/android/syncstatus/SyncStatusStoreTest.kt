/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ciphwren.android.model.CollectionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncStatusStoreTest {

    private val accountA = "sync-status-test-a"
    private val accountB = "sync-status-test-b"

    /** The accounts that exist for the store. */
    private val accounts = mutableSetOf(accountA, accountB)

    // own file, so the app's records stay untouched
    private val store = SyncStatusStore(InstrumentationRegistry.getInstrumentation().targetContext, "sync_status_test") { it in accounts }

    @After
    fun removeTestAccounts() {
        store.retainAccounts(emptyList())
    }

    @Test
    fun failureAfterSuccessKeepsLastSuccess() {
        store.recordCompleted(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 12, at = 1000)
        store.recordFailed(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.NETWORK, at = 2000)

        val status = store.collection(accountA, "cal")!!
        assertEquals(2000L, status.lastAttempt)
        assertEquals(1000L, status.lastSuccess)
        assertEquals(SyncResultKind.NETWORK, status.resultKind)
        assertEquals(1, status.consecutiveFailures)
        assertEquals(12L, status.itemCount)
        assertEquals(CollectionType.CALENDAR, status.type)
    }

    @Test
    fun accountsAreSeparate() {
        store.recordCompleted(accountA, "book", CollectionType.ADDRESS_BOOK, SyncResultKind.SUCCESS, 5, at = 1000)
        store.recordFailed(accountB, "book", CollectionType.ADDRESS_BOOK, SyncResultKind.AUTHENTICATION_FAILED, at = 2000)

        assertEquals(SyncResultKind.SUCCESS, store.collection(accountA, "book")!!.resultKind)
        assertEquals(SyncResultKind.AUTHENTICATION_FAILED, store.collection(accountB, "book")!!.resultKind)
        assertEquals(listOf("book"), store.account(accountA).collections.map { it.collectionUid })
        assertNull(store.account(accountB).lastSuccess)
    }

    @Test
    fun failureOfTypeOnlyMarksCollectionsNotSyncedSince() {
        store.recordCompleted(accountA, "old", CollectionType.TASKS, SyncResultKind.SUCCESS, 1, at = 1000)
        store.recordCompleted(accountA, "new", CollectionType.TASKS, SyncResultKind.SUCCESS, 1, at = 3000)
        store.recordCompleted(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 1, at = 1000)

        store.recordFailedOfType(accountA, CollectionType.TASKS, SyncResultKind.NETWORK, startedAt = 2000, at = 4000)

        assertEquals(SyncResultKind.NETWORK, store.collection(accountA, "old")!!.resultKind)
        assertEquals(SyncResultKind.SUCCESS, store.collection(accountA, "new")!!.resultKind)
        assertEquals(SyncResultKind.SUCCESS, store.collection(accountA, "cal")!!.resultKind)
    }

    @Test
    fun removingTheAccountRemovesItsRecords() {
        store.recordCompleted(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 3)
        store.recordCompleted(accountB, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 3)

        store.removeAccount(accountA)

        assertTrue(store.account(accountA).collections.isEmpty())
        assertEquals(1, store.account(accountB).collections.size)
    }

    @Test
    fun syncEndingAfterAccountRemovalLeavesNoRecord() {
        store.recordCompleted(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 3)

        accounts.remove(accountA)
        store.removeAccount(accountA)
        store.recordFailed(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.NETWORK)

        assertTrue(store.account(accountA).collections.isEmpty())
    }

    @Test
    fun retainingAccountsRemovesTheOthers() {
        store.recordCompleted(accountA, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 3)
        store.recordCompleted(accountB, "cal", CollectionType.CALENDAR, SyncResultKind.SUCCESS, 3)

        store.retainAccounts(listOf(accountB))

        assertNull(store.collection(accountA, "cal"))
        assertEquals(3L, store.collection(accountB, "cal")!!.itemCount)
    }
}
