package com.ciphwren.android.ui.etebase

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.commit
import androidx.fragment.app.viewModels
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ciphwren.android.CachedCollection
import com.ciphwren.android.CachedItem
import com.ciphwren.android.R
import com.ciphwren.android.databinding.ItemHistoryBinding
import com.ciphwren.android.databinding.ItemHistoryEntryBinding
import com.ciphwren.android.databinding.ItemHistoryStatusBinding
import com.ciphwren.android.details.Change
import com.ciphwren.android.details.describeChanges
import com.ciphwren.android.log.Logger
import com.etebase.client.EtebaseException
import com.etebase.client.FetchOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.logging.Level

/**
 * The versions of an item, newest first, each with what changed from the version before it.
 * Versions are loaded from the server page by page while scrolling.
 */
class ItemHistoryFragment : Fragment() {
    private val model: AccountViewModel by activityViewModels()
    private val historyModel: HistoryViewModel by viewModels()

    /** set by [newInstance]; kept across recreation by [retainArgs] */
    private var initialArgs: Pair<CachedCollection, CachedItem>? = null
    private var args: Pair<CachedCollection, CachedItem>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        args = retainArgs(initialArgs)
        if (args == null)
            // the process was killed: the decrypted item is gone
            activity?.finish()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? =
        if (args == null) null else ItemHistoryBinding.inflate(inflater, container, false).root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val binding = ItemHistoryBinding.bind(view)
        val (cachedCollection, cachedItem) = requireNotNull(args)
        historyModel.start(model.value!!, cachedCollection, cachedItem)

        val formatter = ItemDetailsFormatter(requireContext())
        val adapter = HistoryAdapter(formatter, onRetry = { historyModel.loadMore() }) { revision ->
            parentFragment?.parentFragmentManager?.commit {
                replace(R.id.fragment_container, ItemVersionFragment.newInstance(cachedCollection, revision))
                addToBackStack(null)
            }
        }
        val layoutManager = LinearLayoutManager(requireContext())
        binding.list.layoutManager = layoutManager
        binding.list.adapter = adapter

        fun loadMoreIfAtEnd() {
            if (layoutManager.findLastVisibleItemPosition() >= adapter.itemCount - LOAD_AHEAD)
                historyModel.loadMoreIfIdle()
        }
        binding.list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = loadMoreIfAtEnd()
        })
        binding.status.retry.setOnClickListener { historyModel.loadMore() }

        historyModel.state.observe(viewLifecycleOwner) { state ->
            val empty = state.entries.isEmpty()
            binding.list.visibility = if (empty) View.GONE else View.VISIBLE
            binding.status.root.visibility = if (empty) View.VISIBLE else View.GONE
            if (empty)
                bindStatus(binding.status, state.status)
            adapter.submit(state)
            // a short page leaves the end of the list on screen: load on without scrolling
            if (!empty)
                binding.list.post { loadMoreIfAtEnd() }
        }
    }

    private class EntryHolder(val binding: ItemHistoryEntryBinding) : RecyclerView.ViewHolder(binding.root)
    private class StatusHolder(val binding: ItemHistoryStatusBinding) : RecyclerView.ViewHolder(binding.root)

    private class HistoryAdapter(
        private val formatter: ItemDetailsFormatter,
        private val onRetry: () -> Unit,
        private val onClick: (CachedItem) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var entries: List<HistoryViewModel.Entry> = emptyList()
        /** shown as the last row, unless everything is loaded */
        private var status: HistoryViewModel.Status = HistoryViewModel.Status.Done

        /** Entries only grow at the end ([HistoryViewModel] appends pages). */
        fun submit(state: HistoryViewModel.State) {
            val oldCount = entries.size
            val hadStatusRow = hasStatusRow
            entries = state.entries
            status = state.status
            val added = entries.size - oldCount
            when {
                hadStatusRow && hasStatusRow -> {
                    notifyItemRangeInserted(oldCount, added)
                    notifyItemChanged(entries.size)
                }
                hadStatusRow -> {
                    notifyItemRemoved(oldCount)
                    notifyItemRangeInserted(oldCount, added)
                }
                else -> notifyItemRangeInserted(oldCount, added + if (hasStatusRow) 1 else 0)
            }
        }

        private val hasStatusRow get() = status != HistoryViewModel.Status.Done && status != HistoryViewModel.Status.Idle

        override fun getItemCount() = entries.size + if (hasStatusRow) 1 else 0

        override fun getItemViewType(position: Int) = if (position < entries.size) TYPE_ENTRY else TYPE_STATUS

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_ENTRY)
                EntryHolder(ItemHistoryEntryBinding.inflate(inflater, parent, false))
            else
                StatusHolder(ItemHistoryStatusBinding.inflate(inflater, parent, false)).also {
                    it.binding.retry.setOnClickListener { onRetry() }
                }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is EntryHolder -> {
                    val entry = entries[position]
                    val context = holder.binding.root.context
                    holder.binding.time.text = entry.revision.meta.mtime?.let { formatter.versionTime(it) }
                        ?: context.getString(R.string.item_history_unknown_time)
                    holder.binding.changes.text =
                        if (entry.changes.isEmpty())
                            context.getString(R.string.item_history_no_changes)
                        else
                            entry.changes.joinToString("\n") { formatter.change(it) }
                    holder.binding.root.setOnClickListener { onClick(entry.revision) }
                }
                is StatusHolder -> bindStatus(holder.binding, status)
            }
        }
    }

    companion object {
        private const val TYPE_ENTRY = 0
        private const val TYPE_STATUS = 1

        /** load the next page when the last this many rows are on screen */
        private const val LOAD_AHEAD = 5

        fun newInstance(cachedCollection: CachedCollection, cachedItem: CachedItem): ItemHistoryFragment {
            val ret = ItemHistoryFragment()
            ret.initialArgs = Pair(cachedCollection, cachedItem)
            return ret
        }

        private fun bindStatus(binding: ItemHistoryStatusBinding, status: HistoryViewModel.Status) {
            val failed = status as? HistoryViewModel.Status.Failed
            binding.progress.visibility = if (status == HistoryViewModel.Status.Loading) View.VISIBLE else View.GONE
            binding.message.visibility = if (failed != null) View.VISIBLE else View.GONE
            binding.retry.visibility = binding.message.visibility
            if (failed != null) {
                val context = binding.root.context
                binding.message.text =
                    if (failed.offline)
                        context.getString(R.string.item_history_offline)
                    else
                        context.getString(R.string.item_history_error, failed.message.orEmpty())
            }
        }
    }
}


/**
 * Loads the versions of an item page by page and describes each one against the version before
 * it. A version is shown once the one before it is loaded (the last of a page waits for the
 * next page); the oldest version is "created".
 */
class HistoryViewModel : ViewModel() {

    data class Entry(val revision: CachedItem, val changes: List<Change>)

    sealed interface Status {
        /** more pages to load */
        data object Idle : Status
        data object Loading : Status
        data object Done : Status
        /** [offline]: no connection to the server; otherwise [message] says what went wrong */
        data class Failed(val offline: Boolean, val message: String?) : Status
    }

    data class State(val entries: List<Entry>, val status: Status)

    private val _state = MutableLiveData<State>()
    val state: LiveData<State> get() = _state

    private lateinit var accountHolder: AccountHolder
    private lateinit var cachedCollection: CachedCollection
    private lateinit var cachedItem: CachedItem

    /** newest first, as the server sends them */
    private val revisions = mutableListOf<CachedItem>()
    private val entries = mutableListOf<Entry>()
    private var iterator: String? = null
    private var status: Status = Status.Idle
    private var loading: Job? = null

    /** Starts loading; does nothing when already started (after a configuration change). */
    fun start(accountHolder: AccountHolder, cachedCollection: CachedCollection, cachedItem: CachedItem) {
        if (::cachedItem.isInitialized)
            return
        this.accountHolder = accountHolder
        this.cachedCollection = cachedCollection
        this.cachedItem = cachedItem
        loadMore()
    }

    /** Loads the next page, unless the last load failed (then it waits for [loadMore]). */
    fun loadMoreIfIdle() {
        if (status == Status.Idle)
            loadMore()
    }

    /** Loads the next page. */
    fun loadMore() {
        if (status == Status.Done || loading?.isActive == true)
            return
        publish(Status.Loading)
        val known = revisions.toList()
        val described = entries.size
        val from = iterator
        loading = viewModelScope.launch {
            val page = try {
                withContext(Dispatchers.IO) { loadPage(known, described, from) }
            } catch (e: EtebaseException) {
                Logger.log.log(Level.WARNING, "Couldn't load item history", e)
                publish(Status.Failed(e is EtebaseException.Connection, e.message))
                return@launch
            }
            revisions += page.revisions
            entries += page.entries
            iterator = page.iterator
            when {
                page.done -> publish(Status.Done)
                // a page whose only version waits for the next page shows nothing new: load on
                page.entries.isEmpty() -> {
                    status = Status.Idle
                    // this job is finishing
                    loading = null
                    loadMore()
                }
                else -> publish(Status.Idle)
            }
        }
    }

    private class Page(val revisions: List<CachedItem>, val entries: List<Entry>, val iterator: String?, val done: Boolean)

    /**
     * Fetches the page after [from] and describes the versions that can be described now: those
     * after the first [described] of [known] plus the page, whose older version is loaded.
     */
    private fun loadPage(known: List<CachedItem>, described: Int, from: String?): Page {
        val itemManager = accountHolder.colMgr.itemManager(cachedCollection.col)
        val chunk = itemManager.itemRevisions(cachedItem.item, FetchOptions(iterator = from, limit = PAGE_SIZE))
        val page = chunk.data.map { CachedItem(it, it.meta(), String(it.content(), Charsets.UTF_8)) }
        val all = known + page

        val type = ItemDetailsFragment.itemType(cachedCollection.collectionType)
        val describable = if (chunk.done) all.size else all.size - 1
        val newEntries = (described until describable).map { i ->
            val revision = all[i]
            val older = all.getOrNull(i + 1)?.content
            val changes = if (type != null)
                describeChanges(type, older, revision.content, revision.item.isDeleted())
            else
                // not an event, task or contact: say only what happened
                describeUnknown(older, revision)
            Entry(revision, changes)
        }
        return Page(page, newEntries, chunk.iterator, chunk.done)
    }

    private fun describeUnknown(older: String?, revision: CachedItem): List<Change> =
        when {
            revision.item.isDeleted() -> listOf(Change(Change.Field.ITEM, Change.Kind.REMOVED))
            older == null -> listOf(Change(Change.Field.ITEM, Change.Kind.ADDED))
            older != revision.content -> listOf(Change(Change.Field.OTHER, Change.Kind.CHANGED))
            else -> emptyList()
        }

    private fun publish(newStatus: Status) {
        status = newStatus
        _state.value = State(entries.toList(), newStatus)
    }

    private companion object {
        const val PAGE_SIZE = 30uL
    }
}
