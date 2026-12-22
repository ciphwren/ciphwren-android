package com.ciphwren.android.ui.etebase

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.ciphwren.android.CachedItem
import com.ciphwren.android.Constants
import com.ciphwren.android.databinding.ItemDetailsBinding
import com.ciphwren.android.databinding.ItemDetailsRowBinding
import com.ciphwren.android.details.ContactDetails
import com.ciphwren.android.details.EventDetails
import com.ciphwren.android.details.InvalidItemException
import com.ciphwren.android.details.ItemDetails
import com.ciphwren.android.details.TaskDetails
import com.ciphwren.android.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.logging.Level

/**
 * Shows everything an event, task or contact holds, read from its decrypted content.
 * Inside [CollectionItemFragment], it tells it whether the event can be sent as an invitation.
 */
class ItemDetailsFragment : Fragment() {
    private val itemsModel: ItemsViewModel by activityViewModels()

    private data class Args(val collectionType: String, val content: String)

    /** set by [newInstance]; kept across recreation by [retainArgs] */
    private var initialArgs: Args? = null
    private var args: Args? = null

    private class Shown(val details: ItemDetailsFormatter.Formatted, val photo: Bitmap?, val canInvite: Boolean)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        args = retainArgs(initialArgs)
        if (args == null)
            // the process was killed: the decrypted item is gone
            activity?.finish()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? =
        if (args == null) null else ItemDetailsBinding.inflate(inflater, container, false).root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val binding = ItemDetailsBinding.bind(view)
        val context = requireContext()
        val args = requireNotNull(args)
        val type = itemType(args.collectionType)
        // the items of the collection: groups of a contact, names of a group's members
        val items = itemsModel.value.orEmpty()

        viewLifecycleOwner.lifecycleScope.launch {
            val shown = withContext(Dispatchers.IO) {
                type?.let { read(context, it, args.content, items) }
            }
            show(binding, shown)
        }
    }

    private fun show(binding: ItemDetailsBinding, shown: Shown?) {
        binding.loading.visibility = View.GONE
        if (shown == null) {
            binding.error.visibility = View.VISIBLE
            return
        }

        val title = shown.details.title
        binding.title.text = title
        binding.title.visibility = if (title == null) View.GONE else View.VISIBLE
        shown.photo?.let {
            binding.photo.setImageBitmap(it)
            binding.photo.visibility = View.VISIBLE
        }
        if (title == null && shown.photo == null)
            binding.header.visibility = View.GONE

        for (row in shown.details.rows) {
            val rowBinding = ItemDetailsRowBinding.inflate(layoutInflater, binding.rows, true)
            rowBinding.label.text = row.label
            rowBinding.value.text = row.value
            row.note?.let {
                rowBinding.note.text = it
                rowBinding.note.visibility = View.VISIBLE
            }
        }
        binding.content.visibility = View.VISIBLE

        (parentFragment as? CollectionItemFragment)?.allowSendEmail(shown.canInvite)
    }

    private fun read(context: Context, type: ItemDetails.Type, content: String, items: List<CachedItem>): Shown? {
        val details = try {
            ItemDetails.parse(type, content)
        } catch (e: InvalidItemException) {
            Logger.log.log(Level.WARNING, "Couldn't read item", e)
            return null
        }
        val formatter = ItemDetailsFormatter(context)
        return when (details) {
            is EventDetails -> Shown(formatter.event(details), null, details.attendees.isNotEmpty())
            is TaskDetails -> Shown(formatter.task(details), null, false)
            is ContactDetails -> {
                val others = items.filterNot { it.item.isDeleted() }.map { it.content }.asSequence()
                val groups = details.uid?.takeUnless { details.isGroup }
                    ?.let { ContactDetails.groupsContaining(it, others) }
                    .orEmpty()
                val memberNames = ContactDetails.namesByUid(details.members, others)
                Shown(formatter.contact(details, groups, memberNames), details.photo?.let { decodePhoto(it.bytes) }, false)
            }
        }
    }

    /** Decodes a contact photo, scaled down to at most about [MAX_PHOTO_SIZE] pixels. */
    private fun decodePhoto(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= MAX_PHOTO_SIZE && bounds.outHeight / (sampleSize * 2) >= MAX_PHOTO_SIZE)
            sampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }

    companion object {
        private const val MAX_PHOTO_SIZE = 512

        fun newInstance(collectionType: String, content: String): ItemDetailsFragment {
            val ret = ItemDetailsFragment()
            ret.initialArgs = Args(collectionType, content)
            return ret
        }

        fun itemType(collectionType: String): ItemDetails.Type? =
            when (collectionType) {
                Constants.ETEBASE_TYPE_CALENDAR -> ItemDetails.Type.EVENT
                Constants.ETEBASE_TYPE_TASKS -> ItemDetails.Type.TASK
                Constants.ETEBASE_TYPE_ADDRESS_BOOK -> ItemDetails.Type.CONTACT
                else -> null
            }
    }
}
