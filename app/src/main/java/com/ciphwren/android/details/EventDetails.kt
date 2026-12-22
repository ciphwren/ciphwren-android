package com.ciphwren.android.details

import at.bitfire.ical4android.DateUtils
import at.bitfire.ical4android.Event
import at.bitfire.ical4android.InvalidCalendarException
import net.fortuna.ical4j.model.Parameter
import net.fortuna.ical4j.model.parameter.PartStat
import net.fortuna.ical4j.model.parameter.Role as RoleParameter
import java.io.IOException
import java.io.StringReader

/**
 * An event (the main VEVENT of the item). [end] is DTEND as written (for all-day events the day
 * after the last day), or the start plus DURATION.
 */
data class EventDetails(
    val title: String?,
    val start: ItemTime,
    val end: ItemTime?,
    val repeat: Repeat?,
    val location: String?,
    val description: String?,
    val reminders: List<Reminder>,
    val organizer: Person?,
    val attendees: List<Attendee>,
    val status: Status?
) : ItemDetails {

    val allDay: Boolean get() = start is ItemTime.Date

    enum class Status { TENTATIVE, CONFIRMED, CANCELLED }

    data class Attendee(val person: Person, val role: Role?, val participation: Participation?) {
        enum class Role { CHAIR, REQUIRED, OPTIONAL, NON_PARTICIPANT }
        enum class Participation { NEEDS_ACTION, ACCEPTED, DECLINED, TENTATIVE, DELEGATED }
    }

    companion object {
        /** @throws InvalidItemException if [content] has no readable event */
        fun parse(content: String): EventDetails {
            val event = try {
                Event.eventsFromReader(StringReader(content)).firstOrNull()
            } catch (e: InvalidCalendarException) {
                throw InvalidItemException("Couldn't read event", e)
            } catch (e: IOException) {
                throw InvalidItemException("Couldn't read event", e)
            } ?: throw InvalidItemException("No event")
            return of(event)
        }

        fun of(event: Event): EventDetails {
            val dtStart = event.dtStart ?: throw InvalidItemException("Event without start")
            val end = event.dtEnd?.let { ItemTime.of(it) }
                ?: event.duration?.duration?.let { endFromDuration(dtStart.date, it) }?.let { ItemTime.of(it, DateUtils.tzId(dtStart)) }
            return EventDetails(
                title = event.summary.orNullIfBlank(),
                start = ItemTime.of(dtStart),
                end = end,
                repeat = event.rRules.firstOrNull()?.let { Repeat.of(it) },
                location = event.location.orNullIfBlank(),
                description = event.description.orNullIfBlank(),
                reminders = event.alarms.mapNotNull { Reminder.of(it) },
                organizer = event.organizer?.let { Person.of(it, it.calAddress) },
                attendees = event.attendees.mapNotNull { attendee ->
                    Person.of(attendee, attendee.calAddress)?.let { person ->
                        Attendee(
                            person,
                            role = when (attendee.getParameter<RoleParameter>(Parameter.ROLE).orElse(null)?.value?.uppercase()) {
                                "CHAIR" -> Attendee.Role.CHAIR
                                "REQ-PARTICIPANT" -> Attendee.Role.REQUIRED
                                "OPT-PARTICIPANT" -> Attendee.Role.OPTIONAL
                                "NON-PARTICIPANT" -> Attendee.Role.NON_PARTICIPANT
                                else -> null
                            },
                            participation = when (attendee.getParameter<PartStat>(Parameter.PARTSTAT).orElse(null)?.value?.uppercase()) {
                                "NEEDS-ACTION" -> Attendee.Participation.NEEDS_ACTION
                                "ACCEPTED" -> Attendee.Participation.ACCEPTED
                                "DECLINED" -> Attendee.Participation.DECLINED
                                "TENTATIVE" -> Attendee.Participation.TENTATIVE
                                "DELEGATED" -> Attendee.Participation.DELEGATED
                                else -> null
                            }
                        )
                    }
                },
                status = when (event.status?.value?.uppercase()) {
                    "TENTATIVE" -> Status.TENTATIVE
                    "CONFIRMED" -> Status.CONFIRMED
                    "CANCELLED" -> Status.CANCELLED
                    else -> null
                }
            )
        }
    }
}
