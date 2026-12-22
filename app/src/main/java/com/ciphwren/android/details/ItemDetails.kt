package com.ciphwren.android.details

import at.bitfire.ical4android.DateUtils
import net.fortuna.ical4j.model.Parameter
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.WeekDay
import net.fortuna.ical4j.model.component.VAlarm
import net.fortuna.ical4j.model.parameter.Cn
import net.fortuna.ical4j.model.parameter.Related
import net.fortuna.ical4j.model.property.DateProperty
import net.fortuna.ical4j.model.property.RRule
import net.fortuna.ical4j.model.property.Trigger
import net.fortuna.ical4j.transform.recurrence.Frequency
import java.net.URI
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.OffsetDateTime
import java.time.Period
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.Temporal
import java.time.temporal.TemporalAmount
import kotlin.jvm.optionals.getOrNull

/**
 * What an event, task or contact holds, read from its decrypted iCalendar/vCard content.
 *
 * Plain values only (no Android classes, no ical4j/ez-vcard objects), so the model runs on the
 * JVM and two versions of an item can be compared field by field. Fields the item doesn't have
 * are `null` or empty lists.
 */
sealed interface ItemDetails {

    enum class Type { EVENT, TASK, CONTACT }

    companion object {
        /**
         * Reads [content] as the given type.
         *
         * @throws InvalidItemException if the content can't be read
         */
        fun parse(type: Type, content: String): ItemDetails =
            when (type) {
                Type.EVENT -> EventDetails.parse(content)
                Type.TASK -> TaskDetails.parse(content)
                Type.CONTACT -> ContactDetails.parse(content)
            }
    }
}

class InvalidItemException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A date or date/time value of an iCalendar property. */
sealed interface ItemTime {

    /** DATE value (all-day). */
    data class Date(val date: LocalDate) : ItemTime

    /** DATE-TIME in a time zone; [tzId] is the TZID as written in the item. */
    data class Zoned(val dateTime: ZonedDateTime, val tzId: String) : ItemTime

    /** DATE-TIME in UTC (or with a fixed offset): an instant, not tied to a time zone. */
    data class Utc(val instant: Instant) : ItemTime

    /** Floating DATE-TIME: the same wall-clock time in every time zone. */
    data class Floating(val dateTime: LocalDateTime) : ItemTime

    /** The instant this value stands for when read in [zone] (dates: start of the day). */
    fun toInstant(zone: ZoneId): Instant =
        when (this) {
            is Date -> date.atStartOfDay(zone).toInstant()
            is Zoned -> dateTime.toInstant()
            is Utc -> instant
            is Floating -> dateTime.atZone(zone).toInstant()
        }

    companion object {
        fun of(temporal: Temporal, tzId: String? = null): ItemTime =
            when (temporal) {
                is LocalDate -> Date(temporal)
                is ZonedDateTime ->
                    if (temporal.zone is ZoneOffset)
                        Utc(temporal.toInstant())
                    else
                        Zoned(temporal, tzId ?: temporal.zone.id)
                is OffsetDateTime -> Utc(temporal.toInstant())
                is Instant -> Utc(temporal)
                is LocalDateTime -> Floating(temporal)
                else -> throw InvalidItemException("Unsupported date/time type ${temporal::class.java.name}")
            }

        internal fun of(property: DateProperty<*>): ItemTime = of(property.date, DateUtils.tzId(property))
    }
}

/** An organiser or attendee: [address] is the e-mail address (or the calendar address if it isn't mailto:). */
data class Person(val name: String?, val address: String?) {
    companion object {
        internal fun of(property: Property, calAddress: URI?): Person? {
            val name = property.getParameter<Cn>(Parameter.CN).getOrNull()?.value?.takeIf { it.isNotBlank() }
            val address = calAddress?.let {
                if (it.scheme.equals("mailto", true)) it.schemeSpecificPart else it.toString()
            }?.takeIf { it.isNotBlank() }
            return if (name == null && address == null) null else Person(name, address)
        }
    }
}

/** A reminder (VALARM) of an event or task. */
sealed interface Reminder {

    /** At [offset] from the start (or the end, if [fromEnd]); negative offsets are before it. */
    data class Relative(val offset: Duration, val fromEnd: Boolean) : Reminder

    /** At a fixed time. */
    data class Absolute(val time: Instant) : Reminder

    companion object {
        internal fun of(alarm: VAlarm): Reminder? {
            val trigger = alarm.getProperty<Trigger>(Property.TRIGGER).getOrNull() ?: return null
            if (trigger.isAbsolute)
                return Absolute(trigger.date)
            val amount = trigger.duration ?: return null
            val fromEnd = trigger.getParameter<Related>(Parameter.RELATED).getOrNull() == Related.END
            return Relative(amount.toDuration(), fromEnd)
        }

        private fun TemporalAmount.toDuration(): Duration =
            when (this) {
                is Duration -> this
                is Period -> Duration.ofDays(toTotalMonths() * 30 + days)
                else -> Duration.from(this)
            }
    }
}

/**
 * A repeat rule (RRULE). [rule] is the rule as written; [pattern] is `null` when the rule uses
 * parts that [Pattern] doesn't describe (show [rule] then).
 */
data class Repeat(val rule: String, val pattern: Pattern?, val until: ItemTime?, val count: Int?) {

    sealed interface Pattern {
        /** Every [interval] days/weeks/months/years (at least 1). */
        val interval: Int

        data class Daily(override val interval: Int) : Pattern

        /** On [days] (empty: on the weekday of the start). */
        data class Weekly(override val interval: Int, val days: List<DayOfWeek>) : Pattern

        /** On [day] of the month (`-1`: the last day; `null`: the day of the start). */
        data class MonthlyOnDay(override val interval: Int, val day: Int?) : Pattern

        /** On the [week]th (1 to 5, or `-1` for the last) [day] of the month. */
        data class MonthlyOnWeekday(override val interval: Int, val week: Int, val day: DayOfWeek) : Pattern

        /** On [day] of [month] (`null`: the date of the start). */
        data class Yearly(override val interval: Int, val month: Month?, val day: Int?) : Pattern
    }

    companion object {
        internal fun of(rRule: RRule<*>): Repeat {
            val recur = rRule.recur
            return Repeat(
                rule = rRule.value,
                pattern = patternOf(recur),
                until = recur.until?.let { ItemTime.of(it) },
                count = recur.count.takeIf { it > 0 }
            )
        }

        private fun patternOf(recur: net.fortuna.ical4j.model.Recur<*>): Pattern? {
            if (recur.hourList.isNotEmpty() || recur.minuteList.isNotEmpty() || recur.secondList.isNotEmpty() ||
                recur.setPosList.isNotEmpty() || recur.weekNoList.isNotEmpty() || recur.yearDayList.isNotEmpty() ||
                recur.experimentalValues.isNotEmpty() || recur.skip != null)
                return null

            val interval = recur.interval.coerceAtLeast(1)
            val days = recur.dayList
            val monthDays = recur.monthDayList
            val months = recur.monthList
            return when (recur.frequency) {
                Frequency.DAILY ->
                    if (days.isEmpty() && monthDays.isEmpty() && months.isEmpty()) Pattern.Daily(interval) else null
                Frequency.WEEKLY ->
                    if (monthDays.isEmpty() && months.isEmpty() && days.all { it.offset == 0 })
                        Pattern.Weekly(interval, days.mapNotNull { WeekDay.getDayOfWeek(it) }.distinct().sorted())
                    else
                        null
                Frequency.MONTHLY -> when {
                    months.isNotEmpty() -> null
                    days.isEmpty() && monthDays.isEmpty() -> Pattern.MonthlyOnDay(interval, null)
                    days.isEmpty() && monthDays.size == 1 && (monthDays[0] in 1..31 || monthDays[0] == -1) ->
                        Pattern.MonthlyOnDay(interval, monthDays[0])
                    monthDays.isEmpty() && days.size == 1 && (days[0].offset in 1..5 || days[0].offset == -1) ->
                        WeekDay.getDayOfWeek(days[0])?.let { Pattern.MonthlyOnWeekday(interval, days[0].offset, it) }
                    else -> null
                }
                Frequency.YEARLY -> when {
                    days.isNotEmpty() || months.size > 1 || monthDays.size > 1 -> null
                    months.isEmpty() && monthDays.isEmpty() -> Pattern.Yearly(interval, null, null)
                    months.size == 1 && !months[0].isLeapMonth && months[0].monthOfYear in 1..12 && monthDays.size == 1 &&
                            monthDays[0] in 1..Month.of(months[0].monthOfYear).maxLength() ->
                        Pattern.Yearly(interval, Month.of(months[0].monthOfYear), monthDays[0])
                    else -> null
                }
                else -> null
            }
        }
    }
}

/** [start] plus [amount], or `null` if they don't fit (a time span added to a date). */
internal fun endFromDuration(start: Temporal, amount: TemporalAmount): Temporal? =
    try {
        start.plus(amount)
    } catch (_: DateTimeException) {
        null
    }

internal fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }
