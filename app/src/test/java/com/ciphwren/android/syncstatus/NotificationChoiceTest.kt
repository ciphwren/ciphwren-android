/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import com.ciphwren.android.syncstatus.NotificationChoice.Companion.RETRY_AFTER_FAILURES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationChoiceTest {

    @Test
    fun successDoesNotNotify() {
        assertNull(NotificationChoice.of(SyncResultKind.SUCCESS, 0))
    }

    @Test
    fun authenticationFailureOffersLoggingInAgainAtOnce() {
        assertEquals(NotificationChoice(SyncResultKind.AUTHENTICATION_FAILED, FixAction.LOG_IN_AGAIN),
                NotificationChoice.of(SyncResultKind.AUTHENTICATION_FAILED, 1))
    }

    @Test
    fun missingPermissionOffersGrantingItAtOnce() {
        assertEquals(NotificationChoice(SyncResultKind.PERMISSION_MISSING, FixAction.GRANT_PERMISSION),
                NotificationChoice.of(SyncResultKind.PERMISSION_MISSING, 1))
    }

    @Test
    fun networkProblemOffersRetryOnlyAfterRepeatedFailures() {
        for (failures in 1 until RETRY_AFTER_FAILURES)
            assertNull("$failures failures", NotificationChoice.of(SyncResultKind.NETWORK, failures))
        assertEquals(NotificationChoice(SyncResultKind.NETWORK, FixAction.RETRY),
                NotificationChoice.of(SyncResultKind.NETWORK, RETRY_AFTER_FAILURES))
        assertEquals(NotificationChoice(SyncResultKind.NETWORK, FixAction.RETRY),
                NotificationChoice.of(SyncResultKind.NETWORK, RETRY_AFTER_FAILURES + 5))
    }

    @Test
    fun temporaryServerProblemOffersRetryOnlyAfterRepeatedFailures() {
        for (failures in 1 until RETRY_AFTER_FAILURES)
            assertNull("$failures failures", NotificationChoice.of(SyncResultKind.SERVER_TEMPORARY, failures))
        assertEquals(NotificationChoice(SyncResultKind.SERVER_TEMPORARY, FixAction.RETRY),
                NotificationChoice.of(SyncResultKind.SERVER_TEMPORARY, RETRY_AFTER_FAILURES))
    }

    @Test
    fun networkProblemNotifiesOnTheThirdFailureInARow() {
        assertNull(NotificationChoice.of(SyncResultKind.NETWORK, 2))
        assertEquals(FixAction.RETRY, NotificationChoice.of(SyncResultKind.NETWORK, 3)?.action)
    }

    @Test
    fun conflictOpensTheDetailsAtOnce() {
        // discarded changes complete the sync, so there are no failures to count
        assertEquals(NotificationChoice(SyncResultKind.CONFLICT, FixAction.OPEN),
                NotificationChoice.of(SyncResultKind.CONFLICT, 0))
    }

    @Test
    fun otherErrorOpensTheDetailsAtOnce() {
        assertEquals(NotificationChoice(SyncResultKind.OTHER, FixAction.OPEN),
                NotificationChoice.of(SyncResultKind.OTHER, 1))
    }

    @Test
    fun everyProblemOtherThanNetworkNotifiesOnTheFirstFailure() {
        val waiting = setOf(SyncResultKind.SUCCESS, SyncResultKind.NETWORK, SyncResultKind.SERVER_TEMPORARY)
        for (kind in SyncResultKind.entries - waiting)
            assertEquals(kind, NotificationChoice.of(kind, 1)?.text)
    }
}
