/*
 * Copyright © 2013 – 2016 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.ui

import android.accounts.Account
import android.accounts.AccountManager
import android.content.*
import android.content.ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.*
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import at.bitfire.ical4android.TaskProvider
import at.bitfire.ical4android.TaskProvider.Companion.TASK_PROVIDERS
import at.bitfire.vcard4android.ContactsStorageException
import com.etebase.client.CollectionAccessLevel
import com.etebase.client.CollectionManager
import com.etebase.client.EtebaseException
import com.etebase.client.FetchOptions
import com.etebase.client.InternalException
import com.ciphwren.android.*
import com.ciphwren.android.Constants.*
import com.ciphwren.android.databinding.AccountCollectionRowBinding
import com.ciphwren.android.databinding.AccountSectionBinding
import com.ciphwren.android.databinding.AccountTasksorgSetupBinding
import com.ciphwren.android.databinding.ActivityAccountBinding
import com.ciphwren.android.log.Logger
import com.ciphwren.android.model.CollectionType
import com.ciphwren.android.resource.LocalAddressBook
import com.ciphwren.android.resource.LocalCalendar
import com.ciphwren.android.syncadapter.requestSync
import com.ciphwren.android.syncstatus.AccountSyncStatus
import com.ciphwren.android.syncstatus.SyncStatusStore
import com.ciphwren.android.syncstatus.relativeTime
import com.ciphwren.android.syncstatus.statusLine
import com.ciphwren.android.syncstatus.text
import com.ciphwren.android.ui.etebase.CollectionActivity
import com.ciphwren.android.ui.etebase.InvitationsActivity
import com.ciphwren.android.utils.HintManager
import com.ciphwren.android.utils.HintPopup
import com.ciphwren.android.utils.TaskProviderHandling
import com.ciphwren.android.utils.openAppInStore
import com.ciphwren.android.utils.packageInstalled
import com.google.android.material.snackbar.Snackbar
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.logging.Level

/**
 * The home screen of an account: a card with its sync status (kept on the phone only), then its collections
 * by type. Without a tasks app, the tasks section offers Tasks.org, which can also connect to the server itself.
 */
class AccountActivity : BaseActivity(), Refreshable {
    private val model: AccountInfoViewModel by viewModels()

    private lateinit var account: Account
    private lateinit var settings: AccountSettings
    private lateinit var binding: ActivityAccountBinding
    private lateinit var tasksOrgSetup: AccountTasksorgSetupBinding
    private var accountInfo: AccountInfo? = null
    private lateinit var syncStatus: LiveData<AccountSyncStatus>
    /** The server URL; null if the account has none (it's invalid then). */
    private var serverUrl: String? = null
    /** Whether the user opened the Tasks.org steps while Tasks.org is already the tasks app. */
    private var tasksOrgStepsOpened = false
    /** The rows shown per type, by collection UID; updated in place so that screen reader focus stays. */
    private val rowViews = CollectionType.entries.associateWith { LinkedHashMap<String, AccountCollectionRowBinding>() }

    private fun showFingerprint() {
        val context = this
        lifecycleScope.launch {
            val pubkey = try {
                withContext(Dispatchers.IO) {
                    EtebaseLocalCache.getEtebase(context, HttpClient.sharedClient, settings).invitationManager().pubkey()
                }
            } catch (e: EtebaseException) {
                Logger.log.log(Level.WARNING, "Couldn't load own public key", e)
                AlertDialog.Builder(context)
                        .setIcon(R.drawable.ic_error_dark)
                        .setTitle(R.string.fingerprint_error)
                        .setMessage(e.localizedMessage)
                        .setPositiveButton(android.R.string.ok) { _, _ -> }
                        .show()
                return@launch
            }
            AlertDialog.Builder(context)
                    .setIcon(R.drawable.ic_fingerprint_dark)
                    .setTitle(R.string.show_fingperprint_title)
                    .setView(inflateFingerprintView(context, pubkey, null))
                    .setPositiveButton(android.R.string.ok) { _, _ -> }
                    .show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        account = IntentCompat.getParcelableExtra(intent, EXTRA_ACCOUNT, Account::class.java)!!
        title = account.name
        settings = AccountSettings(this, account)
        serverUrl = try {
            settings.uri.toString()
        } catch (e: InvalidAccountException) {
            null
        }

        binding = ActivityAccountBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val canCreate = !settings.isEteSync1Account
        for (type in CollectionType.entries) {
            val section = section(type)
            section.title.setText(when (type) {
                CollectionType.ADDRESS_BOOK -> R.string.settings_carddav
                CollectionType.CALENDAR -> R.string.settings_caldav
                CollectionType.TASKS -> R.string.settings_taskdav
            })
            section.create.contentDescription = getString(when (type) {
                CollectionType.ADDRESS_BOOK -> R.string.create_addressbook
                CollectionType.CALENDAR -> R.string.create_calendar
                CollectionType.TASKS -> R.string.create_tasklist
            })
            section.create.visibility = if (canCreate) View.VISIBLE else View.GONE
            section.create.setOnClickListener {
                startActivity(CollectionActivity.newCreateCollectionIntent(this, account, etebaseType(type)))
            }
        }

        tasksOrgSetup = AccountTasksorgSetupBinding.inflate(layoutInflater, binding.tasks.notice, true)
        tasksOrgSetup.install.setOnClickListener { openAppInStore(this, TASKS_ORG_PACKAGE) }
        tasksOrgSetup.installOpentasks.setOnClickListener { openAppInStore(this, OPENTASKS_PACKAGE) }
        tasksOrgSetup.connect.setOnClickListener {
            tasksOrgStepsOpened = !tasksOrgStepsOpened
            accountInfo?.let { showTasksOrgSetup(it) }
        }
        tasksOrgSetup.serverUrl.text = serverUrl
        tasksOrgSetup.serverUrlRow.visibility = if (serverUrl == null) View.GONE else View.VISIBLE
        tasksOrgSetup.copyServerUrl.setOnClickListener { copyServerUrl() }
        tasksOrgSetup.stepLogin.text = getString(R.string.account_tasksorg_step_login, account.name)

        model.initialize(applicationContext, account)
        model.observe(this) {
            updateUi(it)
        }

        syncStatus = SyncStatusStore.getInstance(this).observe(account.name)
        syncStatus.observe(this) { showSyncStatus() }
        model.sharedOwnCollections.observe(this) { showSyncStatus() }

        if (settings.isEteSync1Account) {
            showEteSync1Unsupported()
        } else if (!HintManager.getHintSeen(this, HINT_VIEW_COLLECTION)) {
            HintPopup.show(binding.contacts.root, R.string.account_showcase_view_collection)
            HintManager.setHintSeen(this, HINT_VIEW_COLLECTION, true)
        }
    }

    override fun onResume() {
        super.onResume()
        // a tasks app may have been installed or removed meanwhile
        model.loadAccount()
        // the relative times of the syncs have moved on
        showSyncStatus()
    }

    private fun section(type: CollectionType): AccountSectionBinding = when (type) {
        CollectionType.ADDRESS_BOOK -> binding.contacts
        CollectionType.CALENDAR -> binding.calendars
        CollectionType.TASKS -> binding.tasks
    }

    private fun etebaseType(type: CollectionType): String = when (type) {
        CollectionType.ADDRESS_BOOK -> ETEBASE_TYPE_ADDRESS_BOOK
        CollectionType.CALENDAR -> ETEBASE_TYPE_CALENDAR
        CollectionType.TASKS -> ETEBASE_TYPE_TASKS
    }

    private fun showEteSync1Unsupported() {
        AlertDialog.Builder(this)
                .setIcon(R.drawable.ic_error_dark)
                .setTitle(R.string.account_etesync1_unsupported_title)
                .setMessage(R.string.sync_error_etesync1_unsupported_text)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.account_delete) { _, _ -> deleteAccount() }
                .show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.activity_account, menu)
        if (settings.isEteSync1Account) {
            menu.findItem(R.id.invitations).isVisible = false
            menu.findItem(R.id.show_fingerprint).isVisible = false
        }
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.install_tasksorg).isVisible = !packageInstalled(this, TASKS_ORG_PACKAGE)
        menu.findItem(R.id.install_opentasks).isVisible = !packageInstalled(this, OPENTASKS_PACKAGE)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.sync_now -> requestSync()
            R.id.settings -> {
                val intent = Intent(this, AccountSettingsActivity::class.java)
                intent.putExtra(Constants.KEY_ACCOUNT, account)
                startActivity(intent)
            }
            R.id.delete_account -> AlertDialog.Builder(this@AccountActivity)
                    .setIcon(R.drawable.ic_error_dark)
                    .setTitle(R.string.account_delete_confirmation_title)
                    .setMessage(R.string.account_delete_confirmation_text)
                    .setNegativeButton(android.R.string.no, null)
                    .setPositiveButton(android.R.string.yes) { _, _ -> deleteAccount() }
                    .show()
            R.id.show_fingerprint -> showFingerprint()
            R.id.invitations -> {
                val intent = InvitationsActivity.newIntent(this, account)
                startActivity(intent)
            }
            R.id.install_tasksorg -> openAppInStore(this, TASKS_ORG_PACKAGE)
            R.id.install_opentasks -> openAppInStore(this, OPENTASKS_PACKAGE)
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun copyServerUrl() {
        val clipboard = ContextCompat.getSystemService(this, ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.account_server_url_clip_label), serverUrl))
        // Android 13 and later confirm copies themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
            Toast.makeText(this, R.string.account_server_url_copied, Toast.LENGTH_SHORT).show()
    }

    /* LOADERS AND LOADED DATA */

    class AccountInfo {
        internal var carddav: ServiceInfo? = null
        internal var caldav: ServiceInfo? = null
        internal var taskdav: ServiceInfo? = null
        /** The tasks app the account syncs with; null if none is installed. */
        internal var taskProvider: TaskProvider.ProviderName? = null
        /** Why the collections cached on the phone couldn't be read; null if they could. */
        internal var cacheError: String? = null

        class ServiceInfo {
            internal var refreshing: Boolean = false

            internal var infos: List<CollectionListItemInfo>? = null
        }

        internal fun service(type: CollectionType): ServiceInfo? = when (type) {
            CollectionType.ADDRESS_BOOK -> carddav
            CollectionType.CALENDAR -> caldav
            CollectionType.TASKS -> taskdav
        }

        internal val refreshing: Boolean
            get() = CollectionType.entries.any { service(it)?.refreshing == true }
    }

    override fun refresh() {
        model.loadAccount()
    }

    fun updateUi(info: AccountInfo) {
        accountInfo = info
        for (type in CollectionType.entries) {
            val service = info.service(type)
            val section = section(type)
            section.refreshing.visibility = if (service?.refreshing == true) View.VISIBLE else View.GONE
            section.empty.visibility = if (service != null && service.infos.isNullOrEmpty()) View.VISIBLE else View.GONE
        }
        showTasksOrgSetup(info)
        showSyncStatus()
    }

    /**
     * Without a tasks app, the card offering Tasks.org and OpenTasks. With Tasks.org as the tasks app, only a button
     * opening the Tasks.org part: Tasks.org doesn't show Ciphwren's task lists yet (it lists sync apps by account type).
     */
    private fun showTasksOrgSetup(info: AccountInfo) {
        val noTasksApp = info.taskdav != null && info.taskProvider == null
        val tasksOrgUsed = info.taskdav != null && info.taskProvider == TaskProvider.ProviderName.TasksOrg
        binding.tasks.notice.visibility = if (noTasksApp || tasksOrgUsed) View.VISIBLE else View.GONE
        tasksOrgSetup.connect.visibility = if (tasksOrgUsed) View.VISIBLE else View.GONE
        tasksOrgSetup.card.visibility = if (noTasksApp || tasksOrgStepsOpened) View.VISIBLE else View.GONE
        val noTasksAppViews = if (noTasksApp) View.VISIBLE else View.GONE
        tasksOrgSetup.setupTitle.visibility = noTasksAppViews
        tasksOrgSetup.tasksorgTitle.visibility = noTasksAppViews
        tasksOrgSetup.install.visibility = noTasksAppViews
        tasksOrgSetup.opentasks.visibility = noTasksAppViews
        ViewCompat.setStateDescription(tasksOrgSetup.connect,
                getString(if (tasksOrgStepsOpened) R.string.account_expanded else R.string.account_collapsed))
    }

    /** Shows the status card and the rows, from the sync status record and the loaded collections. */
    private fun showSyncStatus() {
        val status = syncStatus.value ?: return
        val info = accountInfo

        val cacheError = info?.cacheError
        val stateText = if (cacheError != null)
            getString(R.string.account_cache_unreadable, cacheError)
        else if (status.collections.isEmpty() && info?.refreshing == true)
            getString(R.string.account_first_sync_running)
        else
            status.statusLine(this)
        binding.syncState.text = stateText
        binding.syncState.setTextColor(ContextCompat.getColor(this,
                if (cacheError != null || status.latestProblem != null) R.color.cw_error else R.color.cw_text))

        val collectionUids = CollectionType.entries.flatMap { type -> info?.service(type)?.infos.orEmpty().map { it.uid } }.toSet()
        val totals = status.itemTotals(collectionUids)
        val totalsText = CollectionType.entries.mapNotNull { type -> totals[type]?.let { itemCount(type, it) } }.joinToString(" · ")
        binding.totals.text = totalsText
        binding.totals.visibility = if (totalsText.isEmpty()) View.GONE else View.VISIBLE

        val serverText = serverUrl?.let { getString(R.string.account_server, it) }
        binding.server.text = serverText
        binding.server.visibility = if (serverText == null) View.GONE else View.VISIBLE

        binding.status.contentDescription = listOfNotNull(getString(R.string.account_encrypted), stateText, totalsText.ifEmpty { null }, serverText)
                .joinToString(". ")

        if (info != null)
            for (type in CollectionType.entries)
                showRows(type, info.service(type), status)
    }

    private fun itemCount(type: CollectionType, count: Long): String {
        val plural = when (type) {
            CollectionType.ADDRESS_BOOK -> R.plurals.account_contacts
            CollectionType.CALENDAR -> R.plurals.account_events
            CollectionType.TASKS -> R.plurals.account_tasks
        }
        val quantity = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return resources.getQuantityString(plural, quantity, count)
    }

    private fun showRows(type: CollectionType, service: AccountInfo.ServiceInfo?, status: AccountSyncStatus) {
        val rows = section(type).rows
        val shown = rowViews.getValue(type)
        val infos = service?.infos.orEmpty()

        // remove the rows of collections that are gone, add rows for new ones, keep the others
        val uids = infos.map { it.uid }.toSet()
        shown.keys.filter { it !in uids }.forEach { uid -> rows.removeView(shown.remove(uid)!!.root) }
        infos.forEachIndexed { index, info ->
            val row = shown.getOrPut(info.uid) {
                AccountCollectionRowBinding.inflate(layoutInflater, rows, false).also { row ->
                    row.root.setOnClickListener {
                        startActivity(CollectionActivity.newIntent(this, account, info.uid))
                    }
                }
            }
            if (rows.getChildAt(index) !== row.root) {
                rows.removeView(row.root)
                rows.addView(row.root, index)
            }
            showRow(type, row, info, service?.refreshing == true, status)
        }
    }

    private fun showRow(type: CollectionType, row: AccountCollectionRowBinding, info: CollectionListItemInfo, refreshing: Boolean, status: AccountSyncStatus) {
        val record = status.collection(info.uid)

        val title = info.displayName.ifEmpty { info.uid }
        row.title.text = title
        row.description.text = info.description
        row.description.visibility = if (info.description.isEmpty()) View.GONE else View.VISIBLE

        if (type == CollectionType.ADDRESS_BOOK)
            row.color.visibility = View.GONE
        else
            row.color.backgroundTintList = ColorStateList.valueOf(info.color ?: LocalCalendar.defaultColor)

        val countText = when {
            record == null -> getString(R.string.account_collection_not_synced)
            record.itemCount != null -> itemCount(type, record.itemCount)
            else -> null
        }
        row.count.text = countText
        row.count.visibility = if (countText == null) View.GONE else View.VISIBLE

        // Collections of other users are shared with this one; the user's own collections are shared
        // when the server listed other members for them.
        val sharedWithUser = !info.isAdmin
        val sharedByUser = info.isAdmin && model.sharedOwnCollections.value.orEmpty().contains(info.uid)
        row.shared.visibility = if (sharedWithUser || sharedByUser) View.VISIBLE else View.GONE
        row.readOnly.visibility = if (info.isReadOnly) View.VISIBLE else View.GONE

        val problemText = record?.takeIf { it.hasProblem }?.let {
            getString(R.string.sync_status_problem, relativeTime(this, it.lastAttempt), getString(it.resultKind.text))
        }
        row.problem.text = problemText
        row.problem.visibility = if (problemText == null) View.GONE else View.VISIBLE
        row.failed.visibility = row.problem.visibility

        row.root.contentDescription = listOfNotNull(
                title,
                info.description.ifEmpty { null },
                countText,
                if (sharedWithUser) getString(R.string.account_collection_shared_description) else null,
                if (sharedByUser) getString(R.string.account_collection_shared_by_user_description) else null,
                if (info.isReadOnly) getString(R.string.account_collection_read_only) else null,
                problemText
        ).joinToString(", ")
        row.root.isEnabled = !refreshing
        row.root.alpha = if (refreshing) 0.5f else 1f
    }


    class AccountInfoViewModel : ViewModel(), AccountUpdateService.RefreshingStatusListener, ServiceConnection, SyncStatusObserver {
        private val holder = MutableLiveData<AccountActivity.AccountInfo>()
        private lateinit var context: Context
        private lateinit var account: Account
        private var davService: AccountUpdateService.InfoBinder? = null
        private var syncStatusListener: Any? = null

        private val sharedOwn = MutableLiveData<Set<String>>(emptySet())
        /** The UIDs of the user's own collections that have other members, as far as the server told so far. */
        val sharedOwnCollections: LiveData<Set<String>> = sharedOwn
        /** The collections whose members were asked for already (successfully or not): one request each per screen. */
        private val membersAsked = HashSet<String>()

        fun initialize(context: Context, account: Account) {
            if (::account.isInitialized)
                return
            this.context = context.applicationContext
            this.account = account

            syncStatusListener = ContentResolver.addStatusChangeListener(SYNC_OBSERVER_TYPE_ACTIVE, this)

            context.bindService(Intent(context, AccountUpdateService::class.java), this, Context.BIND_AUTO_CREATE)
        }

        fun loadAccount() {
            viewModelScope.launch {
                val info = withContext(Dispatchers.IO) {
                    doLoad()
                }
                holder.value = info
                loadMembers(info)
            }
        }

        /** Asks the server, while online, whether the user's own collections that weren't asked for yet have other members. */
        private fun loadMembers(info: AccountActivity.AccountInfo) {
            val uids = CollectionType.entries
                    .flatMap { info.service(it)?.infos.orEmpty() }
                    .filter { it.isAdmin && it.uid !in membersAsked }
                    .map { it.uid }
            if (uids.isEmpty() || !online())
                return
            membersAsked.addAll(uids)
            viewModelScope.launch {
                val shared = withContext(Dispatchers.IO) {
                    val etebaseLocalCache = EtebaseLocalCache.getInstance(context, account.name)
                    val colMgr = EtebaseLocalCache.getEtebase(context, HttpClient.sharedClient, AccountSettings(context, account)).collectionManager()
                    uids.filter { uid -> hasOtherMembers(etebaseLocalCache, colMgr, uid) }
                }
                if (shared.isNotEmpty())
                    sharedOwn.value = sharedOwn.value.orEmpty() + shared
            }
        }

        private fun hasOtherMembers(etebaseLocalCache: EtebaseLocalCache, colMgr: CollectionManager, uid: String): Boolean = try {
            val cached = synchronized(etebaseLocalCache) { etebaseLocalCache.collectionGet(colMgr, uid) }
            cached.col.use { col ->
                colMgr.memberManager(col).use { members ->
                    // the user is one member; a second one means it's shared
                    members.list(FetchOptions(limit = 2u)).data.size > 1
                }
            }
        } catch (e: EtebaseException) {
            // the badge is optional: no connection, collection gone meanwhile
            Logger.log.fine("Couldn't list the members of $uid: $e")
            false
        } catch (e: InternalException) {
            Logger.log.fine("Couldn't list the members of $uid: $e")
            false
        }

        private fun online(): Boolean {
            val cm = ContextCompat.getSystemService(context, ConnectivityManager::class.java)!!
            val capabilities = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }

        override fun onCleared() {
            davService?.removeRefreshingStatusListener(this)
            context.unbindService(this)

            if (syncStatusListener != null) {
                ContentResolver.removeStatusChangeListener(syncStatusListener)
                syncStatusListener = null
            }
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            davService = service as AccountUpdateService.InfoBinder
            davService!!.addRefreshingStatusListener(this, false)

            loadAccount()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            davService = null
        }

        override fun onDavRefreshStatusChanged(id: Long, refreshing: Boolean) {
            loadAccount()
        }

        override fun onStatusChanged(which: Int) {
            loadAccount()
        }

        private fun getCollections(etebaseLocalCache: EtebaseLocalCache, colMgr: CollectionManager, type: CollectionType): List<CollectionListItemInfo> {
            val strType = when (type) {
                CollectionType.ADDRESS_BOOK -> ETEBASE_TYPE_ADDRESS_BOOK
                CollectionType.CALENDAR -> ETEBASE_TYPE_CALENDAR
                CollectionType.TASKS -> ETEBASE_TYPE_TASKS
            }

            synchronized(etebaseLocalCache) {
                return etebaseLocalCache.collectionList(colMgr).map {
                    // Only the extracted info is kept, not the collection
                    it.col.use { col ->
                        val meta = it.meta
                        val collectionType = it.collectionType

                        if (strType != collectionType) {
                            return@map null
                        }

                        val accessLevel = col.accessLevel()
                        val isReadOnly = accessLevel == CollectionAccessLevel.READ_ONLY
                        val isAdmin = accessLevel == CollectionAccessLevel.ADMIN

                        val metaColor = meta.color
                        val color = if (!metaColor.isNullOrBlank()) LocalCalendar.parseColor(metaColor) else null
                        CollectionListItemInfo(col.uid(), type, meta.name!!, meta.description
                                ?: "", color, isReadOnly, isAdmin)
                    }
                }.filterNotNull()
            }
        }

        private fun doLoad(): AccountActivity.AccountInfo {
            val info = AccountActivity.AccountInfo()
            val settings: AccountSettings
            try {
                settings = AccountSettings(context, account)
            } catch (e: InvalidAccountException) {
                return info
            }
            if (settings.isEteSync1Account) {
                // EteSync 1.0 accounts can't be accessed anymore
                return info
            }

            info.taskProvider = TaskProviderHandling.getWantedTaskSyncProvider(context)
            try {
                loadCollections(info, settings)
            } catch (e: EtebaseException) {
                // e.g. a cache encrypted with other keys than the account's: no collections then
                Logger.log.log(Level.WARNING, "Couldn't read the cached collections of $account", e)
                info.carddav = null
                info.caldav = null
                info.taskdav = null
                info.cacheError = e.localizedMessage ?: e.toString()
            }
            return info
        }

        private fun loadCollections(info: AccountActivity.AccountInfo, settings: AccountSettings) {
            val etebaseLocalCache = EtebaseLocalCache.getInstance(context, account.name)
            val httpClient = HttpClient.Builder(context).build().okHttpClient
            val etebase = EtebaseLocalCache.getEtebase(context, httpClient, settings)
            val colMgr = etebase.collectionManager()

            info.carddav = AccountInfo.ServiceInfo()
            info.carddav!!.refreshing = ContentResolver.isSyncActive(account, App.addressBooksAuthority)
            info.carddav!!.infos = getCollections(etebaseLocalCache, colMgr, CollectionType.ADDRESS_BOOK)

            val accountManager = AccountManager.get(context)
            for (addrBookAccount in accountManager.getAccountsByType(App.addressBookAccountType)) {
                val addressBook = LocalAddressBook(context, addrBookAccount, null)
                try {
                    if (account == addressBook.mainAccount)
                        info.carddav!!.refreshing = info.carddav!!.refreshing or ContentResolver.isSyncActive(addrBookAccount, ContactsContract.AUTHORITY)
                } catch (e: ContactsStorageException) {
                }

            }

            info.caldav = AccountInfo.ServiceInfo()
            info.caldav!!.refreshing = ContentResolver.isSyncActive(account, CalendarContract.AUTHORITY)
            info.caldav!!.infos = getCollections(etebaseLocalCache, colMgr, CollectionType.CALENDAR)

            info.taskdav = AccountInfo.ServiceInfo()
            info.taskdav!!.refreshing = TASK_PROVIDERS.any {
                ContentResolver.isSyncActive(account, it.authority)
            }
            info.taskdav!!.infos = getCollections(etebaseLocalCache, colMgr, CollectionType.TASKS)
        }

        fun observe(owner: LifecycleOwner, observer: (AccountActivity.AccountInfo) -> Unit) =
                holder.observe(owner) { observer(it) }

        val value: AccountActivity.AccountInfo?
            get() = holder.value
    }


    data class CollectionListItemInfo(val uid: String, val enumType: CollectionType, val displayName: String, val description: String, val color: Int?, val isReadOnly: Boolean, val isAdmin: Boolean)

    /* USER ACTIONS */

    private fun deleteAccount() {
        val context = applicationContext
        val accountManager = AccountManager.get(context)
        val settings = AccountSettings(context, account)

        lifecycleScope.launch {
            if (!settings.isEteSync1Account) {
                withContext(Dispatchers.IO) {
                    EtebaseLocalCache.clearUserCache(context, account.name)
                    SyncStatusStore.getInstance(context).removeAccount(account.name)

                    try {
                        val httpClient = HttpClient.Builder(context).build()
                        val etebase = EtebaseLocalCache.getEtebase(context, httpClient.okHttpClient, settings)
                        etebase.logout()
                    } catch (e: EtebaseException) {
                        // A failed remote logout must not prevent local account removal.
                        Logger.log.warning(e.toString())
                    } catch (e: InternalException) {
                        // Nor may a failure inside the native library.
                        Logger.log.warning(e.toString())
                    }
                }
            }

            accountManager.removeAccount(account, this@AccountActivity, { future ->
                try {
                    if (future.result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT))
                        finish()
                } catch (e: Exception) {
                    Logger.log.log(Level.SEVERE, "Couldn't remove account", e)
                }
            }, null)
        }
    }


    private fun requestSync() {
        requestSync(applicationContext, account)
        Snackbar.make(findViewById(R.id.parent), R.string.account_synchronizing_now, Snackbar.LENGTH_LONG).show()
    }

    companion object {
        val EXTRA_ACCOUNT = "account"
        private val HINT_VIEW_COLLECTION = "ViewCollection"

        private const val OPENTASKS_PACKAGE = "org.dmfs.tasks"
        private const val TASKS_ORG_PACKAGE = "org.tasks"
    }

}