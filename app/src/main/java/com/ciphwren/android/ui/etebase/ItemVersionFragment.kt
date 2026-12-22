package com.ciphwren.android.ui.etebase

import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import com.ciphwren.android.CachedCollection
import com.ciphwren.android.CachedItem
import com.ciphwren.android.R
import com.ciphwren.android.ui.BaseActivity

/**
 * One version of an item, opened from its history: the details of that version, with
 * "Restore this version" and "Show source" in the menu.
 */
class ItemVersionFragment : Fragment(), MenuProvider {
    private val model: AccountViewModel by activityViewModels()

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
        if (args == null) null else inflater.inflate(R.layout.item_version, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val (cachedCollection, revision) = requireNotNull(args)
        if (childFragmentManager.findFragmentById(R.id.version_details) == null)
            childFragmentManager.commit {
                replace(R.id.version_details, ItemDetailsFragment.newInstance(cachedCollection.collectionType, revision.content))
            }
        val formatter = ItemDetailsFormatter(requireContext())
        (activity as? BaseActivity)?.supportActionBar?.subtitle =
            revision.meta.mtime?.let { formatter.versionTime(it) } ?: getString(R.string.item_history_unknown_time)
        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    override fun onDestroyView() {
        (activity as? BaseActivity)?.supportActionBar?.subtitle = null
        super.onDestroyView()
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.item_version, menu)
    }

    override fun onPrepareMenu(menu: Menu) {
        // a deleted version has no content to restore
        menu.findItem(R.id.on_restore_version)?.isVisible = args?.second?.item?.isDeleted() == false
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        val (cachedCollection, revision) = requireNotNull(args)
        when (menuItem.itemId) {
            R.id.on_restore_version ->
                restoreItem(requireContext(), model.value!!.account, cachedCollection, revision.content)
            R.id.on_show_version_source ->
                parentFragmentManager.commit {
                    replace(R.id.fragment_container, TextFragment.newInstance(revision.content))
                    addToBackStack(null)
                }
            else -> return false
        }
        return true
    }

    companion object {
        fun newInstance(cachedCollection: CachedCollection, revision: CachedItem): ItemVersionFragment {
            val ret = ItemVersionFragment()
            ret.initialArgs = Pair(cachedCollection, revision)
            return ret
        }
    }
}
