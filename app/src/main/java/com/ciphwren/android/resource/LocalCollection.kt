/*
 * Copyright © 2013 – 2015 Ricki Hirner (bitfire web engineering).
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v3.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/gpl.html
 */

package com.ciphwren.android.resource

interface LocalCollection<out T: LocalResource<*>> {
    val url: String?

    /** How far this local collection has fetched from the server, kept with the collection itself:
     * a task list in another tasks app, or a calendar made again, has to start from the beginning. */
    var stoken: String?

    fun findDeleted(): List<T>
    fun findDirty(limit: Int? = null): List<T>
    fun findWithoutFileName(): List<T>
    fun findAll(): List<T>

    fun findByUid(uid: String): T?
    fun findByFilename(filename: String): T?

    /** Deletes the copies of items that are here more than once; see [deleteDuplicateRows]. */
    fun deleteDuplicates(): Int

    fun count(): Long
}
