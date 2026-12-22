package com.ciphwren.android.ui.etebase

import android.accounts.Account
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.view.*
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import at.bitfire.ical4android.Event
import at.bitfire.ical4android.Task
import at.bitfire.ical4android.TaskProvider
import at.bitfire.vcard4android.Contact
import com.ciphwren.android.CachedCollection
import com.ciphwren.android.CachedItem
import com.ciphwren.android.Constants
import com.ciphwren.android.R
import com.ciphwren.android.resource.*
import com.ciphwren.android.ui.BaseActivity
import com.ciphwren.android.utils.EventEmailInvitation
import com.ciphwren.android.utils.TaskProviderHandling
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.StringReader

class CollectionItemFragment : Fragment(), MenuProvider {
    private val model: AccountViewModel by activityViewModels()
    private val collectionModel: CollectionViewModel by activityViewModels()

    /** set by [newInstance]; kept across recreation by [retainArgs] */
    private var initialItem: CachedItem? = null
    private lateinit var cachedItem: CachedItem

    /** whether the event has attendees, so that an invitation can be sent */
    private var canSendInvitation = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val item = retainArgs(initialItem)
        if (item != null)
            cachedItem = item
        else
            // the process was killed: the decrypted item is gone
            activity?.finish()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        if (!::cachedItem.isInitialized)
            return null
        val ret = inflater.inflate(R.layout.journal_item_activity, container, false)

        collectionModel.observe(viewLifecycleOwner) {
            (activity as? BaseActivity?)?.supportActionBar?.title = it.meta.name
            if (container != null) {
                initUi(inflater, ret, it)
            }
        }

        return ret
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    private fun initUi(inflater: LayoutInflater, v: View, cachedCollection: CachedCollection) {
        val viewPager = v.findViewById<ViewPager2>(R.id.viewpager)
        viewPager.adapter = TabsAdapter(this, cachedCollection, cachedItem)

        val tabLayout = v.findViewById<TabLayout>(R.id.tabs)
        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = getString(when (position) {
                0 -> R.string.journal_item_tab_details
                else -> R.string.journal_item_tab_revisions
            })
        }.attach()

        v.findViewById<View>(R.id.journal_list_item).visibility = View.GONE
    }

    fun allowSendEmail(allow: Boolean) {
        canSendInvitation = allow
        activity?.invalidateMenu()
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.collection_item_fragment, menu)
    }

    override fun onPrepareMenu(menu: Menu) {
        menu.setGroupVisible(R.id.journal_item_menu_event_invite, canSendInvitation)
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        val accountHolder = model.value!!
        when (menuItem.itemId) {
            R.id.on_send_event_invite -> {
                sendInvitation(accountHolder.account)
            }
            R.id.on_restore_item -> {
                restoreItem(accountHolder)
            }
            R.id.on_show_source -> {
                parentFragmentManager.commit {
                    replace(R.id.fragment_container, TextFragment.newInstance(cachedItem.content))
                    addToBackStack(null)
                }
            }
            else -> return false
        }
        return true
    }

    private fun sendInvitation(account: Account) {
        val context = requireContext()
        val content = cachedItem.content
        viewLifecycleOwner.lifecycleScope.launch {
            val event = withContext(Dispatchers.IO) {
                Event.eventsFromReader(StringReader(content))[0]
            }
            EventEmailInvitation(context, account).createIntent(event, content)?.let { startActivity(it) }
        }
    }

    fun restoreItem(accountHolder: AccountHolder) {
        // FIXME: This code makes the assumption that providers are all available. May not be true for tasks, and potentially others too.
        val context = requireContext()
        val account = accountHolder.account
        val cachedCol = collectionModel.value!!
        when (cachedCol.collectionType) {
            Constants.ETEBASE_TYPE_CALENDAR -> {
                val provider = context.contentResolver.acquireContentProviderClient(CalendarContract.CONTENT_URI)!!
                val localCalendar = LocalCalendar.findByName(account, provider, LocalCalendar.Factory, cachedCol.col.uid())!!
                val event = Event.eventsFromReader(StringReader(cachedItem.content))[0]
                var localEvent = localCalendar.findByUid(event.uid!!)
                if (localEvent != null) {
                    localEvent.updateAsDirty(event)
                } else {
                    localEvent = LocalEvent(localCalendar, event, event.uid, null)
                    localEvent.addAsDirty()
                }
            }
            Constants.ETEBASE_TYPE_TASKS -> {
                TaskProviderHandling.getWantedTaskSyncProvider(context)?.let {
                    val provider = TaskProvider.acquire(context, it)!!
                    val localTaskList = LocalTaskList.findByName(account, provider, LocalTaskList.Factory, cachedCol.col.uid())!!
                    val task = Task.tasksFromReader(StringReader(cachedItem.content))[0]
                    var localTask = localTaskList.findByUid(task.uid!!)
                    if (localTask != null) {
                        localTask.updateAsDirty(task)
                    } else {
                        localTask = LocalTask(localTaskList, task, task.uid, null)
                        localTask.addAsDirty()
                    }
                }
            }
            Constants.ETEBASE_TYPE_ADDRESS_BOOK -> {
                val provider = context.contentResolver.acquireContentProviderClient(ContactsContract.RawContacts.CONTENT_URI)!!
                val localAddressBook = LocalAddressBook.findByUid(context, provider, account, cachedCol.col.uid())!!
                val contact = Contact.fromReader(StringReader(cachedItem.content), null)[0]
                if (contact.group) {
                    // FIXME: not currently supported
                } else {
                    var localContact = localAddressBook.findByUid(contact.uid!!) as LocalContact?
                    if (localContact != null) {
                        localContact.updateAsDirty(contact)
                    } else {
                        localContact = LocalContact(localAddressBook, contact, contact.uid, null)
                        localContact.createAsDirty()
                    }
                }
            }
        }

        val dialog = AlertDialog.Builder(context)
                .setTitle(R.string.journal_item_restore_action)
                .setIcon(R.drawable.ic_restore_black)
                .setMessage(R.string.journal_item_restore_dialog_body)
                .setPositiveButton(android.R.string.ok) { dialog, which ->
                    // dismiss
                }
                .create()
        dialog.show()
    }

    companion object {
        fun newInstance(cachedItem: CachedItem): CollectionItemFragment {
            val ret = CollectionItemFragment()
            ret.initialItem = cachedItem
            return ret
        }
    }
}

private class TabsAdapter(mainFragment: Fragment, private val cachedCollection: CachedCollection, private val cachedItem: CachedItem) : FragmentStateAdapter(mainFragment) {

    override fun getItemCount(): Int = 2

    override fun createFragment(position: Int): Fragment =
        if (position == 0)
            ItemDetailsFragment.newInstance(cachedCollection.collectionType, cachedItem.content)
        else
            ItemRevisionsListFragment.newInstance(cachedCollection, cachedItem)
}


class TextFragment : Fragment() {
    /** set by [newInstance]; kept across recreation by [retainArgs] */
    private var initialContent: String? = null
    private lateinit var content: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val retained = retainArgs(initialContent)
        if (retained != null)
            content = retained
        else
            activity?.finish()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        if (!::content.isInitialized)
            return null
        val v = inflater.inflate(R.layout.text_fragment, container, false)

        val tv = v.findViewById<View>(R.id.content) as TextView

        tv.text = content

        return v
    }

    companion object {
        fun newInstance(content: String): TextFragment {
            val ret = TextFragment()
            ret.initialContent = content
            return ret
        }
    }
}
