package com.ciphwren.android.details

import at.bitfire.vcard4android.Contact
import at.bitfire.vcard4android.LabeledProperty
import ezvcard.parameter.VCardParameter
import ezvcard.property.Address
import ezvcard.property.DateOrTimeProperty
import java.io.IOException
import java.io.StringReader
import java.time.LocalDate

/**
 * A contact, or a contact group ([isGroup], with the UIDs of its [members]).
 *
 * [categories] are the groups written into the vCard itself (CATEGORIES); groups stored as
 * separate group vCards are found with [groupsContaining].
 */
data class ContactDetails(
    val uid: String?,
    val name: String?,
    val nickname: String?,
    val photo: Photo?,
    val phones: List<Labeled>,
    val emails: List<Labeled>,
    val addresses: List<Labeled>,
    val websites: List<Labeled>,
    val messengers: List<Labeled>,
    val organization: String?,
    val jobTitle: String?,
    val role: String?,
    val birthday: ContactDate?,
    val anniversary: ContactDate?,
    val relations: List<Labeled>,
    val note: String?,
    val categories: List<String>,
    val isGroup: Boolean,
    val members: List<String>
) : ItemDetails {

    /**
     * A value with its custom label (X-ABLabel) and its TYPE values in lower case, without
     * those that say nothing to a person (pref, voice, internet).
     */
    data class Labeled(val value: String, val label: String?, val types: List<String>)

    sealed interface ContactDate {
        data class Full(val date: LocalDate) : ContactDate
        data class Yearless(val month: Int, val day: Int) : ContactDate
        /** A date that is only text, or a partial date other than month and day. */
        data class Text(val text: String) : ContactDate
    }

    /** Photo data; equal when the bytes are equal. */
    class Photo(val bytes: ByteArray) {
        override fun equals(other: Any?) = other is Photo && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
    }

    companion object {
        private val ignoredTypes = setOf("pref", "voice", "internet", "x-internet")

        /** @throws InvalidItemException if [content] has no readable vCard */
        fun parse(content: String): ContactDetails {
            val contact = readContact(content) ?: throw InvalidItemException("No vCard")
            return of(contact)
        }

        fun of(contact: Contact): ContactDetails =
            ContactDetails(
                uid = contact.uid,
                name = contact.displayName.orNullIfBlank()
                    ?: listOfNotNull(contact.prefix, contact.givenName, contact.middleName, contact.familyName, contact.suffix)
                        .joinToString(" ").orNullIfBlank(),
                nickname = contact.nickName?.values?.firstOrNull().orNullIfBlank(),
                photo = contact.photo?.takeIf { it.isNotEmpty() }?.let { Photo(it) },
                phones = contact.phoneNumbers.mapNotNull { labeled(it, it.property.text ?: it.property.uri?.number, it.property.types) },
                emails = contact.emails.mapNotNull { labeled(it, it.property.value, it.property.types) },
                addresses = contact.addresses.mapNotNull { labeled(it, addressText(it.property), it.property.types) },
                websites = contact.urls.mapNotNull {
                    it.property.value.orNullIfBlank()?.let { url ->
                        Labeled(url, it.label.orNullIfBlank(), listOfNotNull(it.property.type?.value?.lowercase()))
                    }
                },
                messengers = contact.impps.mapNotNull {
                    it.property.handle.orNullIfBlank()?.let { handle ->
                        Labeled(handle, it.label.orNullIfBlank() ?: it.property.protocol, emptyList())
                    }
                },
                organization = contact.organization?.values?.filter { it.isNotBlank() }?.joinToString(", ").orNullIfBlank(),
                jobTitle = contact.jobTitle.orNullIfBlank(),
                role = contact.jobDescription.orNullIfBlank(),
                birthday = contact.birthDay?.let { dateOf(it) },
                anniversary = contact.anniversary?.let { dateOf(it) },
                relations = contact.relations.mapNotNull { related ->
                    (related.text ?: related.uri).orNullIfBlank()?.let { value ->
                        Labeled(value, null, typesOf(related.types))
                    }
                },
                note = contact.note.orNullIfBlank(),
                categories = contact.categories.filter { it.isNotBlank() },
                isGroup = contact.group,
                members = contact.members.toList()
            )

        /**
         * Names of the groups among [vcards] (the contents of the other items of the address
         * book) that list [uid] as a member.
         */
        fun groupsContaining(uid: String, vcards: Sequence<String>): List<String> =
            vcards
                .filter { it.contains(uid) }
                .mapNotNull { readContactOrNull(it) }
                .filter { it.group && uid in it.members }
                .mapNotNull { group -> group.displayName.orNullIfBlank() }
                .toList()

        /**
         * Names of the contacts with the given [uids] among [vcards], by UID. Only the vCards
         * whose UID is wanted are read in full.
         */
        fun namesByUid(uids: Collection<String>, vcards: Sequence<String>): Map<String, String> {
            if (uids.isEmpty())
                return emptyMap()
            val wanted = uids.toSet()
            val names = mutableMapOf<String, String>()
            for (vcard in vcards) {
                val uid = uidOf(vcard)
                if (uid == null || uid !in wanted)
                    continue
                readContactOrNull(vcard)?.let { contact ->
                    of(contact).name?.let { names[uid] = it }
                }
            }
            return names
        }

        /** UID property line: optional group, parameters, value */
        private val uidLine = Regex("^(?:[\\w-]+\\.)?UID(?:;[^:\\r\\n]*)?:([^\\r\\n]*)", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

        /** The UID of a vCard, without "urn:uuid:", as vcard4android reads it. */
        private fun uidOf(vcard: String): String? {
            val match = uidLine.find(vcard) ?: return null
            val value = StringBuilder(match.groupValues[1])
            // folded lines: a line break followed by a space or tab continues the value
            var i = match.range.last + 1
            while (true) {
                var next = i
                if (next < vcard.length && vcard[next] == '\r')
                    next++
                if (next < vcard.length && vcard[next] == '\n')
                    next++
                else
                    break
                if (next >= vcard.length || (vcard[next] != ' ' && vcard[next] != '\t'))
                    break
                val end = vcard.indexOfAny(charArrayOf('\r', '\n'), next + 1).let { if (it < 0) vcard.length else it }
                value.append(vcard, next + 1, end)
                i = end
            }
            val uid = value.trim().toString()
            return (if (uid.startsWith("urn:uuid:", true)) uid.substring(9) else uid).ifEmpty { null }
        }

        private fun readContact(content: String): Contact? =
            try {
                Contact.fromReader(StringReader(content), null).firstOrNull()
            } catch (e: IOException) {
                throw InvalidItemException("Couldn't read vCard", e)
            }

        private fun readContactOrNull(content: String): Contact? =
            try {
                readContact(content)
            } catch (_: InvalidItemException) {
                null
            }

        private fun labeled(property: LabeledProperty<*>, value: String?, types: List<VCardParameter>): Labeled? =
            value.orNullIfBlank()?.let { Labeled(it, property.label.orNullIfBlank(), typesOf(types)) }

        private fun typesOf(types: List<VCardParameter>): List<String> =
            types.mapNotNull { it.value?.lowercase() }.filterNot { it in ignoredTypes }

        private fun addressText(address: Address): String? =
            address.label.orNullIfBlank()
                ?: listOf(
                    address.poBoxes.joinToString(" "),
                    address.extendedAddressFull,
                    address.streetAddressFull,
                    listOfNotNull(address.postalCode, address.locality).joinToString(" "),
                    address.region,
                    address.country
                ).mapNotNull { it.orNullIfBlank() }.joinToString("\n").orNullIfBlank()

        private fun dateOf(property: DateOrTimeProperty): ContactDate? {
            property.date?.let { temporal ->
                Contact.toLocalDate(temporal)?.let { return ContactDate.Full(it) }
            }
            property.partialDate?.let { partial ->
                val month = partial.month
                val day = partial.date
                // only real dates (Month.maxLength: 29 for February)
                return if (month != null && day != null && partial.year == null && month in 1..12 &&
                    day in 1..java.time.Month.of(month).maxLength())
                    ContactDate.Yearless(month, day)
                else
                    ContactDate.Text(partial.toISO8601(false))
            }
            return property.text.orNullIfBlank()?.let { ContactDate.Text(it) }
        }
    }
}
