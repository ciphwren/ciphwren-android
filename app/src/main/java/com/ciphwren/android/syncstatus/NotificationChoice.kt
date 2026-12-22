/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

/** The one thing a sync error notification offers to fix the problem. */
enum class FixAction {
    /** Log in to the account again (password changed or session expired). */
    LOG_IN_AGAIN,
    /** Open the permissions screen. */
    GRANT_PERMISSION,
    /** Request a sync of the account. */
    RETRY,
    /** Show the details: the debug info of the error, or the account when there is no error. */
    OPEN,
}

/** The sync error notification to show: [text] says what went wrong ([SyncResultKind.text]), [action] how to fix it. */
data class NotificationChoice(val text: SyncResultKind, val action: FixAction) {

    companion object {
        /** Network and temporary server problems notify only after this many failed syncs in a row: short outages fix themselves. */
        const val RETRY_AFTER_FAILURES = 3

        /**
         * The notification for a sync that ended as [kind] after [consecutiveFailures] failed syncs in a row
         * (counting this one); null if it shouldn't notify.
         */
        fun of(kind: SyncResultKind, consecutiveFailures: Int): NotificationChoice? = when (kind) {
            SyncResultKind.SUCCESS -> null
            SyncResultKind.AUTHENTICATION_FAILED -> NotificationChoice(kind, FixAction.LOG_IN_AGAIN)
            SyncResultKind.PERMISSION_MISSING -> NotificationChoice(kind, FixAction.GRANT_PERMISSION)
            SyncResultKind.NETWORK, SyncResultKind.SERVER_TEMPORARY ->
                if (consecutiveFailures >= RETRY_AFTER_FAILURES) NotificationChoice(kind, FixAction.RETRY) else null
            SyncResultKind.CONFLICT, SyncResultKind.OTHER -> NotificationChoice(kind, FixAction.OPEN)
        }
    }
}
