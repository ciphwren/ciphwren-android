package com.ciphwren.android.details

import at.bitfire.ical4android.InvalidCalendarException
import at.bitfire.ical4android.Task
import java.io.IOException
import java.io.StringReader
import java.time.Instant

/** A task (VTODO). */
data class TaskDetails(
    val title: String?,
    val start: ItemTime?,
    val due: ItemTime?,
    val completed: Instant?,
    val status: Status?,
    val percentComplete: Int?,
    val priority: Priority?,
    val description: String?,
    val location: String?,
    val organizer: Person?,
    val repeat: Repeat?,
    val reminders: List<Reminder>
) : ItemDetails {

    enum class Status { NEEDS_ACTION, IN_PROCESS, COMPLETED, CANCELLED }

    /** PRIORITY 1–4 is high, 5 medium, 6–9 low; 0 (undefined) is `null`. */
    enum class Priority { HIGH, MEDIUM, LOW }

    companion object {
        /** @throws InvalidItemException if [content] has no readable task */
        fun parse(content: String): TaskDetails {
            val task = try {
                Task.tasksFromReader(StringReader(content)).firstOrNull()
            } catch (e: InvalidCalendarException) {
                throw InvalidItemException("Couldn't read task", e)
            } catch (e: IOException) {
                throw InvalidItemException("Couldn't read task", e)
            } ?: throw InvalidItemException("No task")
            return of(task)
        }

        fun of(task: Task): TaskDetails =
            TaskDetails(
                title = task.summary.orNullIfBlank(),
                start = task.dtStart?.let { ItemTime.of(it) },
                due = task.due?.let { ItemTime.of(it) },
                completed = task.completedAt?.date,
                status = when (task.status?.value?.uppercase()) {
                    "NEEDS-ACTION" -> Status.NEEDS_ACTION
                    "IN-PROCESS" -> Status.IN_PROCESS
                    "COMPLETED" -> Status.COMPLETED
                    "CANCELLED" -> Status.CANCELLED
                    else -> null
                },
                percentComplete = task.percentComplete,
                priority = when (task.priority) {
                    in 1..4 -> Priority.HIGH
                    5 -> Priority.MEDIUM
                    in 6..9 -> Priority.LOW
                    else -> null
                },
                description = task.description.orNullIfBlank(),
                location = task.location.orNullIfBlank(),
                organizer = task.organizer?.let { Person.of(it, it.calAddress) },
                repeat = task.rRule?.let { Repeat.of(it) },
                reminders = task.alarms.mapNotNull { Reminder.of(it) }
            )
    }
}
