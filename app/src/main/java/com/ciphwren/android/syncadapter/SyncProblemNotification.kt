/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncadapter

import android.accounts.Account
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import com.ciphwren.android.App
import com.ciphwren.android.Constants
import com.ciphwren.android.R
import com.ciphwren.android.log.Logger
import com.ciphwren.android.model.CollectionType
import com.ciphwren.android.syncstatus.FixAction
import com.ciphwren.android.syncstatus.NotificationChoice
import com.ciphwren.android.syncstatus.SyncResultKind
import com.ciphwren.android.syncstatus.SyncStatusStore
import com.ciphwren.android.syncstatus.text
import com.ciphwren.android.ui.AccountActivity
import com.ciphwren.android.ui.DebugInfoActivity
import com.ciphwren.android.ui.PermissionsActivity
import com.ciphwren.android.ui.setup.LoginActivity
import com.ciphwren.android.utils.NotificationUtils

/**
 * The sync error notification of the collections of [type] of the Ciphwren account [account]: at most one,
 * replaced by the newest failure ([NotificationChoice] decides whether a failure notifies and what it
 * offers), and cancelled once none of these collections' last sync failed. Discarded changes get a notice of
 * their own per collection, which stays until the user dismisses it.
 */
class SyncProblemNotification(private val context: Context, private val account: Account, private val type: CollectionType) {

    /**
     * Shows the notification for a sync that failed as [kind] with [error] (null if there was no exception)
     * in [syncPhase] of an [authority] sync, after [consecutiveFailures] failed syncs in a row.
     */
    fun showFailure(kind: SyncResultKind, consecutiveFailures: Int, error: Throwable?, authority: String, @StringRes syncPhase: Int) {
        val choice = NotificationChoice.of(kind, consecutiveFailures) ?: return
        val details = DebugInfoActivity.newIntent(context, javaClass.name)
                .putExtra(Constants.KEY_ACCOUNT, account)
                .putExtra(DebugInfoActivity.KEY_AUTHORITY, authority)
                .putExtra(DebugInfoActivity.KEY_PHASE, syncPhase)
        if (error != null)
            details.putExtra(DebugInfoActivity.KEY_THROWABLE, error)

        val text = context.getString(choice.text.text)
        // a problem without a specific fix: the error's own message tells more
        val bigText = error?.localizedMessage?.takeIf { choice.action == FixAction.OPEN }?.let { "$text\n$it" }
        show(tag, choice.action, context.getString(title, account.name), text, bigText, details)
    }

    /**
     * Shows that a sync discarded [count] local changes of the collection [collectionUid] named [collectionName]
     * (null if unnamed) it wasn't allowed to upload.
     */
    fun showDiscardedChanges(collectionUid: String, collectionName: String?, count: Int) {
        val choice = NotificationChoice.of(SyncResultKind.CONFLICT, 0) ?: return
        val details = Intent(context, AccountActivity::class.java)
                .putExtra(AccountActivity.EXTRA_ACCOUNT, account)
        val text = context.getString(R.string.sync_journal_readonly_message, count)
        show("discarded_$collectionUid", choice.action, context.getString(R.string.sync_journal_readonly, collectionName), text, text, details)
    }

    /** Cancels the failure notification if no collection's last sync failed. */
    fun cancelIfSolved() {
        if (SyncStatusStore.getInstance(context).account(account.name).ofType(type).none { it.consecutiveFailures > 0 })
            cancel()
    }

    fun cancel() {
        NotificationManagerCompat.from(context).cancel(tag, id)
    }

    /** Shows the notification [tag]; tapping it does the same as its [action] button, [details] being what [FixAction.OPEN] opens. */
    private fun show(tag: String, action: FixAction, title: String, text: String, bigText: String?, details: Intent) {
        val fix = when (action) {
            FixAction.LOG_IN_AGAIN -> activity(LoginActivity.reauthenticationIntent(context, account))
            FixAction.GRANT_PERMISSION -> activity(Intent(context, PermissionsActivity::class.java))
            FixAction.RETRY -> PendingIntent.getBroadcast(context, 0,
                    Intent(context, RetryReceiver::class.java)
                            .setData(uri)
                            .putExtra(EXTRA_ACCOUNT, account)
                            .putExtra(EXTRA_TYPE, type.name),
                    PENDING_INTENT_FLAGS)
            FixAction.OPEN -> activity(details)
        }
        val builder = NotificationUtils.newBuilder(context, NotificationUtils.CHANNEL_SYNC_ERRORS)
                .setSmallIcon(R.drawable.ic_error_light)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                // a problem that persists replaces its notification on every sync: alert only the first time
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(fix)
                .addAction(0, context.getString(action.label), fix)
        if (bigText != null)
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
        NotificationUtils.notifyIfPermitted(context, tag, id, builder.build())
    }

    /** [intent] as the notification's pending intent; its data keeps it apart from those of other accounts and types. */
    private fun activity(intent: Intent) =
            PendingIntent.getActivity(context, 0, intent.setData(uri), PENDING_INTENT_FLAGS)

    private val uri: Uri
        get() = Uri.Builder().scheme(URI_SCHEME).authority(type.name).appendPath(account.name).build()

    /** The tag of the failure notification. */
    private val tag: String
        get() = "sync-problem/${account.name}"

    private val id: Int
        get() = when (type) {
            CollectionType.ADDRESS_BOOK -> Constants.NOTIFICATION_CONTACTS_SYNC
            CollectionType.CALENDAR -> Constants.NOTIFICATION_CALENDAR_SYNC
            CollectionType.TASKS -> Constants.NOTIFICATION_TASK_SYNC
        }

    @get:StringRes
    private val title: Int
        get() = when (type) {
            CollectionType.ADDRESS_BOOK -> R.string.sync_error_contacts
            CollectionType.CALENDAR -> R.string.sync_error_calendar
            CollectionType.TASKS -> R.string.sync_error_tasks
        }

    @get:StringRes
    private val FixAction.label: Int
        get() = when (this) {
            FixAction.LOG_IN_AGAIN -> R.string.sync_problem_log_in_again
            FixAction.GRANT_PERMISSION -> R.string.sync_problem_grant_permission
            FixAction.RETRY -> R.string.sync_problem_retry
            FixAction.OPEN -> R.string.sync_problem_open
        }

    /** "Retry": requests a sync of the account and dismisses the notification; it comes back if the sync fails again. */
    class RetryReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val account = IntentCompat.getParcelableExtra(intent, EXTRA_ACCOUNT, Account::class.java) ?: return
            val type = intent.getStringExtra(EXTRA_TYPE)?.let { CollectionType.valueOf(it) } ?: return
            Logger.log.info("Retrying the sync of $account from the sync problem notification")
            requestSync(context, account)
            SyncProblemNotification(context, account, type).cancel()
        }
    }

    companion object {
        private const val URI_SCHEME = "ciphwren-sync-problem"
        private const val EXTRA_ACCOUNT = "account"
        private const val EXTRA_TYPE = "type"
        private const val PENDING_INTENT_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        /** Cancels the notifications of all collection types of [account]. */
        fun cancelAll(context: Context, account: Account) {
            for (type in CollectionType.entries)
                SyncProblemNotification(context, account, type).cancel()
        }

        /** Cancels the notifications whose latest problem is a missing permission: for when all permissions are granted. */
        fun cancelPermissionProblems(context: Context) {
            for (status in SyncStatusStore.getInstance(context).accounts())
                for (type in CollectionType.entries) {
                    val latest = status.ofType(type).filter { it.consecutiveFailures > 0 }.maxByOrNull { it.lastAttempt }
                    if (latest?.resultKind == SyncResultKind.PERMISSION_MISSING)
                        SyncProblemNotification(context, Account(status.accountName, App.accountType), type).cancel()
                }
        }
    }
}
