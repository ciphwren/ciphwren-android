package com.ciphwren.android.ui.etebase

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.ListFragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.etebase.client.CollectionAccessLevel
import com.etebase.client.CollectionMember
import com.etebase.client.EtebaseException
import com.etebase.client.FetchOptions
import com.ciphwren.android.CachedCollection
import com.ciphwren.android.Constants
import com.ciphwren.android.R
import com.ciphwren.android.log.Logger
import com.ciphwren.android.ui.inflateFingerprintView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.*
import java.util.logging.Level

class CollectionMembersListFragment : ListFragment(), AdapterView.OnItemClickListener {
    private val model: AccountViewModel by activityViewModels()
    private val collectionModel: CollectionViewModel by activityViewModels()
    private val membersModel: CollectionMembersViewModel by viewModels()

    private var emptyTextView: TextView? = null
    private var fingerprintJob: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val view = inflater.inflate(R.layout.collection_members_list, container, false)

        //This is instead of setEmptyText() function because of Google bug
        //See: https://code.google.com/p/android/issues/detail?id=21742
        emptyTextView = view.findViewById<TextView>(android.R.id.empty)
        return view
    }

    private fun setListAdapterMembers(members: List<CollectionMember>) {
        val context = context
        if (context != null) {
            val listAdapter = MembersListAdapter(context)
            setListAdapter(listAdapter)

            listAdapter.addAll(members)

            emptyTextView!!.setText(R.string.collection_members_list_empty)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        model.observe(this) {
            collectionModel.observe(this) { cachedCollection ->
                membersModel.loadMembers(it, cachedCollection)
            }
        }

        membersModel.observe(this) {
            setListAdapterMembers(it)
        }

        listView.onItemClickListener = this
    }

    override fun onDestroyView() {
        super.onDestroyView()

        membersModel.cancelLoad()
    }

    override fun onItemClick(parent: AdapterView<*>, view: View, position: Int, id: Long) {
        // Ignore taps while a member's profile is being fetched.
        if (fingerprintJob?.isActive == true) return
        val member = listAdapter?.getItem(position) as CollectionMember
        val accountHolder = model.value ?: return

        val progress = AlertDialog.Builder(requireActivity())
                .setTitle(R.string.trust_fingerprint_title)
                .setMessage(R.string.please_wait)
                .setView(ProgressBar(requireContext()))
                .setOnCancelListener { fingerprintJob?.cancel() }
                .show()
        fingerprintJob = viewLifecycleOwner.lifecycleScope.launch {
            val pubkey = try {
                withContext(Dispatchers.IO) {
                    accountHolder.etebase.invitationManager().fetchUserProfile(member.username).pubkey
                }
            } catch (e: EtebaseException) {
                Logger.log.log(Level.WARNING, "Couldn't fetch the profile of a collection member", e)
                val dialog = AlertDialog.Builder(requireActivity())
                        .setIcon(R.drawable.ic_error_dark)
                        .setTitle(R.string.fingerprint_error)
                        .setMessage(e.localizedMessage)
                        .setPositiveButton(android.R.string.ok) { _, _ -> }
                addRemoveButton(dialog, member)
                dialog.show()
                return@launch
            } finally {
                progress.dismiss()
            }
            showMemberFingerprint(member, pubkey)
        }
    }

    private fun showMemberFingerprint(member: CollectionMember, pubkey: ByteArray) {
        val dialog = AlertDialog.Builder(requireActivity())
                .setIcon(R.drawable.ic_fingerprint_dark)
                .setTitle(R.string.trust_fingerprint_title)
                .setView(inflateFingerprintView(requireContext(), pubkey, getString(R.string.trust_fingerprint_body, member.username)))
                .setPositiveButton(android.R.string.ok) { _, _ -> }
        addRemoveButton(dialog, member)
        dialog.show()
    }

    private fun addRemoveButton(dialog: AlertDialog.Builder, member: CollectionMember) {
        // Removing admins is not supported.
        if (member.accessLevel != CollectionAccessLevel.ADMIN)
            dialog.setNegativeButton(R.string.collection_members_remove_title) { _, _ -> confirmRemove(member) }
    }

    private fun confirmRemove(member: CollectionMember) {
        AlertDialog.Builder(requireActivity())
                .setIcon(R.drawable.ic_info_dark)
                .setTitle(R.string.collection_members_remove_title)
                .setMessage(getString(R.string.collection_members_remove, member.username))
                .setNeutralButton(R.string.navigation_drawer_faq) { _, _ ->
                    startActivity(Intent(Intent.ACTION_VIEW, Constants.revokeAccessUri))
                }
                .setPositiveButton(android.R.string.yes) { dialog, which ->
                    membersModel.removeMember(model.value!!, collectionModel.value!!, member.username)
                }
                .setNegativeButton(android.R.string.no) { dialog, which -> }.show()
    }

    internal inner class MembersListAdapter(context: Context) : ArrayAdapter<CollectionMember>(context, R.layout.collection_members_list_item) {

        override fun getView(position: Int, _v: View?, parent: ViewGroup): View {
            var v = _v
            if (v == null)
                v = LayoutInflater.from(context).inflate(R.layout.collection_members_list_item, parent, false)

            val member = getItem(position)

            val tv = v!!.findViewById<View>(R.id.title) as TextView
            tv.text = member!!.username

            // FIXME: Also mark admins
            val readOnly = v.findViewById<View>(R.id.read_only)
            readOnly.visibility = if (member.accessLevel == CollectionAccessLevel.READ_ONLY) View.VISIBLE else View.GONE

            return v
        }
    }
}

class CollectionMembersViewModel : ViewModel() {
    private val members = MutableLiveData<List<CollectionMember>>()
    private var asyncTask: Job? = null

    fun loadMembers(accountCollectionHolder: AccountHolder, cachedCollection: CachedCollection) {
        asyncTask = viewModelScope.launch {
            val ret = withContext(Dispatchers.IO) {
                val result = LinkedList<CollectionMember>()
                val col = cachedCollection.col
                val memberManager = accountCollectionHolder.colMgr.memberManager(col)
                var iterator: String? = null
                var done = false
                while (!done) {
                    val chunk = memberManager.list(FetchOptions(iterator = iterator, limit = 30u))
                    iterator = chunk.iterator
                    done = chunk.done

                    result.addAll(chunk.data)
                }
                result
            }
            members.value = ret
        }
    }

    fun removeMember(accountCollectionHolder: AccountHolder, cachedCollection: CachedCollection, username: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val col = cachedCollection.col
                val memberManager = accountCollectionHolder.colMgr.memberManager(col)
                memberManager.remove(username)
            }
            val ret = members.value!!.filter { it.username != username }
            members.value = ret
        }
    }

    fun cancelLoad() {
        asyncTask?.cancel()
    }

    fun observe(owner: LifecycleOwner, observer: (List<CollectionMember>) -> Unit) =
            members.observe(owner) { observer(it) }
}