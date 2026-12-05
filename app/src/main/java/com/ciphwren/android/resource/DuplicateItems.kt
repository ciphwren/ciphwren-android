package com.ciphwren.android.resource

import android.content.ContentProviderClient
import android.net.Uri
import java.util.LinkedList

/**
 * Deletes the rows that have the same file name (server item) as another one, so that each item is
 * on the phone once. Before 3.0.4, two syncs of a collection could run at once and both add an
 * item they downloaded.
 *
 * Of each item's copies it keeps one that's changed here and not deleted, else one that isn't
 * deleted (the oldest), so a change made in a copy is still uploaded, and deleting a copy (likely
 * the user removing what they saw as a duplicate) doesn't delete the item on the server. Only when
 * every copy is deleted is the deletion kept. [uri] must be a sync adapter URI, so that the rows
 * are removed, not marked as deleted.
 *
 * @return how many rows were deleted
 */
internal fun deleteDuplicateRows(
    provider: ContentProviderClient, uri: Uri,
    idColumn: String, fileNameColumn: String, dirtyColumn: String, deletedColumn: String,
    where: String, whereArgs: Array<String>?
): Int {
    // File name → id and rank (2 changed, 1 unchanged, 0 deleted) of the copy kept so far
    val kept = HashMap<String, Pair<Long, Int>>()
    val extra = LinkedList<Long>()
    provider.query(uri, arrayOf(idColumn, fileNameColumn, dirtyColumn, deletedColumn),
            "($where) AND $fileNameColumn IS NOT NULL", whereArgs, "$idColumn ASC")?.use { cursor ->
        while (cursor.moveToNext()) {
            val id = cursor.getLong(0)
            val fileName = cursor.getString(1)
            val rank = when {
                cursor.getInt(3) != 0 -> 0
                cursor.getInt(2) != 0 -> 2
                else -> 1
            }
            val previous = kept[fileName]
            if (previous == null) {
                kept[fileName] = Pair(id, rank)
            } else if (rank > previous.second) {
                extra += previous.first
                kept[fileName] = Pair(id, rank)
            } else {
                extra += id
            }
        }
    }
    for (id in extra)
        provider.delete(uri, "$idColumn=?", arrayOf(id.toString()))
    return extra.size
}
