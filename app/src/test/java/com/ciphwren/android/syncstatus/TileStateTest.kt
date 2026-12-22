/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import com.ciphwren.android.model.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TileStateTest {

    private fun completed(uid: String, at: Long) =
            CollectionSyncStatus.completed(uid, CollectionType.CALENDAR, at, SyncResultKind.SUCCESS, 1)

    @Test
    fun noAccount() {
        assertEquals(TileState(TileState.Kind.NO_ACCOUNT, null), TileState.of(emptyList(), syncing = false))
    }

    @Test
    fun neverSynced() {
        val state = TileState.of(listOf(AccountSyncStatus("a", emptyList())), syncing = false)
        assertEquals(TileState(TileState.Kind.NEVER_SYNCED, null), state)
        assertFalse(state.active)
    }

    @Test
    fun successShowsNewestAcrossAccounts() {
        val accounts = listOf(
                AccountSyncStatus("a", listOf(completed("1", 100), completed("2", 300))),
                AccountSyncStatus("b", listOf(completed("3", 200))))
        assertEquals(TileState(TileState.Kind.SYNCED, 300), TileState.of(accounts, syncing = false))
    }

    @Test
    fun oneFailureAmongSeveralAccounts() {
        val failed = CollectionSyncStatus.failed(completed("3", 50), "3", CollectionType.TASKS, 400, SyncResultKind.NETWORK)
        val accounts = listOf(
                AccountSyncStatus("a", listOf(completed("1", 100))),
                AccountSyncStatus("b", listOf(completed("2", 300), failed)),
                AccountSyncStatus("c", emptyList()))
        assertEquals(TileState(TileState.Kind.PROBLEM, 300), TileState.of(accounts, syncing = false))
    }

    @Test
    fun syncingWinsOverProblem() {
        val failed = CollectionSyncStatus.failed(null, "1", CollectionType.CALENDAR, 400, SyncResultKind.SERVER_TEMPORARY)
        val state = TileState.of(listOf(AccountSyncStatus("a", listOf(failed))), syncing = true)
        assertEquals(TileState(TileState.Kind.SYNCING, null), state)
        assertTrue(state.active)
    }
}
