/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import at.bitfire.ical4android.CalendarStorageException
import at.bitfire.vcard4android.ContactsStorageException
import com.etebase.client.EtebaseException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.FileNotFoundException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class SyncResultKindTest {

    @Test
    fun completedSyncIsSuccess() {
        assertEquals(SyncResultKind.SUCCESS, SyncResultKind.of(null))
    }

    @Test
    fun completedSyncWithDiscardedChangesIsConflict() {
        assertEquals(SyncResultKind.CONFLICT, SyncResultKind.of(null, discardedChanges = 2))
    }

    @Test
    fun connectionProblemsAreNetwork() {
        assertEquals(SyncResultKind.NETWORK, SyncResultKind.of(EtebaseException.Connection("connection refused")))
        assertEquals(SyncResultKind.NETWORK, SyncResultKind.of(UnknownHostException("api.example.com")))
        assertEquals(SyncResultKind.NETWORK, SyncResultKind.of(SocketTimeoutException()))
        assertEquals(SyncResultKind.NETWORK, SyncResultKind.of(SSLHandshakeException("untrusted")))
    }

    @Test
    fun temporaryServerErrorIsServerTemporary() {
        assertEquals(SyncResultKind.SERVER_TEMPORARY, SyncResultKind.of(EtebaseException.TemporaryServerException("502")))
    }

    @Test
    fun unauthorizedIsAuthenticationFailed() {
        assertEquals(SyncResultKind.AUTHENTICATION_FAILED, SyncResultKind.of(EtebaseException.Unauthorized("session expired")))
    }

    @Test
    fun securityExceptionIsPermissionMissing() {
        assertEquals(SyncResultKind.PERMISSION_MISSING, SyncResultKind.of(SecurityException("READ_CONTACTS")))
    }

    @Test
    fun wrappedSecurityExceptionIsPermissionMissing() {
        val contacts = ContactsStorageException("Couldn't query contacts", SecurityException("READ_CONTACTS"))
        assertEquals(SyncResultKind.PERMISSION_MISSING, SyncResultKind.of(contacts))
        val calendar = CalendarStorageException("Couldn't query events", SecurityException("READ_CALENDAR"))
        assertEquals(SyncResultKind.PERMISSION_MISSING, SyncResultKind.of(calendar))
    }

    @Test
    fun serverConflictIsConflict() {
        assertEquals(SyncResultKind.CONFLICT, SyncResultKind.of(EtebaseException.Conflict("wrong etag")))
    }

    @Test
    fun failureWinsOverDiscardedChanges() {
        assertEquals(SyncResultKind.NETWORK, SyncResultKind.of(EtebaseException.Connection("reset"), discardedChanges = 1))
    }

    @Test
    fun otherErrorsAreOther() {
        assertEquals(SyncResultKind.OTHER, SyncResultKind.of(EtebaseException.ServerException("500")))
        assertEquals(SyncResultKind.OTHER, SyncResultKind.of(EtebaseException.Encryption("bad key")))
        assertEquals(SyncResultKind.OTHER, SyncResultKind.of(ContactsStorageException("Couldn't query contacts")))
        assertEquals(SyncResultKind.OTHER, SyncResultKind.of(FileNotFoundException()))
        assertEquals(SyncResultKind.OTHER, SyncResultKind.of(OutOfMemoryError()))
        assertEquals(SyncResultKind.OTHER, SyncResultKind.of(IllegalStateException()))
    }
}
