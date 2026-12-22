package com.ciphwren.android.details

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.ZoneId
import java.util.Base64

class ItemDetailsTest {

    private fun ics(vararg lines: String) = lines.joinToString("\r\n", postfix = "\r\n")

    private fun event(vararg properties: String, alarms: List<String> = emptyList()) =
        EventDetails.parse(ics(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VEVENT", "UID:event-1", "DTSTAMP:20260101T000000Z",
            *properties,
            *alarms.toTypedArray(),
            "END:VEVENT", "END:VCALENDAR"
        ))

    private fun repeat(rule: String) =
        event("DTSTART;VALUE=DATE:20260105", "RRULE:$rule").repeat!!


    @Test
    fun event_allFields() {
        val event = event(
            "SUMMARY:Team meeting",
            "DTSTART;TZID=Europe/Berlin:20260310T100000",
            "DTEND;TZID=Europe/Berlin:20260310T110000",
            "RRULE:FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20260401T000000Z",
            "LOCATION:Room 4",
            "DESCRIPTION:Agenda\\nfirst point",
            "STATUS:TENTATIVE",
            "ORGANIZER;CN=Alex:mailto:alex@example.com",
            "ATTENDEE;CN=Sam;ROLE=OPT-PARTICIPANT;PARTSTAT=ACCEPTED:mailto:sam@example.com",
            "ATTENDEE:mailto:kim@example.com",
            alarms = listOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:Reminder", "TRIGGER:-PT15M", "END:VALARM")
        )

        assertEquals("Team meeting", event.title)
        val start = event.start as ItemTime.Zoned
        assertEquals(LocalDateTime.of(2026, 3, 10, 10, 0), start.dateTime.toLocalDateTime())
        assertEquals("Europe/Berlin", start.tzId)
        // 11:00 in Berlin is 10:00 UTC in March, before summer time
        assertEquals(Instant.parse("2026-03-10T10:00:00Z"), event.end!!.toInstant(ZoneId.of("UTC")))
        assertFalse(event.allDay)
        assertEquals(
            Repeat.Pattern.Weekly(1, listOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)),
            event.repeat!!.pattern
        )
        assertEquals(ItemTime.Utc(Instant.parse("2026-04-01T00:00:00Z")), event.repeat.until)
        assertEquals("Room 4", event.location)
        assertEquals("Agenda\nfirst point", event.description)
        assertEquals(EventDetails.Status.TENTATIVE, event.status)
        assertEquals(Person("Alex", "alex@example.com"), event.organizer)
        assertEquals(
            listOf(
                EventDetails.Attendee(Person("Sam", "sam@example.com"), EventDetails.Attendee.Role.OPTIONAL, EventDetails.Attendee.Participation.ACCEPTED),
                EventDetails.Attendee(Person(null, "kim@example.com"), null, null)
            ),
            event.attendees
        )
        assertEquals(listOf(Reminder.Relative(Duration.ofMinutes(-15), false)), event.reminders)
    }

    @Test
    fun event_missingFieldsAreEmpty() {
        val event = event("DTSTART:20260310T100000Z", "SUMMARY: ")
        assertNull(event.title)
        assertEquals(ItemTime.Utc(Instant.parse("2026-03-10T10:00:00Z")), event.start)
        assertNull(event.end)
        assertNull(event.repeat)
        assertNull(event.location)
        assertNull(event.description)
        assertNull(event.organizer)
        assertNull(event.status)
        assertTrue(event.attendees.isEmpty())
        assertTrue(event.reminders.isEmpty())
    }

    @Test
    fun event_allDay() {
        val event = event("DTSTART;VALUE=DATE:20260310", "DTEND;VALUE=DATE:20260312")
        assertTrue(event.allDay)
        assertEquals(ItemTime.Date(LocalDate.of(2026, 3, 10)), event.start)
        assertEquals(ItemTime.Date(LocalDate.of(2026, 3, 12)), event.end)
    }

    @Test
    fun event_endFromDuration() {
        val event = event("DTSTART;VALUE=DATE:20260310", "DURATION:P2D")
        assertEquals(ItemTime.Date(LocalDate.of(2026, 3, 12)), event.end)
    }

    @Test
    fun event_floatingTime() {
        val event = event("DTSTART:20260310T100000")
        assertEquals(ItemTime.Floating(LocalDateTime.of(2026, 3, 10, 10, 0)), event.start)
    }

    @Test
    fun event_foldedLinesAndOtherReminders() {
        val event = event(
            "DTSTART;VALUE=DATE:20260310",
            "SUMMARY:A very long title that is",
            "  folded over two lines",
            alarms = listOf(
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER;RELATED=END:PT0S", "END:VALARM",
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-P1D", "END:VALARM",
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER;VALUE=DATE-TIME:20260309T080000Z", "END:VALARM"
            )
        )
        assertEquals("A very long title that is folded over two lines", event.title)
        assertEquals(
            listOf(
                Reminder.Relative(Duration.ZERO, true),
                Reminder.Relative(Duration.ofDays(-1), false),
                Reminder.Absolute(Instant.parse("2026-03-09T08:00:00Z"))
            ),
            event.reminders
        )
    }

    @Test(expected = InvalidItemException::class)
    fun event_invalid() {
        EventDetails.parse("this is not iCalendar")
    }


    @Test
    fun repeat_patterns() {
        assertEquals(Repeat.Pattern.Daily(2), repeat("FREQ=DAILY;INTERVAL=2").pattern)
        assertEquals(Repeat.Pattern.Weekly(1, emptyList()), repeat("FREQ=WEEKLY").pattern)
        assertEquals(Repeat.Pattern.MonthlyOnDay(1, 15), repeat("FREQ=MONTHLY;BYMONTHDAY=15").pattern)
        assertEquals(Repeat.Pattern.MonthlyOnDay(3, -1), repeat("FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=-1").pattern)
        assertEquals(Repeat.Pattern.MonthlyOnWeekday(1, 2, DayOfWeek.TUESDAY), repeat("FREQ=MONTHLY;BYDAY=2TU").pattern)
        assertEquals(Repeat.Pattern.MonthlyOnWeekday(1, -1, DayOfWeek.FRIDAY), repeat("FREQ=MONTHLY;BYDAY=-1FR").pattern)
        assertEquals(Repeat.Pattern.Yearly(1, null, null), repeat("FREQ=YEARLY").pattern)
        assertEquals(Repeat.Pattern.Yearly(1, Month.MARCH, 5), repeat("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=5").pattern)
    }

    @Test
    fun repeat_countAndUntil() {
        val counted = repeat("FREQ=DAILY;COUNT=5")
        assertEquals(5, counted.count)
        assertNull(counted.until)

        val until = repeat("FREQ=DAILY;UNTIL=20260131")
        assertEquals(ItemTime.Date(LocalDate.of(2026, 1, 31)), until.until)
        assertNull(until.count)
    }

    @Test
    fun repeat_notDescribable() {
        val rule = repeat("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1")
        assertNull(rule.pattern)
        assertTrue(rule.rule.contains("BYSETPOS=-1"))
        assertNull(repeat("FREQ=HOURLY").pattern)
        assertNull(repeat("FREQ=WEEKLY;BYDAY=1MO").pattern)
        // 30 February doesn't exist
        assertNull(repeat("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30").pattern)
        assertEquals(Repeat.Pattern.Yearly(1, Month.FEBRUARY, 29), repeat("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=29").pattern)
    }


    @Test
    fun task_allFields() {
        val task = TaskDetails.parse(ics(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VTODO", "UID:task-1", "DTSTAMP:20260101T000000Z",
            "SUMMARY:Buy milk",
            "DTSTART;VALUE=DATE:20260301",
            "DUE;VALUE=DATE:20260305",
            "PRIORITY:1",
            "STATUS:COMPLETED",
            "COMPLETED:20260304T120000Z",
            "PERCENT-COMPLETE:100",
            "DESCRIPTION:Two litres",
            "END:VTODO", "END:VCALENDAR"
        ))
        assertEquals("Buy milk", task.title)
        assertEquals(ItemTime.Date(LocalDate.of(2026, 3, 1)), task.start)
        assertEquals(ItemTime.Date(LocalDate.of(2026, 3, 5)), task.due)
        assertEquals(TaskDetails.Priority.HIGH, task.priority)
        assertEquals(TaskDetails.Status.COMPLETED, task.status)
        assertEquals(Instant.parse("2026-03-04T12:00:00Z"), task.completed)
        assertEquals(100, task.percentComplete)
        assertEquals("Two litres", task.description)
        assertNull(task.repeat)
    }

    @Test
    fun task_minimal() {
        val task = TaskDetails.parse(ics(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VTODO", "UID:task-2", "DTSTAMP:20260101T000000Z", "SUMMARY:Call", "PRIORITY:0",
            "END:VTODO", "END:VCALENDAR"
        ))
        assertEquals("Call", task.title)
        assertNull(task.start)
        assertNull(task.due)
        assertNull(task.priority)
        assertNull(task.status)
        assertNull(task.completed)
        assertNull(task.description)
    }


    private val photo = byteArrayOf(1, 2, 3, 4)

    private fun vcard(vararg properties: String) =
        ics("BEGIN:VCARD", "VERSION:3.0", *properties, "END:VCARD")

    @Test
    fun contact_allFields() {
        val contact = ContactDetails.parse(vcard(
            "UID:contact-1",
            "FN:Sam Example",
            "N:Example;Sam;;;",
            "NICKNAME:Sammy",
            "TEL;TYPE=CELL:+30 210 1234567",
            "TEL;TYPE=WORK,VOICE:+30 210 7654321",
            "item1.TEL:+30 699 0000000",
            "item1.X-ABLabel:Holiday house",
            "EMAIL;TYPE=INTERNET,HOME:sam@example.com",
            "ADR;TYPE=HOME:;;Main Street 1;Athens;;10558;Greece",
            "ORG:Example Ltd;Sales",
            "TITLE:Manager",
            "BDAY:1990-04-02",
            "NOTE:Met at the conference",
            "CATEGORIES:Friends,Work",
            "PHOTO;ENCODING=b;TYPE=JPEG:" + Base64.getEncoder().encodeToString(photo)
        ))
        assertEquals("contact-1", contact.uid)
        assertEquals("Sam Example", contact.name)
        assertEquals("Sammy", contact.nickname)
        assertEquals(
            listOf(
                ContactDetails.Labeled("+30 210 1234567", null, listOf("cell")),
                ContactDetails.Labeled("+30 210 7654321", null, listOf("work")),
                ContactDetails.Labeled("+30 699 0000000", "Holiday house", emptyList())
            ),
            contact.phones
        )
        assertEquals(listOf(ContactDetails.Labeled("sam@example.com", null, listOf("home"))), contact.emails)
        assertEquals(listOf(ContactDetails.Labeled("Main Street 1\n10558 Athens\nGreece", null, listOf("home"))), contact.addresses)
        assertEquals("Example Ltd, Sales", contact.organization)
        assertEquals("Manager", contact.jobTitle)
        assertEquals(ContactDetails.ContactDate.Full(LocalDate.of(1990, 4, 2)), contact.birthday)
        assertEquals("Met at the conference", contact.note)
        assertEquals(listOf("Friends", "Work"), contact.categories)
        assertArrayEquals(photo, contact.photo!!.bytes)
        assertFalse(contact.isGroup)
    }

    @Test
    fun contact_yearlessBirthday() {
        val contact = ContactDetails.parse(vcard("UID:c", "FN:A", "BDAY;X-APPLE-OMIT-YEAR=1604:1604-02-29"))
        assertEquals(ContactDetails.ContactDate.Yearless(2, 29), contact.birthday)
    }

    @Test
    fun contact_impossibleYearlessBirthday() {
        val contact = ContactDetails.parse(ics("BEGIN:VCARD", "VERSION:4.0", "UID:c", "FN:A", "BDAY:--0230", "END:VCARD"))
        assertTrue(contact.birthday is ContactDetails.ContactDate.Text)
    }

    @Test
    fun contact_nameFromParts() {
        val contact = ContactDetails.parse(vcard("UID:c", "N:Example;Sam;;Dr.;"))
        assertEquals("Dr. Sam Example", contact.name)
        assertNull(contact.photo)
        assertNull(contact.birthday)
        assertTrue(contact.phones.isEmpty())
    }

    @Test
    fun contact_groups() {
        val group = vcard(
            "UID:group-1", "FN:Family", "X-ADDRESSBOOKSERVER-KIND:group",
            "X-ADDRESSBOOKSERVER-MEMBER:urn:uuid:contact-1",
            "X-ADDRESSBOOKSERVER-MEMBER:urn:uuid:contact-2"
        )
        val other = vcard("UID:group-2", "FN:Work", "X-ADDRESSBOOKSERVER-KIND:group", "X-ADDRESSBOOKSERVER-MEMBER:urn:uuid:contact-3")
        val contact1 = vcard("UID:contact-1", "FN:Sam")
        val contact2 = vcard("UID:contact-2", "FN:Kim")
        val all = sequenceOf(group, other, contact1, contact2)

        val details = ContactDetails.parse(group)
        assertTrue(details.isGroup)
        assertEquals(listOf("contact-1", "contact-2"), details.members)

        assertEquals(listOf("Family"), ContactDetails.groupsContaining("contact-1", all))
        assertEquals(emptyList<String>(), ContactDetails.groupsContaining("contact-4", all))
        assertEquals(mapOf("contact-1" to "Sam", "contact-2" to "Kim"), ContactDetails.namesByUid(details.members, all))
    }

    @Test
    fun contact_namesByUid_uidForms() {
        val folded = vcard("FN:Sam", "UID:urn:uuid:abc-", " def")
        val grouped = vcard("FN:Kim", "item1.uid;VALUE=text:ghi")
        // mentions the wanted UID, but isn't that contact
        val mention = vcard("UID:other", "FN:Group", "NOTE:abc-def ghi")
        assertEquals(
            mapOf("abc-def" to "Sam", "ghi" to "Kim"),
            ContactDetails.namesByUid(listOf("abc-def", "ghi"), sequenceOf(mention, folded, grouped))
        )
    }


    @Test
    fun parse_byType() {
        assertTrue(ItemDetails.parse(ItemDetails.Type.CONTACT, vcard("UID:c", "FN:A")) is ContactDetails)
    }
}
