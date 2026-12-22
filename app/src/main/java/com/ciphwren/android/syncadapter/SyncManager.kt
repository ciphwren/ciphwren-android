/*
* Copyright © 2013 – 2015 Ricki Hirner (bitfire web engineering).
* All rights reserved. This program and the accompanying materials
* are made available under the terms of the GNU Public License v3.0
* which accompanies this distribution, and is available at
* http://www.gnu.org/licenses/gpl.html
*/
package com.ciphwren.android.syncadapter

import android.accounts.Account
import android.content.Context
import android.content.Intent
import android.content.SyncResult
import android.os.Bundle
import at.bitfire.ical4android.CalendarStorageException
import at.bitfire.vcard4android.ContactsStorageException
import com.etebase.client.*
import com.ciphwren.android.*
import com.ciphwren.android.Constants.KEY_ACCOUNT
import com.ciphwren.android.log.Logger
import com.ciphwren.android.model.CollectionType
import com.ciphwren.android.HttpClient
import com.ciphwren.android.R
import com.ciphwren.android.resource.*
import com.ciphwren.android.syncstatus.SyncResultKind
import com.ciphwren.android.syncstatus.SyncStatusStore
import com.ciphwren.android.ui.AccountsActivity
import com.ciphwren.android.ui.DebugInfoActivity
import com.ciphwren.android.ui.etebase.CollectionActivity
import com.ciphwren.android.utils.defaultSharedPreferences
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException
import java.util.*
import java.util.logging.Level
import javax.net.ssl.SSLHandshakeException

abstract class SyncManager<T: LocalResource<*>>(protected val context: Context, protected val account: Account, protected val settings: AccountSettings, protected val extras: Bundle, protected val authority: String, protected val syncResult: SyncResult, private val collectionUid: String, protected val serviceType: CollectionType, private val accountName: String): Closeable {
    protected val notificationManager: SyncNotification
    protected var localCollection: LocalCollection<T>? = null

    protected val httpClient: HttpClient = HttpClient.Builder(context).setForeground(false).build()

    protected val etebaseLocalCache: EtebaseLocalCache = EtebaseLocalCache.getInstance(context, accountName)
    protected val etebase: com.etebase.client.Account = EtebaseLocalCache.getEtebase(context, httpClient.okHttpClient, settings)
    protected val colMgr: CollectionManager = etebase.collectionManager()
    protected val cachedCollection: CachedCollection = synchronized(etebaseLocalCache) {
        etebaseLocalCache.collectionGet(colMgr, collectionUid)
    }
    protected val itemMgr: ItemManager = colMgr.itemManager(cachedCollection.col)

    // Sync counters
    private var syncItemsTotal = 0
    private var syncItemsDeleted = 0
    private var syncItemsChanged = 0

    private var numDiscarded = 0

    /**
     * remote CTag (stoken of the collection on the server). We update it when we fetch/push and save when everything works.
     */
    private var remoteCTag: String? = null

    /**
     * Dirty and deleted resources. We need to save them so we safely ignore ones that were added after we started.
     */
    private var localDeleted: List<T>? = null
    protected var localDirty: List<T> = LinkedList()

    protected abstract val syncErrorTitle: String

    protected abstract val syncSuccessfullyTitle: String

    init {
        // dismiss previous error notifications
        notificationManager = SyncNotification(context, collectionUid, notificationId())
        notificationManager.cancel()
    }

    protected abstract fun notificationId(): Int

    override fun close() {
        httpClient.close()
        // Native handles created for this sync only; Cleaner would otherwise release them later
        itemMgr.close()
        cachedCollection.col.close()
        colMgr.close()
        etebase.close()
    }

    fun performSync() {
        syncItemsTotal = 0
        syncItemsDeleted = 0
        syncItemsChanged = 0

        var syncPhase = R.string.sync_phase_prepare
        // outcome for the sync status record
        var error: Throwable? = null
        try {
            Logger.log.info("Sync phase: " + context.getString(syncPhase))
            if (!prepare()) {
                Logger.log.info("No reason to synchronize, aborting")
                recordSyncStatus(null)
                return
            }

            if (Thread.interrupted())
                throw InterruptedException()
            syncPhase = R.string.sync_phase_prepare_fetch
            Logger.log.info("Sync phase: " + context.getString(syncPhase))
            prepareFetch()

            val duplicates = localCollection!!.deleteDuplicates()
            if (duplicates > 0)
                Logger.log.info("Deleted $duplicates duplicate local copies of items")

            var itemList: ItemListResponse?
            var stoken = localCollection!!.stoken
            // Push local changes
            var chunkPushItems: List<Item>
            do {
                if (Thread.interrupted())
                    throw InterruptedException()
                syncPhase = R.string.sync_phase_prepare_local
                Logger.log.info("Sync phase: " + context.getString(syncPhase))
                prepareLocal()

                /* Create push items out of local changes. */
                if (Thread.interrupted())
                    throw InterruptedException()
                syncPhase = R.string.sync_phase_create_local_entries
                Logger.log.info("Sync phase: " + context.getString(syncPhase))
                chunkPushItems = createPushItems()

                if (Thread.interrupted())
                    throw InterruptedException()
                syncPhase = R.string.sync_phase_push_entries
                Logger.log.info("Sync phase: " + context.getString(syncPhase))
                pushItems(chunkPushItems)
            } while (chunkPushItems.size == MAX_PUSH)

            do {
                if (Thread.interrupted())
                    throw InterruptedException()
                syncPhase = R.string.sync_phase_fetch_entries
                Logger.log.info("Sync phase: " + context.getString(syncPhase))
                itemList = fetchItems(stoken)
                if (itemList == null) {
                    break
                }

                if (Thread.interrupted())
                    throw InterruptedException()
                syncPhase = R.string.sync_phase_apply_remote_entries
                Logger.log.info("Sync phase: " + context.getString(syncPhase))
                applyRemoteItems(itemList)

                stoken = itemList.stoken
                if (stoken != null) {
                    localCollection!!.stoken = stoken
                }
            } while (!itemList!!.done)

            /* Cleanup and finalize changes */
            if (Thread.interrupted())
                throw InterruptedException()
            syncPhase = R.string.sync_phase_post_processing
            Logger.log.info("Sync phase: " + context.getString(syncPhase))
            postProcess()

            if (numDiscarded > 0) {
                notifyDiscardedChange()
            }
            notifyUserOnSync()

            Logger.log.info("Finished sync with CTag=$remoteCTag")
        } catch (e: SSLHandshakeException) {
            error = e
            syncResult.stats.numIoExceptions++

            notificationManager.setThrowable(e)
            val detailsIntent = notificationManager.detailsIntent
            detailsIntent.putExtra(KEY_ACCOUNT, account)
            notificationManager.notify(syncErrorTitle, context.getString(syncPhase))
        } catch (e: FileNotFoundException) {
            error = e
            notificationManager.setThrowable(e)
            val detailsIntent = notificationManager.detailsIntent
            detailsIntent.putExtra(KEY_ACCOUNT, account)
            notificationManager.notify(syncErrorTitle, context.getString(syncPhase))
        } catch (e: IOException) {
            error = e
            Logger.log.log(Level.WARNING, "I/O exception during sync, trying again later", e)
            syncResult.stats.numIoExceptions++
        } catch (e: EtebaseException.TemporaryServerException) {
            error = e
            syncResult.stats.numIoExceptions++
            syncResult.delayUntil = Constants.DEFAULT_RETRY_DELAY
        } catch (e: EtebaseException.Connection) {
            error = e
            syncResult.stats.numIoExceptions++
            syncResult.delayUntil = Constants.DEFAULT_RETRY_DELAY
        } catch (e: InterruptedException) {
            // Restart sync if interrupted; the restarted sync records the status
            syncResult.fullSyncRequested = true
            return
        } catch (e: Exception) {
            error = e
            if (e is EtebaseException.Unauthorized) {
                syncResult.stats.numAuthExceptions++
            } else if (e is CalendarStorageException || e is ContactsStorageException) {
                syncResult.databaseError = true
            } else {
                syncResult.stats.numParseExceptions++
            }

            notificationManager.setThrowable(e)

            val detailsIntent = notificationManager.detailsIntent
            detailsIntent.putExtra(KEY_ACCOUNT, account)
            if (e !is EtebaseException.Unauthorized) {
                detailsIntent.putExtra(DebugInfoActivity.KEY_AUTHORITY, authority)
                detailsIntent.putExtra(DebugInfoActivity.KEY_PHASE, syncPhase)
            }

            notificationManager.notify(syncErrorTitle, context.getString(syncPhase))
        } catch (e: OutOfMemoryError) {
            error = e
            syncResult.stats.numParseExceptions++
            notificationManager.setThrowable(e)
            val detailsIntent = notificationManager.detailsIntent
            detailsIntent.putExtra(KEY_ACCOUNT, account)
            notificationManager.notify(syncErrorTitle, context.getString(syncPhase))
        }

        recordSyncStatus(error)
    }

    /** Writes the sync status record of this collection: completed if there's no [error], else failed. */
    private fun recordSyncStatus(error: Throwable?) {
        val store = SyncStatusStore.getInstance(context)
        val kind = SyncResultKind.of(error, numDiscarded)
        if (error == null)
            store.recordCompleted(accountName, collectionUid, serviceType, kind, countLocalItems())
        else
            store.recordFailed(accountName, collectionUid, serviceType, kind)
    }

    /** The number of items in the local collection; null if the provider can't tell (that doesn't fail the sync). */
    private fun countLocalItems(): Long? =
            try {
                localCollection!!.count()
            } catch (e: ContactsStorageException) {
                Logger.log.log(Level.WARNING, "Couldn't count the local items", e)
                null
            } catch (e: CalendarStorageException) {
                Logger.log.log(Level.WARNING, "Couldn't count the local items", e)
                null
            }

    private fun notifyUserOnSync() {
        val changeNotification = context.defaultSharedPreferences.getBoolean(App.CHANGE_NOTIFICATION, true)

        if (!changeNotification || (syncItemsTotal == 0)) {
            return
        }

        val notificationHelper = SyncNotification(context,
                System.currentTimeMillis().toString(), notificationId())
        val resources = context.resources
        val intent = CollectionActivity.newIntent(context, account, cachedCollection.col.uid())
        notificationHelper.notify(syncSuccessfullyTitle,
                String.format(context.getString(R.string.sync_successfully_modified),
                        resources.getQuantityString(R.plurals.sync_successfully,
                                syncItemsTotal, syncItemsTotal)),
                String.format(context.getString(R.string.sync_successfully_modified_full),
                        resources.getQuantityString(R.plurals.sync_successfully,
                                syncItemsChanged, syncItemsChanged),
                        resources.getQuantityString(R.plurals.sync_successfully,
                                syncItemsDeleted, syncItemsDeleted)),
                intent)
    }

    /**
     * Prepares synchronization (for instance, allocates necessary resources).
     *
     * @return whether actual synchronization is required / can be made. true = synchronization
     * shall be continued, false = synchronization can be skipped
     */
    @Throws(ContactsStorageException::class, CalendarStorageException::class)
    protected open fun prepare(): Boolean {
        return true
    }

    protected abstract fun processItem(item: Item)

    private fun persistItem(item: Item) {
        synchronized(etebaseLocalCache) {
            // FIXME: it's terrible that we are fetching and decrypting the item here - we really don't have to
            val cachedEtag = etebaseLocalCache.itemGet(itemMgr, cachedCollection.col.uid(), item.uid())?.item?.use { it.etag() }
            if (cachedEtag != item.etag()) {
                syncItemsTotal++

                if (item.isDeleted()) {
                    syncItemsDeleted++
                } else {
                    syncItemsChanged++
                }
                etebaseLocalCache.itemSet(itemMgr, cachedCollection.col.uid(), item)
            }
        }
    }

    @Throws(IOException::class, CalendarStorageException::class, ContactsStorageException::class)
    protected fun prepareFetch() {
        remoteCTag = cachedCollection.col.stoken()
    }

    private fun fetchItems(stoken: String?): ItemListResponse? {
        if (remoteCTag != stoken) {
            val ret = itemMgr.list(FetchOptions(stoken = stoken))
            Logger.log.info("Fetched items. Done=${ret.done}")
            return ret
        } else {
            Logger.log.info("Skipping fetch because local stoken == lastStoken (${remoteCTag})")
            return null
        }
    }

    private fun applyRemoteItems(itemList: ItemListResponse) {
        val items = itemList.data
        // Process new vcards from server
        val size = items.size
        var i = 0

        for (item in items) {
            if (Thread.interrupted()) {
                throw InterruptedException()
            }
            i++
            Logger.log.info("Processing (${i}/${size}) UID=${item.uid()} Etag=${item.etag()}")

            // Nothing keeps the fetched items after they were applied and cached
            item.use {
                processItem(it)
                persistItem(it)
            }
        }
    }

    private fun pushItems(chunkPushItems_: List<Item>) {
        var chunkPushItems = chunkPushItems_
        // upload dirty contacts
        var pushed = 0
        try {
            if (!chunkPushItems.isEmpty()) {
                val items = chunkPushItems
                itemMgr.batch(items)

                // Persist the items
                synchronized(etebaseLocalCache) {
                    val colUid = cachedCollection.col.uid()

                    for (item in items) {
                        etebaseLocalCache.itemSet(itemMgr, colUid, item)
                    }
                }

                pushed += items.size
            }
        } finally {
            // FIXME: A bit fragile, we assume the order in createPushItems
            var left = pushed
            for (local in localDeleted!!) {
                if (pushed-- <= 0) {
                    break
                }
                local.delete()
            }
            if (left > 0) {
                localDeleted = localDeleted?.drop(left)
                chunkPushItems = chunkPushItems.drop(left - pushed)
            }

            left = pushed
            var i = 0
            for (local in localDirty) {
                if (pushed-- <= 0) {
                    break
                }
                Logger.log.info("Added/changed resource with filename: " + local.fileName)
                local.clearDirty(chunkPushItems[i].etag())
                i++
            }
            if (left > 0) {
                localDirty = localDirty.drop(left)
                chunkPushItems.drop(left)
            }

            if (pushed > 0) {
                Logger.log.severe("Unprocessed localentries left, this should never happen!")
            }

            // The items were created or loaded by createPushItems() for this push only
            for (item in chunkPushItems_) {
                item.close()
            }
        }
    }

    private fun itemUpdateMtime(item: Item) {
        item.setMeta(item.meta().copy(mtime = System.currentTimeMillis()))
    }

    private fun prepareLocalItemForUpload(colUid: String, local: T): Item {
        val cacheItem = if (local.fileName != null) etebaseLocalCache.itemGet(itemMgr, colUid, local.fileName!!) else null
        val item: Item
        if (cacheItem != null) {
            item = cacheItem.item
            itemUpdateMtime(item)
        } else {
            val uid = local.uuid ?: UUID.randomUUID().toString()
            val meta = ItemMetadata(name = uid, mtime = System.currentTimeMillis())
            item = itemMgr.create(meta, ByteArray(0))

            local.prepareForUpload(item.uid(), uid)
        }

        try {
            item.setContent(local.content.toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            Logger.log.warning("Failed creating local entry ${local.uuid}")
            if (local is LocalContact) {
                Logger.log.warning("Contact with title ${local.contact?.displayName}")
            } else if (local is LocalEvent) {
                Logger.log.warning("Event with title ${local.event?.summary}")
            } else if (local is LocalTask) {
                Logger.log.warning("Task with title ${local.task?.summary}")
            }
            throw e
        }

        return item
    }

    private fun createPushItems(): List<Item> {
        val ret = LinkedList<Item>()
        val colUid = cachedCollection.col.uid()

        synchronized(etebaseLocalCache) {
            for (local in localDeleted!!) {
                val item = prepareLocalItemForUpload(colUid, local)
                item.markDeleted()

                ret.add(item)

                if (ret.size == MAX_PUSH) {
                    return ret
                }
            }
        }

        synchronized(etebaseLocalCache) {
            for (local in localDirty) {
                val item = prepareLocalItemForUpload(colUid, local)

                ret.add(item)

                if (ret.size == MAX_PUSH) {
                    return ret
                }
            }
        }

        return ret
    }

    /**
     */
    @Throws(CalendarStorageException::class, ContactsStorageException::class, FileNotFoundException::class)
    protected open fun prepareLocal() {
        localDeleted = processLocallyDeleted()
        localDirty = localCollection!!.findDirty(MAX_PUSH)
        // This is done after fetching the local dirty so all the ones we are using will be prepared
        prepareDirty()
    }


    /**
     * Delete unpublished locally deleted, and return the rest.
     * Checks Thread.interrupted() before each request to allow quick sync cancellation.
     */
    @Throws(CalendarStorageException::class, ContactsStorageException::class)
    private fun processLocallyDeleted(): List<T> {
        val localList = localCollection!!.findDeleted()
        val ret = ArrayList<T>(localList.size)

        val readOnly = cachedCollection.col.accessLevel() == CollectionAccessLevel.READ_ONLY
        if (readOnly) {
            for (local in localList) {
                Logger.log.info("Restoring locally deleted resource on a read only collection: ${local.uuid}")
                local.resetDeleted()
                numDiscarded++
            }
        } else {
            for (local in localList) {
                if (Thread.interrupted())
                    return ret

                if (local.uuid != null) {
                    Logger.log.info(local.uuid + " has been deleted locally -> deleting from server")
                }

                ret.add(local)

                syncResult.stats.numDeletes++
            }
        }

        return ret
    }

    @Throws(CalendarStorageException::class, ContactsStorageException::class)
    protected open fun prepareDirty() {
        val readOnly = cachedCollection.col.accessLevel() == CollectionAccessLevel.READ_ONLY
        if (readOnly) {
            for (local in localDirty) {
                Logger.log.info("Restoring locally modified resource on a read only collection: ${local.uuid}")
                if (local.uuid == null) {
                    // If it was only local, delete.
                    local.delete()
                } else {
                    local.clearDirty(null)
                }
                numDiscarded++
            }

            localDirty = LinkedList()
        }
    }

    /**
     * For post-processing of entries, for instance assigning groups.
     */
    @Throws(CalendarStorageException::class, ContactsStorageException::class)
    protected open fun postProcess() {
    }

    private fun notifyDiscardedChange() {
        val notification = SyncNotification(context, "discarded_${cachedCollection.col.uid()}", notificationId())
        val intent = Intent(context, AccountsActivity::class.java)
        notification.notify(context.getString(R.string.sync_journal_readonly, cachedCollection.meta.name), context.getString(R.string.sync_journal_readonly_message, numDiscarded), null, intent, R.drawable.ic_error_light)
    }

    companion object {
        private val MAX_PUSH = 30
    }
}
