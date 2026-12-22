package com.ciphwren.android.details

/**
 * One difference between two versions of an item.
 *
 * [old] and [new] are model values of the field ([old] is `null` for [Kind.ADDED], [new] for
 * [Kind.REMOVED]):
 * - [Field.ITEM]: none; [Kind.ADDED] is "created", [Kind.REMOVED] is "deleted"
 * - [Field.OTHER]: none, always [Kind.CHANGED]
 * - texts ([Field.TITLE], [Field.LOCATION], [Field.DESCRIPTION], [Field.NAME], [Field.NICKNAME],
 *   [Field.ORGANIZATION], [Field.JOB_TITLE], [Field.ROLE], [Field.NOTE], [Field.GROUP],
 *   [Field.MEMBER]): [String]
 * - [Field.START], [Field.END], [Field.DUE]: [ItemTime]; [Field.COMPLETED]: [java.time.Instant]
 * - [Field.ALL_DAY]: [Boolean]; [Field.TIME_ZONE] (of the start), [Field.END_TIME_ZONE],
 *   [Field.DUE_TIME_ZONE]: the TZID as written, "UTC", or `null` for a floating time
 * - [Field.REPEAT]: [Repeat]; [Field.REMINDER]: [Reminder]
 * - [Field.STATUS]: [EventDetails.Status] or [TaskDetails.Status]; [Field.PRIORITY]:
 *   [TaskDetails.Priority]; [Field.PROGRESS]: [Int]
 * - [Field.ORGANIZER]: [Person]; [Field.ATTENDEE]: [EventDetails.Attendee]
 * - [Field.PHOTO]: [ContactDetails.Photo]; [Field.BIRTHDAY], [Field.ANNIVERSARY]:
 *   [ContactDetails.ContactDate]
 * - [Field.PHONE], [Field.EMAIL], [Field.ADDRESS], [Field.WEBSITE], [Field.MESSENGER],
 *   [Field.RELATION]: [ContactDetails.Labeled]
 */
data class Change(val field: Field, val kind: Kind, val old: Any? = null, val new: Any? = null) {

    enum class Field {
        ITEM,
        TITLE, ALL_DAY, START, END, TIME_ZONE, END_TIME_ZONE, DUE, DUE_TIME_ZONE, COMPLETED, REPEAT, LOCATION, STATUS,
        PROGRESS, PRIORITY,
        REMINDER, ORGANIZER, ATTENDEE, DESCRIPTION,
        NAME, NICKNAME, PHOTO, PHONE, EMAIL, ADDRESS, WEBSITE, MESSENGER, ORGANIZATION, JOB_TITLE, ROLE,
        BIRTHDAY, ANNIVERSARY, RELATION, NOTE, GROUP, MEMBER,
        OTHER
    }

    enum class Kind { ADDED, REMOVED, CHANGED }
}

/**
 * What changed from [older] to [newer], two decrypted versions of an item of the given type.
 *
 * [older] `null` means [newer] is the first version ("created"); [newerDeleted] means [newer]
 * deleted the item. Multi-value fields (reminders, attendees, phones, …) are compared as sets.
 * Changes only in properties that say nothing to a person (`DTSTAMP`, `SEQUENCE`, `PRODID`,
 * `REV`, `LAST-MODIFIED`) give no change; changes in properties the model doesn't read give one
 * [Change.Field.OTHER] change. A version that can't be read is compared as text, so the result
 * is at most that [Change.Field.OTHER] change.
 */
fun describeChanges(type: ItemDetails.Type, older: String?, newer: String?, newerDeleted: Boolean): List<Change> {
    if (newerDeleted)
        return listOf(Change(Change.Field.ITEM, Change.Kind.REMOVED))
    if (older == null || newer == null)
        return listOf(Change(Change.Field.ITEM, Change.Kind.ADDED))

    val oldDetails = parseOrNull(type, older)
    val newDetails = parseOrNull(type, newer)
    val changes = mutableListOf<Change>()
    val covered = if (oldDetails != null && newDetails != null) {
        changes.addFieldChanges(oldDetails, newDetails)
        true
    } else
        false
    if (ContentLines.of(type, older, covered) != ContentLines.of(type, newer, covered))
        changes += Change(Change.Field.OTHER, Change.Kind.CHANGED)
    return changes
}

private fun parseOrNull(type: ItemDetails.Type, content: String): ItemDetails? =
    try {
        ItemDetails.parse(type, content)
    } catch (_: InvalidItemException) {
        null
    }

private fun MutableList<Change>.addFieldChanges(old: ItemDetails, new: ItemDetails) {
    when (old) {
        is EventDetails -> addEventChanges(old, new as EventDetails)
        is TaskDetails -> addTaskChanges(old, new as TaskDetails)
        is ContactDetails -> addContactChanges(old, new as ContactDetails)
    }
}

private fun MutableList<Change>.addEventChanges(old: EventDetails, new: EventDetails) {
    value(Change.Field.TITLE, old.title, new.title)
    value(Change.Field.ALL_DAY, old.allDay, new.allDay)
    time(Change.Field.START, old.start, new.start)
    time(Change.Field.END, old.end, new.end)
    timeZones(Change.Field.TIME_ZONE, old.start, new.start, Change.Field.END_TIME_ZONE, old.end, new.end)
    value(Change.Field.REPEAT, old.repeat, new.repeat)
    value(Change.Field.LOCATION, old.location, new.location)
    value(Change.Field.STATUS, old.status, new.status)
    set(Change.Field.REMINDER, old.reminders, new.reminders) { it }
    value(Change.Field.ORGANIZER, old.organizer, new.organizer)
    set(Change.Field.ATTENDEE, old.attendees, new.attendees) { it.person.address?.lowercase() ?: it.person.name }
    value(Change.Field.DESCRIPTION, old.description, new.description)
}

private fun MutableList<Change>.addTaskChanges(old: TaskDetails, new: TaskDetails) {
    value(Change.Field.TITLE, old.title, new.title)
    time(Change.Field.START, old.start, new.start)
    time(Change.Field.DUE, old.due, new.due)
    timeZones(Change.Field.TIME_ZONE, old.start, new.start, Change.Field.DUE_TIME_ZONE, old.due, new.due)
    value(Change.Field.REPEAT, old.repeat, new.repeat)
    value(Change.Field.PRIORITY, old.priority, new.priority)
    value(Change.Field.STATUS, old.status, new.status)
    value(Change.Field.PROGRESS, old.percentComplete, new.percentComplete)
    value(Change.Field.COMPLETED, old.completed, new.completed)
    value(Change.Field.LOCATION, old.location, new.location)
    set(Change.Field.REMINDER, old.reminders, new.reminders) { it }
    value(Change.Field.ORGANIZER, old.organizer, new.organizer)
    value(Change.Field.DESCRIPTION, old.description, new.description)
}

private fun MutableList<Change>.addContactChanges(old: ContactDetails, new: ContactDetails) {
    value(Change.Field.NAME, old.name, new.name)
    value(Change.Field.NICKNAME, old.nickname, new.nickname)
    value(Change.Field.PHOTO, old.photo, new.photo)
    set(Change.Field.PHONE, old.phones, new.phones) { phone -> phone.value.filter { it.isDigit() || it == '+' }.ifEmpty { phone.value } }
    set(Change.Field.EMAIL, old.emails, new.emails) { it.value.lowercase() }
    set(Change.Field.ADDRESS, old.addresses, new.addresses) { it.value }
    value(Change.Field.ORGANIZATION, old.organization, new.organization)
    value(Change.Field.JOB_TITLE, old.jobTitle, new.jobTitle)
    value(Change.Field.ROLE, old.role, new.role)
    value(Change.Field.BIRTHDAY, old.birthday, new.birthday)
    value(Change.Field.ANNIVERSARY, old.anniversary, new.anniversary)
    set(Change.Field.WEBSITE, old.websites, new.websites) { it.value }
    set(Change.Field.MESSENGER, old.messengers, new.messengers) { it.value }
    set(Change.Field.RELATION, old.relations, new.relations) { it.value }
    value(Change.Field.NOTE, old.note, new.note)
    set(Change.Field.GROUP, old.categories, new.categories) { it }
    set(Change.Field.MEMBER, old.members, new.members) { it }
}

private fun kindOf(old: Any?, new: Any?) =
    when {
        old == null -> Change.Kind.ADDED
        new == null -> Change.Kind.REMOVED
        else -> Change.Kind.CHANGED
    }

private fun MutableList<Change>.value(field: Change.Field, old: Any?, new: Any?) {
    if (old != new)
        add(Change(field, kindOf(old, new), old, new))
}

/** Times are equal when they are the same day, wall-clock time or instant: a new TZID alone is a [Change.Field.TIME_ZONE] change. */
private fun MutableList<Change>.time(field: Change.Field, old: ItemTime?, new: ItemTime?) {
    val same = when {
        old == null || new == null -> old == new
        old is ItemTime.Date || new is ItemTime.Date || old is ItemTime.Floating || new is ItemTime.Floating -> old == new
        else -> old.toInstant(java.time.ZoneOffset.UTC) == new.toInstant(java.time.ZoneOffset.UTC)
    }
    if (!same)
        add(Change(field, kindOf(old, new), old, new))
}

/**
 * Time zone changes of a first time (event or task start) and a second one (event end, task
 * due), each where both versions have a date-time. The second is left out when it changed
 * like the first.
 */
private fun MutableList<Change>.timeZones(
    firstField: Change.Field, oldFirst: ItemTime?, newFirst: ItemTime?,
    secondField: Change.Field, oldSecond: ItemTime?, newSecond: ItemTime?
) {
    val first = timeZoneChange(oldFirst, newFirst)
    first?.let { add(Change(firstField, Change.Kind.CHANGED, it.first, it.second)) }
    timeZoneChange(oldSecond, newSecond)?.takeIf { it != first }?.let {
        add(Change(secondField, Change.Kind.CHANGED, it.first, it.second))
    }
}

/** The old and new time zone, if both are date-times and the zone changed. */
private fun timeZoneChange(old: ItemTime?, new: ItemTime?): Pair<String?, String?>? {
    if (old == null || new == null || old is ItemTime.Date || new is ItemTime.Date)
        return null
    val oldZone = timeZoneOf(old)
    val newZone = timeZoneOf(new)
    return if (oldZone != newZone) oldZone to newZone else null
}

private fun timeZoneOf(time: ItemTime): String? =
    when (time) {
        is ItemTime.Zoned -> time.tzId
        is ItemTime.Utc -> "UTC"
        is ItemTime.Date, is ItemTime.Floating -> null
    }

/**
 * Lists compared as multisets: values that went away ([Change.Kind.REMOVED]) or became
 * different under the same [key] ([Change.Kind.CHANGED]), then values that came new
 * ([Change.Kind.ADDED]). Each copy of a value counts, so a second, equal reminder is a change.
 */
private fun <T : Any> MutableList<Change>.set(field: Change.Field, old: List<T>, new: List<T>, key: (T) -> Any?) {
    val oldByKey = old.groupBy(key)
    val newByKey = new.groupBy(key)
    val added = mutableListOf<Change>()
    for ((k, oldValues) in oldByKey) {
        val unmatchedNew = newByKey[k].orEmpty().toMutableList()
        val unmatchedOld = oldValues.filterNot { unmatchedNew.remove(it) }
        for (i in 0 until maxOf(unmatchedOld.size, unmatchedNew.size)) {
            val oldValue = unmatchedOld.getOrNull(i)
            val newValue = unmatchedNew.getOrNull(i)
            when {
                newValue == null -> add(Change(field, Change.Kind.REMOVED, oldValue, null))
                oldValue == null -> added += Change(field, Change.Kind.ADDED, null, newValue)
                else -> add(Change(field, Change.Kind.CHANGED, oldValue, newValue))
            }
        }
    }
    for ((k, newValues) in newByKey)
        if (k !in oldByKey)
            newValues.mapTo(added) { Change(field, Change.Kind.ADDED, null, it) }
    addAll(added)
}


/**
 * The content lines of a version that can differ without the model seeing it: unfolded, in
 * a fixed order, with the component they are in, without the ignored properties and time zone
 * definitions. With `covered`, the properties of the main component that the model reads (and
 * its reminders) are left out too.
 */
private object ContentLines {

    private val ignored = setOf("DTSTAMP", "SEQUENCE", "PRODID", "REV", "LAST-MODIFIED")

    private val coveredEvent = setOf(
        "UID", "SUMMARY", "DTSTART", "DTEND", "DURATION", "RRULE", "LOCATION", "DESCRIPTION", "ORGANIZER", "ATTENDEE", "STATUS"
    )
    private val coveredTask = setOf(
        "UID", "SUMMARY", "DTSTART", "DUE", "COMPLETED", "STATUS", "PERCENT-COMPLETE", "PRIORITY", "DESCRIPTION", "LOCATION",
        "ORGANIZER", "RRULE"
    )
    private val coveredContact = setOf(
        "UID", "FN", "NICKNAME", "PHOTO", "TEL", "EMAIL", "ADR", "LABEL", "URL", "IMPP", "X-ABLABEL", "ORG", "TITLE", "ROLE",
        "BDAY", "ANNIVERSARY", "X-ANNIVERSARY", "RELATED", "NOTE", "CATEGORIES", "MEMBER", "X-ADDRESSBOOKSERVER-MEMBER"
    )

    private class Component(val name: String) {
        val properties = mutableListOf<String>()
        val children = mutableListOf<Component>()
    }

    fun of(type: ItemDetails.Type, content: String, covered: Boolean): List<String> {
        val root = parse(content)
        val main = if (covered) mainComponent(type, root) else null
        val coveredNames = when (type) {
            ItemDetails.Type.EVENT -> coveredEvent
            ItemDetails.Type.TASK -> coveredTask
            ItemDetails.Type.CONTACT -> coveredContact
        }
        val lines = mutableListOf<String>()
        fun collect(component: Component, path: String) {
            val isMain = component === main
            for (line in component.properties) {
                val name = nameOf(line)
                if (name !in ignored && !(isMain && name in coveredNames))
                    lines += "$path\t$line"
            }
            for (child in component.children)
                if (child.name != "VTIMEZONE" && !(isMain && child.name == "VALARM"))
                    collect(child, "$path/${child.name}")
        }
        collect(root, "")
        lines.sort()
        return lines
    }

    /** The component the model reads: the VEVENT without RECURRENCE-ID, the first VTODO or VCARD. */
    private fun mainComponent(type: ItemDetails.Type, root: Component): Component? {
        val all = generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }.flatten()
        return when (type) {
            ItemDetails.Type.EVENT -> all.filter { it.name == "VEVENT" }.let { events ->
                events.firstOrNull { event -> event.properties.none { nameOf(it) == "RECURRENCE-ID" } } ?: events.firstOrNull()
            }
            ItemDetails.Type.TASK -> all.firstOrNull { it.name == "VTODO" }
            ItemDetails.Type.CONTACT -> all.firstOrNull { it.name == "VCARD" }
        }
    }

    private fun parse(content: String): Component {
        val root = Component("")
        val stack = ArrayDeque<Component>().apply { addLast(root) }
        val unfolded = content.replace("\r\n", "\n").replace('\r', '\n').replace(Regex("\n[ \t]"), "")
        for (rawLine in unfolded.split('\n')) {
            val line = rawLine.trimEnd()
            if (line.isEmpty())
                continue
            val name = nameOf(line)
            val value = line.substringAfter(':', "").trim().uppercase()
            when {
                name == "BEGIN" -> Component(value).also {
                    stack.last().children += it
                    stack.addLast(it)
                }
                name == "END" && stack.size > 1 -> stack.removeLast()
                else -> stack.last().properties += name + line.substring(line.indexOfFirst { it == ';' || it == ':' }.let { if (it < 0) line.length else it })
            }
        }
        return root
    }

    /** The property name in upper case, without a vCard group ("item1.TEL" is "TEL"). */
    private fun nameOf(line: String): String {
        val end = line.indexOfFirst { it == ';' || it == ':' }.let { if (it < 0) line.length else it }
        return line.substring(0, end).substringAfterLast('.').uppercase()
    }
}
