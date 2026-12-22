/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.ciphwren.android.syncstatus

/** What the Quick Settings tile shows. */
data class TileState(
    val kind: Kind,
    /** When the newest completed sync of any account ended; null if none has completed. */
    val lastSuccess: Long?,
) {
    enum class Kind {
        /** No account: a tap opens the login screen. */
        NO_ACCOUNT,
        SYNCING,
        /** The last sync of at least one collection ended with a problem. */
        PROBLEM,
        SYNCED,
        NEVER_SYNCED,
    }

    /** Whether the tile is shown as on. */
    val active: Boolean
        get() = kind == Kind.SYNCING

    companion object {
        /** The tile state for [accounts] (the status of every account of the app), [syncing] if a sync is running. */
        fun of(accounts: List<AccountSyncStatus>, syncing: Boolean): TileState {
            val lastSuccess = accounts.mapNotNull { it.lastSuccess }.maxOrNull()
            val kind = when {
                accounts.isEmpty() -> Kind.NO_ACCOUNT
                syncing -> Kind.SYNCING
                accounts.any { account -> account.collections.any { it.hasProblem } } -> Kind.PROBLEM
                lastSuccess != null -> Kind.SYNCED
                else -> Kind.NEVER_SYNCED
            }
            return TileState(kind, lastSuccess)
        }
    }
}
