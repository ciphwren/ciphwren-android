package com.ciphwren.android.ui.etebase

import android.accounts.Account
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.core.content.IntentCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.commit
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.etebase.client.CollectionManager
import com.etebase.client.EtebaseException
import com.etebase.client.ItemMetadata
import com.ciphwren.android.*
import com.ciphwren.android.log.Logger
import com.ciphwren.android.ui.BaseActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.logging.Level

class CollectionActivity() : BaseActivity() {
    private lateinit var account: Account
    private val model: AccountViewModel by viewModels()
    private val collectionModel: CollectionViewModel by viewModels()
    private val itemsModel: ItemsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        account = IntentCompat.getParcelableExtra(intent, EXTRA_ACCOUNT, Account::class.java)!!
        val colUid = intent.extras!!.getString(EXTRA_COLLECTION_UID)
        val colType = intent.extras!!.getString(EXTRA_COLLECTION_TYPE)

        setContentView(R.layout.etebase_fragment_activity)

        model.observeError(this) { showLoadError(it) }
        collectionModel.observeError(this) { showLoadError(it) }
        itemsModel.observeError(this) { showLoadError(it) }

        if (savedInstanceState == null) {
            model.loadAccount(this, account)
            if (colUid != null) {
                model.observe(this) {
                    collectionModel.loadCollection(it, colUid)
                    collectionModel.observe(this) { cachedCollection ->
                        itemsModel.loadItems(it, cachedCollection)
                    }
                }
                supportFragmentManager.commit {
                    replace(R.id.fragment_container, ViewCollectionFragment())
                }
            } else if (colType != null) {
                model.observe(this) {
                    lifecycleScope.launch {
                        val cachedCollection = withContext(Dispatchers.IO) {
                            val meta = ItemMetadata(name = "")
                            CachedCollection(it.colMgr.create(colType, meta, ByteArray(0)), meta, colType)
                        }
                        supportFragmentManager.commit {
                            replace(R.id.fragment_container, EditCollectionFragment.newInstance(cachedCollection, true))
                        }
                    }
                }
            }
        }

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    /** The collection can't be shown without its data on the phone: says why and closes the screen. */
    private fun showLoadError(message: String) {
        // after a rotation the error is delivered again while the restored dialog is still shown
        if (supportFragmentManager.findFragmentByTag(LoadErrorFragment.TAG) == null)
            LoadErrorFragment.newInstance(message).show(supportFragmentManager, LoadErrorFragment.TAG)
    }

    class LoadErrorFragment : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
                AlertDialog.Builder(requireActivity())
                        .setIcon(R.drawable.ic_error_dark)
                        .setTitle(R.string.loading_error_title)
                        .setMessage(getString(R.string.account_cache_unreadable, requireArguments().getString(ARG_MESSAGE)))
                        .setPositiveButton(android.R.string.ok) { _, _ -> requireActivity().finish() }
                        .create()

        override fun onCancel(dialog: DialogInterface) {
            super.onCancel(dialog)
            requireActivity().finish()
        }

        companion object {
            const val TAG = "loadError"
            private const val ARG_MESSAGE = "message"

            fun newInstance(message: String) = LoadErrorFragment().apply {
                arguments = Bundle(1).apply { putString(ARG_MESSAGE, message) }
            }
        }
    }

    companion object {
        private val EXTRA_ACCOUNT = "account"
        private val EXTRA_COLLECTION_UID = "collectionUid"
        private val EXTRA_COLLECTION_TYPE = "collectionType"

        fun newIntent(context: Context, account: Account, colUid: String): Intent {
            val intent = Intent(context, CollectionActivity::class.java)
            intent.putExtra(EXTRA_ACCOUNT, account)
            intent.putExtra(EXTRA_COLLECTION_UID, colUid)
            return intent
        }

        fun newCreateCollectionIntent(context: Context, account: Account, colType: String): Intent {
            val intent = Intent(context, CollectionActivity::class.java)
            intent.putExtra(EXTRA_ACCOUNT, account)
            intent.putExtra(EXTRA_COLLECTION_TYPE, colType)
            return intent
        }
    }
}

/** A view model whose loading can fail on the data cached on the phone (e.g. encrypted with other keys). */
abstract class CacheLoadingViewModel : ViewModel() {
    private val error = MutableLiveData<String>()

    /** Runs [load] in the background and passes its result to [onLoaded], or its failure to the error observer. */
    protected fun <T> loadInBackground(load: () -> T, onLoaded: (T) -> Unit) {
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { load() }
            } catch (e: EtebaseException) {
                Logger.log.log(Level.WARNING, "Couldn't load from the cache", e)
                error.value = e.localizedMessage ?: e.toString()
                return@launch
            }
            onLoaded(result)
        }
    }

    fun observeError(owner: LifecycleOwner, observer: (String) -> Unit) =
            error.observe(owner) { observer(it) }
}

class AccountViewModel : CacheLoadingViewModel() {
    private val holder = MutableLiveData<AccountHolder>()

    fun loadAccount(context: Context, account: Account) {
        val applicationContext = context.applicationContext
        loadInBackground({
            val settings = AccountSettings(applicationContext, account)
            val etebaseLocalCache = EtebaseLocalCache.getInstance(applicationContext, account.name)
            val httpClient = HttpClient.Builder(applicationContext).setForeground(true).build().okHttpClient
            val etebase = EtebaseLocalCache.getEtebase(applicationContext, httpClient, settings)
            val colMgr = etebase.collectionManager()
            AccountHolder(
                    account,
                    etebaseLocalCache,
                    etebase,
                    colMgr
            )
        }) { holder.value = it }
    }

    fun observe(owner: LifecycleOwner, observer: (AccountHolder) -> Unit) =
            holder.observe(owner) { observer(it) }

    val value: AccountHolder?
        get() = holder.value
}

data class AccountHolder(val account: Account, val etebaseLocalCache: EtebaseLocalCache, val etebase: com.etebase.client.Account, val colMgr: CollectionManager)

class CollectionViewModel : CacheLoadingViewModel() {
    private val collection = MutableLiveData<CachedCollection>()

    fun loadCollection(accountHolder: AccountHolder, colUid: String) {
        loadInBackground({
            val etebaseLocalCache = accountHolder.etebaseLocalCache
            synchronized(etebaseLocalCache) {
                etebaseLocalCache.collectionGet(accountHolder.colMgr, colUid)
            }
        }) { collection.value = it }
    }

    fun observe(owner: LifecycleOwner, observer: (CachedCollection) -> Unit) =
            collection.observe(owner) { observer(it) }

    val value: CachedCollection?
        get() = collection.value
}

class ItemsViewModel : CacheLoadingViewModel() {
    private val cachedItems = MutableLiveData<List<CachedItem>>()

    fun loadItems(accountCollectionHolder: AccountHolder, cachedCollection: CachedCollection) {
        loadInBackground({
            val col = cachedCollection.col
            val itemMgr = accountCollectionHolder.colMgr.itemManager(col)
            accountCollectionHolder.etebaseLocalCache.itemList(itemMgr, col.uid(), withDeleted = true)
        }) { cachedItems.value = it }
    }

    fun observe(owner: LifecycleOwner, observer: (List<CachedItem>) -> Unit) =
            cachedItems.observe(owner) { observer(it) }

    val value: List<CachedItem>?
        get() = cachedItems.value
}


class LoadingViewModel : ViewModel() {
    private val loading = MutableLiveData<Boolean>()

    fun setLoading(value: Boolean) {
        loading.value = value
    }

    fun observe(owner: LifecycleOwner, observer: (Boolean) -> Unit) =
            loading.observe(owner) { observer(it) }
}