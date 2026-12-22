/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import com.etebase.client.EtebaseException
import java.io.FileNotFoundException
import java.io.IOException

/** How the last sync of a collection ended. Closed set: screens and notifications show one text per kind. */
enum class SyncResultKind {
    SUCCESS,
    /** No connection to the server: no network, DNS, timeouts, TLS handshake. */
    NETWORK,
    /** The server is reachable but temporarily unavailable (maintenance, gateway problems). */
    SERVER_TEMPORARY,
    /** The server refused the session: password changed or session expired. */
    AUTHENTICATION_FAILED,
    /** Android refused access to contacts, calendars or tasks. */
    PERMISSION_MISSING,
    /** A change conflicted with the server, or local changes to a read-only collection were discarded. */
    CONFLICT,
    OTHER;

    companion object {
        /**
         * The kind of a collection sync that ended with [error] (null when it ran to the end), after
         * discarding [discardedChanges] local changes it wasn't allowed to upload.
         */
        fun of(error: Throwable?, discardedChanges: Int = 0): SyncResultKind = when {
            error != null -> ofError(error)
            discardedChanges > 0 -> CONFLICT
            else -> SUCCESS
        }

        private fun ofError(error: Throwable): SyncResultKind {
            // storage exceptions of the contacts/calendar libraries wrap the provider's SecurityException
            if (generateSequence(error) { it.cause }.any { it is SecurityException })
                return PERMISSION_MISSING
            return when (error) {
                is EtebaseException.Unauthorized -> AUTHENTICATION_FAILED
                is EtebaseException.Conflict -> CONFLICT
                is EtebaseException.TemporaryServerException -> SERVER_TEMPORARY
                is EtebaseException.Connection -> NETWORK
                // thrown for missing local rows, not by the network
                is FileNotFoundException -> OTHER
                is IOException -> NETWORK
                else -> OTHER
            }
        }
    }
}
