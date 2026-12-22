package com.ciphwren.android.ui.etebase

import android.content.Context
import android.text.format.DateUtils
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import at.bitfire.ical4android.DateUtils as IcalDateUtils
import com.ciphwren.android.R
import com.ciphwren.android.details.Change
import com.ciphwren.android.details.ContactDetails
import com.ciphwren.android.details.EventDetails
import com.ciphwren.android.details.ItemTime
import com.ciphwren.android.details.Person
import com.ciphwren.android.details.Reminder
import com.ciphwren.android.details.Repeat
import com.ciphwren.android.details.TaskDetails
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Formatter
import java.util.Locale
import java.util.TimeZone

/**
 * Turns the details of an item into labelled rows of text for the screen, in the app's language
 * and the device's date/time format and time zone.
 */
class ItemDetailsFormatter(private val context: Context, private val zone: ZoneId = ZoneId.systemDefault()) {

    data class Row(val label: String, val value: String, val note: String? = null)

    data class Formatted(val title: String?, val rows: List<Row>)

    private val locale: Locale get() = Locale.getDefault()

    fun event(event: EventDetails): Formatted {
        val rows = mutableListOf<Row>()
        rows += Row(string(R.string.item_details_when), span(event.start, event.end))
        timeZone(event.start, event.end)?.let { rows += it }
        event.repeat?.let { rows += Row(string(R.string.item_details_repeat), repeat(it)) }
        event.location?.let { rows += Row(string(R.string.item_details_location), it) }
        event.status?.let { rows += Row(string(R.string.item_details_status), status(it)) }
        if (event.reminders.isNotEmpty())
            rows += Row(string(R.string.journal_item_reminders), event.reminders.joinToString("\n") { reminder(it) })
        event.organizer?.let { rows += Row(string(R.string.item_details_organizer), person(it)) }
        if (event.attendees.isNotEmpty())
            rows += Row(string(R.string.journal_item_attendees), event.attendees.joinToString("\n") { attendee(it) })
        event.description?.let { rows += Row(string(R.string.item_details_description), it) }
        return Formatted(event.title, rows)
    }

    fun task(task: TaskDetails): Formatted {
        val rows = mutableListOf<Row>()
        task.start?.let { rows += Row(string(R.string.item_details_start), time(it)) }
        task.due?.let { rows += Row(string(R.string.item_details_due), time(it)) }
        task.repeat?.let { rows += Row(string(R.string.item_details_repeat), repeat(it)) }
        task.priority?.let { rows += Row(string(R.string.item_details_priority), priority(it)) }
        task.status?.let { rows += Row(string(R.string.item_details_status), status(it)) }
        task.percentComplete?.let { rows += Row(string(R.string.item_details_progress), string(R.string.item_details_progress_value, it)) }
        task.completed?.let { rows += Row(string(R.string.item_details_completed), time(ItemTime.Utc(it))) }
        task.location?.let { rows += Row(string(R.string.item_details_location), it) }
        if (task.reminders.isNotEmpty())
            rows += Row(string(R.string.journal_item_reminders), task.reminders.joinToString("\n") { reminder(it) })
        task.organizer?.let { rows += Row(string(R.string.item_details_organizer), person(it)) }
        task.description?.let { rows += Row(string(R.string.item_details_description), it) }
        return Formatted(task.title, rows)
    }

    /**
     * @param groups names of the group vCards the contact is in (see [ContactDetails.groupsContaining])
     * @param memberNames names of a group's members by UID (see [ContactDetails.namesByUid])
     */
    fun contact(contact: ContactDetails, groups: List<String> = emptyList(), memberNames: Map<String, String> = emptyMap()): Formatted {
        val rows = mutableListOf<Row>()
        contact.nickname?.let { rows += Row(string(R.string.journal_item_nickname), it) }
        for (phone in contact.phones)
            rows += Row(string(R.string.journal_item_phone), phone.value, typeNote(phone))
        for (email in contact.emails)
            rows += Row(string(R.string.journal_item_email), email.value, typeNote(email))
        for (address in contact.addresses)
            rows += Row(string(R.string.journal_item_address), address.value, typeNote(address))
        contact.organization?.let { rows += Row(string(R.string.journal_item_organization), it) }
        contact.jobTitle?.let { rows += Row(string(R.string.item_details_job_title), it) }
        contact.role?.let { rows += Row(string(R.string.journal_item_job_description), it) }
        contact.birthday?.let { rows += Row(string(R.string.journal_item_birthday), contactDate(it)) }
        contact.anniversary?.let { rows += Row(string(R.string.journal_item_anniversary), contactDate(it)) }
        for (website in contact.websites)
            rows += Row(string(R.string.journal_item_website), website.value, typeNote(website))
        for (messenger in contact.messengers)
            rows += Row(string(R.string.journal_item_impp), messenger.value, messenger.label)
        for (relation in contact.relations)
            rows += Row(string(R.string.journal_item_relation), relation.value, typeNote(relation))
        contact.note?.let { rows += Row(string(R.string.journal_item_note), it) }
        val allGroups = (contact.categories + groups).distinct()
        if (allGroups.isNotEmpty())
            rows += Row(string(R.string.item_details_groups), allGroups.joinToString(", "))
        if (contact.members.isNotEmpty())
            rows += Row(string(R.string.item_details_members), contact.members.joinToString("\n") { memberNames[it] ?: it })
        return Formatted(contact.name, rows)
    }


    // changes between versions

    /** A change as a sentence, such as "Location: Room 4 → Room 7" or "Reminder added: 15 minutes before the start". */
    fun change(change: Change): String {
        when (change.field) {
            Change.Field.ITEM ->
                return string(if (change.kind == Change.Kind.REMOVED) R.string.item_history_deleted else R.string.item_history_created)
            Change.Field.OTHER -> return string(R.string.item_history_other)
            Change.Field.ALL_DAY ->
                return string(if (change.new == true) R.string.item_history_all_day_on else R.string.item_history_all_day_off)
            else -> {}
        }
        val name = string(fieldName(change.field))
        // long texts, pictures and UIDs are only said to have changed
        val withoutValue = change.field in setOf(Change.Field.DESCRIPTION, Change.Field.NOTE, Change.Field.PHOTO, Change.Field.MEMBER)
        val old = change.old?.takeUnless { withoutValue }?.let { changeValue(change.field, it) }
        val new = change.new?.takeUnless { withoutValue }?.let { changeValue(change.field, it) }
        return when (change.kind) {
            Change.Kind.ADDED ->
                if (new == null) string(R.string.item_history_added_only, name) else string(R.string.item_history_added, name, new)
            Change.Kind.REMOVED ->
                if (old == null) string(R.string.item_history_removed_only, name) else string(R.string.item_history_removed, name, old)
            Change.Kind.CHANGED ->
                if (isTimeZone(change.field))
                    // null: a floating time
                    string(R.string.item_history_changed, name, old ?: string(R.string.item_history_floating_time),
                        new ?: string(R.string.item_history_floating_time))
                else if (old == null || new == null || old == new)
                    string(R.string.item_history_changed_only, name)
                else
                    string(R.string.item_history_changed, name, old, new)
        }
    }

    private fun isTimeZone(field: Change.Field) =
        field == Change.Field.TIME_ZONE || field == Change.Field.END_TIME_ZONE || field == Change.Field.DUE_TIME_ZONE

    private fun changeValue(field: Change.Field, value: Any): String =
        when (value) {
            is ItemTime ->
                if (field == Change.Field.END && value is ItemTime.Date)
                    // all-day events end on the day after the last day
                    time(ItemTime.Date(value.date.minusDays(1)))
                else
                    time(value)
            is Instant -> time(ItemTime.Utc(value))
            is Repeat -> repeat(value)
            is Reminder -> reminder(value)
            is Person -> person(value)
            is EventDetails.Attendee -> attendee(value)
            is EventDetails.Status -> status(value)
            is TaskDetails.Status -> status(value)
            is TaskDetails.Priority -> priority(value)
            is ContactDetails.Labeled -> value.value
            is ContactDetails.ContactDate -> contactDate(value)
            is Int -> string(R.string.item_details_progress_value, value)
            else -> value.toString()
        }

    @StringRes
    private fun fieldName(field: Change.Field): Int =
        when (field) {
            Change.Field.TITLE -> R.string.item_history_field_title
            Change.Field.START -> R.string.item_details_start
            Change.Field.END -> R.string.item_history_field_end
            Change.Field.TIME_ZONE -> R.string.item_details_time_zone
            Change.Field.END_TIME_ZONE -> R.string.item_history_field_end_time_zone
            Change.Field.DUE_TIME_ZONE -> R.string.item_history_field_due_time_zone
            Change.Field.DUE -> R.string.item_details_due
            Change.Field.COMPLETED -> R.string.item_details_completed
            Change.Field.REPEAT -> R.string.item_history_field_repeat
            Change.Field.LOCATION -> R.string.item_details_location
            Change.Field.STATUS -> R.string.item_details_status
            Change.Field.PROGRESS -> R.string.item_details_progress
            Change.Field.PRIORITY -> R.string.item_details_priority
            Change.Field.REMINDER -> R.string.item_history_field_reminder
            Change.Field.ORGANIZER -> R.string.item_details_organizer
            Change.Field.ATTENDEE -> R.string.item_history_field_attendee
            Change.Field.DESCRIPTION -> R.string.item_details_description
            Change.Field.NAME -> R.string.item_history_field_name
            Change.Field.NICKNAME -> R.string.journal_item_nickname
            Change.Field.PHOTO -> R.string.item_details_photo
            Change.Field.PHONE -> R.string.journal_item_phone
            Change.Field.EMAIL -> R.string.journal_item_email
            Change.Field.ADDRESS -> R.string.journal_item_address
            Change.Field.WEBSITE -> R.string.journal_item_website
            Change.Field.MESSENGER -> R.string.journal_item_impp
            Change.Field.ORGANIZATION -> R.string.journal_item_organization
            Change.Field.JOB_TITLE -> R.string.item_details_job_title
            Change.Field.ROLE -> R.string.journal_item_job_description
            Change.Field.BIRTHDAY -> R.string.journal_item_birthday
            Change.Field.ANNIVERSARY -> R.string.journal_item_anniversary
            Change.Field.RELATION -> R.string.journal_item_relation
            Change.Field.NOTE -> R.string.journal_item_note
            Change.Field.GROUP -> R.string.item_history_field_group
            Change.Field.MEMBER -> R.string.item_history_field_member
            Change.Field.ITEM, Change.Field.ALL_DAY, Change.Field.OTHER -> throw IllegalArgumentException("No field name for $field")
        }

    /** When a version was saved, as date and time. */
    fun versionTime(millis: Long): String = formatRange(millis, millis, TIME_FLAGS or DateUtils.FORMAT_SHOW_YEAR, zone.id)


    // dates and times

    /** From [start] to [end]: dates only for all-day values, otherwise dates and times in the device's time zone. */
    fun span(start: ItemTime, end: ItemTime?): String =
        if (start is ItemTime.Date) {
            val endDate = (end as? ItemTime.Date)?.date?.takeIf { it > start.date } ?: start.date.plusDays(1)
            dates(start.date, endDate)
        } else {
            val startMillis = start.toInstant(zone).toEpochMilli()
            val endMillis = end?.toInstant(zone)?.toEpochMilli()?.coerceAtLeast(startMillis) ?: startMillis
            formatRange(startMillis, endMillis, TIME_FLAGS, zone.id)
        }

    /** A single date (all-day value) or date and time. */
    fun time(time: ItemTime): String =
        if (time is ItemTime.Date)
            dates(time.date, time.date.plusDays(1))
        else
            time.toInstant(zone).toEpochMilli().let { formatRange(it, it, TIME_FLAGS, zone.id) }

    /** The days from [first] to the day before [endExclusive]. */
    private fun dates(first: LocalDate, endExclusive: LocalDate,
                      flags: Int = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_YEAR): String =
        // the end at midnight counts as the end of the day before
        formatRange(utcMillis(first.atStartOfDay()), utcMillis(endExclusive.atStartOfDay()), flags, UTC)

    /** [day] must exist in [month] in a leap year; the model only gives such dates */
    private fun monthDay(month: Month, day: Int): String {
        // a leap year, so that 29 February exists
        val millis = utcMillis(LocalDate.of(2000, month, day).atStartOfDay())
        return formatRange(millis, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR, UTC)
    }

    private fun formatRange(startMillis: Long, endMillis: Long, flags: Int, timeZone: String): String =
        DateUtils.formatDateRange(context, Formatter(StringBuilder(50), locale), startMillis, endMillis, flags, timeZone).toString()

    /** The event's time zone, when it isn't the device's. */
    private fun timeZone(start: ItemTime, end: ItemTime?): Row? {
        val zoned = start as? ItemTime.Zoned ?: return null
        val eventZone = IcalDateUtils.getZoneId(zoned.tzId)?.takeUnless { it.id.startsWith("ical4j") } ?: zoned.dateTime.zone
        if (eventZone.id == zone.id || eventZone.rules == zone.rules)
            return null

        val instant = zoned.dateTime.toInstant()
        val note = if (eventZone.rules.getOffset(instant) != zone.rules.getOffset(instant)) {
            // the times as they are on the clock in the event's time zone
            val startLocal = instant.atZone(eventZone).toLocalDateTime()
            val endLocal = end?.toInstant(zone)?.atZone(eventZone)?.toLocalDateTime()?.takeIf { it >= startLocal } ?: startLocal
            string(R.string.item_details_time_zone_local,
                formatRange(utcMillis(startLocal), utcMillis(endLocal), TIME_FLAGS, UTC))
        } else
            null
        return Row(string(R.string.item_details_time_zone), timeZoneName(eventZone, zoned.tzId, instant), note)
    }

    private fun timeZoneName(zone: ZoneId, tzId: String, at: Instant): String {
        val timeZone = TimeZone.getTimeZone(zone.id)
        if (timeZone.id != zone.id)
            // not known by the system
            return tzId
        val name = timeZone.getDisplayName(zone.rules.isDaylightSavings(at), TimeZone.LONG, locale)
        return string(R.string.item_details_time_zone_name, name, zone.id)
    }

    fun contactDate(date: ContactDetails.ContactDate): String =
        when (date) {
            is ContactDetails.ContactDate.Full -> dates(date.date, date.date.plusDays(1), DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
            is ContactDetails.ContactDate.Yearless -> monthDay(Month.of(date.month), date.day)
            is ContactDetails.ContactDate.Text -> date.text
        }


    // repeat rules and reminders

    /** The rule in words, or as written when it has parts that can't be put in words. */
    fun repeat(repeat: Repeat): String {
        val pattern = repeat.pattern ?: return repeat.rule
        var text = when (pattern) {
            is Repeat.Pattern.Daily ->
                every(pattern.interval, R.string.item_details_repeat_daily, R.plurals.item_details_repeat_every_days)
            is Repeat.Pattern.Weekly -> {
                val every = every(pattern.interval, R.string.item_details_repeat_weekly, R.plurals.item_details_repeat_every_weeks)
                if (pattern.days.isEmpty())
                    every
                else
                    string(R.string.item_details_repeat_on_days, every,
                        pattern.days.joinToString(", ") { it.getDisplayName(TextStyle.FULL, locale) })
            }
            is Repeat.Pattern.MonthlyOnDay -> {
                val every = every(pattern.interval, R.string.item_details_repeat_monthly, R.plurals.item_details_repeat_every_months)
                when (val day = pattern.day) {
                    null -> every
                    -1 -> string(R.string.item_details_repeat_on_last_day, every)
                    else -> string(R.string.item_details_repeat_on_day_of_month, every, day)
                }
            }
            is Repeat.Pattern.MonthlyOnWeekday -> {
                val every = every(pattern.interval, R.string.item_details_repeat_monthly, R.plurals.item_details_repeat_every_months)
                val week = if (pattern.week == -1)
                    string(R.string.item_details_repeat_week_last)
                else
                    context.resources.getStringArray(R.array.item_details_repeat_weeks)[pattern.week - 1]
                string(R.string.item_details_repeat_on_weekday, every, week, pattern.day.getDisplayName(TextStyle.FULL, locale))
            }
            is Repeat.Pattern.Yearly -> {
                val every = every(pattern.interval, R.string.item_details_repeat_yearly, R.plurals.item_details_repeat_every_years)
                val month = pattern.month
                val day = pattern.day
                if (month != null && day != null)
                    string(R.string.item_details_repeat_on_date, every, monthDay(month, day))
                else
                    every
            }
        }
        repeat.until?.let { until ->
            val lastDay = if (until is ItemTime.Date) until.date else until.toInstant(zone).atZone(zone).toLocalDate()
            text = string(R.string.item_details_repeat_until, text, dates(lastDay, lastDay.plusDays(1)))
        }
        repeat.count?.let { count ->
            text = context.resources.getQuantityString(R.plurals.item_details_repeat_count, count, text, count)
        }
        return text
    }

    private fun every(interval: Int, @StringRes once: Int, @PluralsRes every: Int): String =
        if (interval == 1)
            string(once)
        else
            context.resources.getQuantityString(every, interval, interval)

    fun reminder(reminder: Reminder): String =
        when (reminder) {
            is Reminder.Absolute -> time(ItemTime.Utc(reminder.time))
            is Reminder.Relative -> {
                val minutes = reminder.offset.toMinutes()
                when {
                    minutes == 0L ->
                        string(if (reminder.fromEnd) R.string.item_details_reminder_at_end else R.string.item_details_reminder_at_start)
                    minutes < 0 ->
                        string(if (reminder.fromEnd) R.string.item_details_reminder_before_end else R.string.item_details_reminder_before_start,
                            timeSpan(-minutes))
                    else ->
                        string(if (reminder.fromEnd) R.string.item_details_reminder_after_end else R.string.item_details_reminder_after_start,
                            timeSpan(minutes))
                }
            }
        }

    private fun timeSpan(minutes: Long): String {
        val week = Duration.ofDays(7).toMinutes()
        val day = Duration.ofDays(1).toMinutes()
        if (minutes % week == 0L)
            return quantity(R.plurals.item_details_weeks, minutes / week)
        return listOfNotNull(
            (minutes / day).takeIf { it > 0 }?.let { quantity(R.plurals.item_details_days, it) },
            (minutes % day / 60).takeIf { it > 0 }?.let { quantity(R.plurals.item_details_hours, it) },
            (minutes % 60).takeIf { it > 0 }?.let { quantity(R.plurals.item_details_minutes, it) }
        ).joinToString(" ")
    }


    // people and states

    fun person(person: Person): String {
        val name = person.name
        val address = person.address
        return if (name != null && address != null && !name.equals(address, true))
            string(R.string.item_details_person, name, address)
        else
            name ?: address.orEmpty()
    }

    fun attendee(attendee: EventDetails.Attendee): String {
        val states = listOfNotNull(
            when (attendee.participation) {
                EventDetails.Attendee.Participation.ACCEPTED -> R.string.item_details_attendee_accepted
                EventDetails.Attendee.Participation.DECLINED -> R.string.item_details_attendee_declined
                EventDetails.Attendee.Participation.TENTATIVE -> R.string.item_details_attendee_tentative
                EventDetails.Attendee.Participation.NEEDS_ACTION -> R.string.item_details_attendee_needs_action
                EventDetails.Attendee.Participation.DELEGATED -> R.string.item_details_attendee_delegated
                null -> null
            },
            when (attendee.role) {
                EventDetails.Attendee.Role.CHAIR -> R.string.item_details_attendee_chair
                EventDetails.Attendee.Role.OPTIONAL -> R.string.item_details_attendee_optional
                EventDetails.Attendee.Role.NON_PARTICIPANT -> R.string.item_details_attendee_non_participant
                EventDetails.Attendee.Role.REQUIRED, null -> null
            }
        ).map { string(it) }
        val who = person(attendee.person)
        return if (states.isEmpty()) who else string(R.string.item_details_attendee, who, states.joinToString(", "))
    }

    fun status(status: EventDetails.Status): String =
        string(when (status) {
            EventDetails.Status.TENTATIVE -> R.string.item_details_status_tentative
            EventDetails.Status.CONFIRMED -> R.string.item_details_status_confirmed
            EventDetails.Status.CANCELLED -> R.string.item_details_status_cancelled
        })

    fun status(status: TaskDetails.Status): String =
        string(when (status) {
            TaskDetails.Status.NEEDS_ACTION -> R.string.item_details_status_needs_action
            TaskDetails.Status.IN_PROCESS -> R.string.item_details_status_in_process
            TaskDetails.Status.COMPLETED -> R.string.item_details_status_completed
            TaskDetails.Status.CANCELLED -> R.string.item_details_status_cancelled
        })

    fun priority(priority: TaskDetails.Priority): String =
        string(when (priority) {
            TaskDetails.Priority.HIGH -> R.string.item_details_priority_high
            TaskDetails.Priority.MEDIUM -> R.string.item_details_priority_medium
            TaskDetails.Priority.LOW -> R.string.item_details_priority_low
        })

    /** The custom label of a contact value, or its types in words. */
    private fun typeNote(labeled: ContactDetails.Labeled): String? =
        labeled.label ?: labeled.types
            .map { type ->
                when (type) {
                    "cell", "mobile", "x-mobile" -> string(R.string.item_details_type_mobile)
                    "home" -> string(R.string.item_details_type_home)
                    "work" -> string(R.string.item_details_type_work)
                    "fax" -> string(R.string.item_details_type_fax)
                    "pager" -> string(R.string.item_details_type_pager)
                    "other" -> string(R.string.item_details_type_other)
                    else -> type.removePrefix("x-").replace('_', ' ').replaceFirstChar { it.titlecase(locale) }
                }
            }
            .distinct()
            .joinToString(", ")
            .takeIf { it.isNotEmpty() }


    private fun string(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun quantity(@PluralsRes id: Int, count: Long): String =
        context.resources.getQuantityString(id, count.toInt(), count.toInt())

    private companion object {
        const val UTC = "UTC"

        /** dates with times; 12 or 24 hours as set on the device */
        const val TIME_FLAGS = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or
                DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_ABBREV_WEEKDAY

        fun utcMillis(dateTime: LocalDateTime): Long = dateTime.toInstant(ZoneOffset.UTC).toEpochMilli()
    }
}
