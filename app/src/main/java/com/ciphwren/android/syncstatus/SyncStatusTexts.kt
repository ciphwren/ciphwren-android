/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.StringRes
import com.ciphwren.android.R
import java.util.logging.Level

/** What a sync that ended this way means for the user, as a sentence. */
@get:StringRes
val SyncResultKind.text: Int
    get() = when (this) {
        SyncResultKind.SUCCESS -> R.string.sync_result_success
        SyncResultKind.NETWORK -> R.string.sync_result_network
        SyncResultKind.SERVER_TEMPORARY -> R.string.sync_result_server_temporary
        SyncResultKind.AUTHENTICATION_FAILED -> R.string.sync_result_authentication_failed
        SyncResultKind.PERMISSION_MISSING -> R.string.sync_result_permission_missing
        SyncResultKind.CONFLICT -> R.string.sync_result_conflict
        SyncResultKind.OTHER -> R.string.sync_result_other
    }

/** How loud a failed sync of this kind is logged: problems that usually fix themselves are warnings. */
val SyncResultKind.logLevel: Level
    get() = when (this) {
        SyncResultKind.NETWORK, SyncResultKind.SERVER_TEMPORARY -> Level.WARNING
        else -> Level.SEVERE
    }

/** [time] relative to [now], locale-aware: "just now", "5 minutes ago", "yesterday", a date. */
fun relativeTime(context: Context, time: Long, now: Long = System.currentTimeMillis()): CharSequence =
        if (now - time in 0 until DateUtils.MINUTE_IN_MILLIS)
            context.getString(R.string.sync_status_just_now)
        else
            DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS)

/** One line about the account: its latest problem if a collection's last sync had one, else its last sync. */
fun AccountSyncStatus.statusLine(context: Context, now: Long = System.currentTimeMillis()): String {
    latestProblem?.let { problem ->
        return context.getString(R.string.sync_status_problem, relativeTime(context, problem.lastAttempt, now), context.getString(problem.resultKind.text))
    }
    val lastSuccess = lastSuccess ?: return context.getString(R.string.sync_status_never)
    return context.getString(R.string.sync_status_last_sync, relativeTime(context, lastSuccess, now))
}
