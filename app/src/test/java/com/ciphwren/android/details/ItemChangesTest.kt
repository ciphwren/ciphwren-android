package com.ciphwren.android.details

import com.ciphwren.android.details.Change.Field
import com.ciphwren.android.details.Change.Kind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ItemChangesTest {

    private fun lines(vararg lines: String) = lines.joinToString("\r\n", postfix = "\r\n")

    private fun event(vararg properties: String, stamp: String = "20260101T000000Z", sequence: Int = 0) =
        lines(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test $sequence//EN",
            "BEGIN:VEVENT", "UID:event-1", "DTSTAMP:$stamp", "SEQUENCE:$sequence",
            *properties,
            "END:VEVENT", "END:VCALENDAR"
        )

    private fun alarm(trigger: String) = arrayOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:Reminder", "TRIGGER:$trigger", "END:VALARM")

    private fun contact(vararg properties: String, rev: String = "20260101T000000Z") =
        lines("BEGIN:VCARD", "VERSION:4.0", "UID:contact-1", "REV:$rev", "FN:Alex Smith", *properties, "END:VCARD")

    private fun events(older: String?, newer: String?, deleted: Boolean = false) =
        describeChanges(ItemDetails.Type.EVENT, older, newer, deleted)

    private val start = "DTSTART;TZID=Europe/Berlin:20260310T100000"
    private val end = "DTEND;TZID=Europe/Berlin:20260310T110000"


    @Test
    fun created() {
        assertEquals(listOf(Change(Field.ITEM, Kind.ADDED)), events(null, event("SUMMARY:Meeting", start)))
    }

    @Test
    fun deleted() {
        val old = event("SUMMARY:Meeting", start)
        assertEquals(listOf(Change(Field.ITEM, Kind.REMOVED)), events(old, "", deleted = true))
        assertEquals(listOf(Change(Field.ITEM, Kind.REMOVED)), events(old, old, deleted = true))
    }

    @Test
    fun titleChanged() {
        assertEquals(
            listOf(Change(Field.TITLE, Kind.CHANGED, "Meeting", "Team meeting")),
            events(event("SUMMARY:Meeting", start, end), event("SUMMARY:Team meeting", start, end))
        )
    }

    @Test
    fun locationAddedAndRemoved() {
        val without = event(start)
        val with = event(start, "LOCATION:Room 4")
        assertEquals(listOf(Change(Field.LOCATION, Kind.ADDED, null, "Room 4")), events(without, with))
        assertEquals(listOf(Change(Field.LOCATION, Kind.REMOVED, "Room 4", null)), events(with, without))
    }

    @Test
    fun timeChangedWithTimeZone() {
        val changes = events(
            event(start, end),
            event("DTSTART;TZID=Europe/London:20260310T100000", "DTEND;TZID=Europe/London:20260310T110000")
        )
        val berlin = ZoneId.of("Europe/Berlin")
        val london = ZoneId.of("Europe/London")
        assertEquals(listOf(Field.START, Field.END, Field.TIME_ZONE), changes.map { it.field })
        assertEquals(LocalDateTime.of(2026, 3, 10, 10, 0).atZone(berlin).toInstant(), (changes[0].old as ItemTime).toInstant(berlin))
        assertEquals(LocalDateTime.of(2026, 3, 10, 10, 0).atZone(london).toInstant(), (changes[0].new as ItemTime).toInstant(london))
        assertEquals(Change(Field.TIME_ZONE, Kind.CHANGED, "Europe/Berlin", "Europe/London"), changes[2])
    }

    @Test
    fun sameInstantInOtherTimeZone_onlyTimeZoneChanged() {
        // 10:00 in Berlin is 09:00 UTC in March
        assertEquals(
            listOf(Change(Field.TIME_ZONE, Kind.CHANGED, "Europe/Berlin", "UTC")),
            events(event(start), event("DTSTART:20260310T090000Z"))
        )
    }

    @Test
    fun endTimeZoneChangedAlone() {
        // 11:00 in Berlin is 10:00 UTC in March: the same instant
        assertEquals(
            listOf(Change(Field.END_TIME_ZONE, Kind.CHANGED, "Europe/Berlin", "UTC")),
            events(event(start, end), event(start, "DTEND:20260310T100000Z"))
        )
    }

    @Test
    fun taskDueTimeZoneChanged() {
        fun task(due: String) = lines(
            "BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VTODO", "UID:task-1", "SUMMARY:Report", due, "END:VTODO", "END:VCALENDAR"
        )
        assertEquals(
            listOf(Change(Field.DUE_TIME_ZONE, Kind.CHANGED, "Europe/Berlin", "UTC")),
            describeChanges(ItemDetails.Type.TASK, task("DUE;TZID=Europe/Berlin:20260310T100000"), task("DUE:20260310T090000Z"), false)
        )
    }

    @Test
    fun allDayToTimed() {
        val changes = events(
            event("DTSTART;VALUE=DATE:20260310", "DTEND;VALUE=DATE:20260311"),
            event(start, end)
        )
        assertEquals(listOf(Field.ALL_DAY, Field.START, Field.END), changes.map { it.field })
        assertEquals(Change(Field.ALL_DAY, Kind.CHANGED, true, false), changes[0])
        assertEquals(ItemTime.Date(LocalDate.of(2026, 3, 10)), changes[1].old)
    }

    @Test
    fun repeatChanged() {
        val changes = events(event(start, "RRULE:FREQ=WEEKLY"), event(start, "RRULE:FREQ=WEEKLY;INTERVAL=2"))
        assertEquals(1, changes.size)
        assertEquals(Field.REPEAT, changes[0].field)
        assertEquals(Kind.CHANGED, changes[0].kind)
        assertEquals(Repeat.Pattern.Weekly(2, emptyList()), (changes[0].new as Repeat).pattern)
    }

    @Test
    fun reminderAddedAndRemoved() {
        val one = event(start, *alarm("-PT15M"))
        val two = event(start, *alarm("-PT15M"), *alarm("-PT1H"))
        val hour = Reminder.Relative(Duration.ofHours(-1), false)
        assertEquals(listOf(Change(Field.REMINDER, Kind.ADDED, null, hour)), events(one, two))
        assertEquals(listOf(Change(Field.REMINDER, Kind.REMOVED, hour, null)), events(two, one))
    }

    @Test
    fun remindersInOtherOrder_nothing() {
        assertEquals(
            emptyList<Change>(),
            events(event(start, *alarm("-PT15M"), *alarm("-PT1H")), event(start, *alarm("-PT1H"), *alarm("-PT15M")))
        )
    }

    @Test
    fun duplicateReminderAddedAndRemoved() {
        val one = event(start, *alarm("-PT15M"))
        val two = event(start, *alarm("-PT15M"), *alarm("-PT15M"))
        val quarter = Reminder.Relative(Duration.ofMinutes(-15), false)
        assertEquals(listOf(Change(Field.REMINDER, Kind.ADDED, null, quarter)), events(one, two))
        assertEquals(listOf(Change(Field.REMINDER, Kind.REMOVED, quarter, null)), events(two, one))
    }

    @Test
    fun secondAttendeeWithSameKeyAdded() {
        val sam = "ATTENDEE;CN=Sam:urn:x-unknown"
        val changes = events(event(start, sam), event(start, sam, "ATTENDEE;CN=Sam;ROLE=OPT-PARTICIPANT:urn:x-unknown"))
        assertEquals(listOf(Field.ATTENDEE to Kind.ADDED), changes.map { it.field to it.kind })
    }

    @Test
    fun structuredNameChangedAlone_other() {
        assertEquals(
            listOf(Change(Field.OTHER, Kind.CHANGED)),
            describeChanges(ItemDetails.Type.CONTACT, contact("N:Smith;Alex;;;"), contact("N:Smith;Alexander;;;"), false)
        )
    }

    @Test
    fun attendeeAdded() {
        val sam = "ATTENDEE;CN=Sam:mailto:sam@example.com"
        val changes = events(event(start, sam), event(start, sam, "ATTENDEE;CN=Kim:mailto:kim@example.com"))
        assertEquals(
            listOf(Change(Field.ATTENDEE, Kind.ADDED, null, EventDetails.Attendee(Person("Kim", "kim@example.com"), null, null))),
            changes
        )
    }

    @Test
    fun attendeeReplied_changed() {
        val changes = events(
            event(start, "ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:sam@example.com"),
            event(start, "ATTENDEE;PARTSTAT=ACCEPTED:mailto:SAM@example.com")
        )
        assertEquals(listOf(Field.ATTENDEE to Kind.CHANGED), changes.map { it.field to it.kind })
    }

    @Test
    fun phoneAddedAndRemoved_setCompare() {
        val one = contact("TEL;TYPE=cell:+30 210 1234567")
        // the same number written differently and in another order, plus a new one
        val two = contact("TEL;TYPE=work:+49 30 7654321", "TEL;TYPE=cell:+30 210 1234567")
        val work = ContactDetails.Labeled("+49 30 7654321", null, listOf("work"))
        assertEquals(listOf(Change(Field.PHONE, Kind.ADDED, null, work)), describeChanges(ItemDetails.Type.CONTACT, one, two, false))
        assertEquals(listOf(Change(Field.PHONE, Kind.REMOVED, work, null)), describeChanges(ItemDetails.Type.CONTACT, two, one, false))
    }

    @Test
    fun onlyIgnoredPropertiesChanged_nothing() {
        assertEquals(
            emptyList<Change>(),
            events(
                event("SUMMARY:Meeting", start),
                event("SUMMARY:Meeting", start, "LAST-MODIFIED:20260202T000000Z", stamp = "20260202T000000Z", sequence = 3)
            )
        )
        assertEquals(
            emptyList<Change>(),
            describeChanges(ItemDetails.Type.CONTACT, contact("PRODID:-//one//EN"), contact("PRODID:-//two//EN", rev = "20260303T000000Z"), false)
        )
    }

    @Test
    fun unknownPropertyChanged_other() {
        assertEquals(
            listOf(Change(Field.OTHER, Kind.CHANGED)),
            events(event(start, "X-COLOR:red"), event(start, "X-COLOR:blue"))
        )
        assertEquals(
            listOf(Change(Field.OTHER, Kind.CHANGED)),
            describeChanges(ItemDetails.Type.CONTACT, contact(), contact("X-SHOE-SIZE:42"), false)
        )
    }

    @Test
    fun unknownPropertyWithFieldChange_both() {
        assertEquals(
            listOf(Change(Field.TITLE, Kind.CHANGED, "A", "B"), Change(Field.OTHER, Kind.CHANGED)),
            events(event("SUMMARY:A", start), event("SUMMARY:B", start, "CATEGORIES:Work"))
        )
    }

    @Test
    fun exceptionChanged_other() {
        val main = arrayOf("SUMMARY:Weekly", start, "RRULE:FREQ=WEEKLY")
        fun withException(summary: String) = lines(
            "BEGIN:VCALENDAR", "VERSION:2.0",
            "BEGIN:VEVENT", "UID:event-1", *main, "END:VEVENT",
            "BEGIN:VEVENT", "UID:event-1", "RECURRENCE-ID;TZID=Europe/Berlin:20260317T100000",
            "DTSTART;TZID=Europe/Berlin:20260317T120000", "SUMMARY:$summary", "END:VEVENT",
            "END:VCALENDAR"
        )
        assertEquals(listOf(Change(Field.OTHER, Kind.CHANGED)), events(withException("Moved"), withException("Moved again")))
    }

    @Test
    fun foldedLinesAndLineEnds_nothing() {
        val crlf = event("SUMMARY:A rather long title that a client may fold", start, "X-NOTE:some unknown value")
        val folded = crlf
            .replace("SUMMARY:A rather long title", "SUMMARY:A rather lo\r\n ng title")
            .replace("X-NOTE:some unknown", "X-NOTE:some un\r\n\tknown")
            .replace("\r\n", "\n")
        assertEquals(emptyList<Change>(), events(crlf, folded))
        assertEquals(
            listOf(Change(Field.TITLE, Kind.CHANGED, "A rather long title that a client may fold", "Short")),
            events(folded, event("SUMMARY:Short", start, "X-NOTE:some unknown value"))
        )
    }

    @Test
    fun taskFields() {
        fun task(vararg properties: String) = lines(
            "BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VTODO", "UID:task-1", *properties, "END:VTODO", "END:VCALENDAR"
        )
        val changes = describeChanges(
            ItemDetails.Type.TASK,
            task("SUMMARY:Buy milk", "STATUS:NEEDS-ACTION", "PRIORITY:5"),
            task("SUMMARY:Buy milk", "STATUS:COMPLETED", "COMPLETED:20260310T090000Z", "PRIORITY:1"),
            false
        )
        assertEquals(
            listOf(
                Change(Field.PRIORITY, Kind.CHANGED, TaskDetails.Priority.MEDIUM, TaskDetails.Priority.HIGH),
                Change(Field.STATUS, Kind.CHANGED, TaskDetails.Status.NEEDS_ACTION, TaskDetails.Status.COMPLETED),
                Change(Field.COMPLETED, Kind.ADDED, null, Instant.parse("2026-03-10T09:00:00Z"))
            ),
            changes
        )
    }

    @Test
    fun unreadableVersion_otherWithoutCrash() {
        val good = event("SUMMARY:Meeting", start)
        assertEquals(listOf(Change(Field.OTHER, Kind.CHANGED)), events(good, "not a calendar"))
        assertEquals(listOf(Change(Field.OTHER, Kind.CHANGED)), events("not a calendar", good))
        assertEquals(emptyList<Change>(), events("not a calendar", "not a calendar"))
    }
}
