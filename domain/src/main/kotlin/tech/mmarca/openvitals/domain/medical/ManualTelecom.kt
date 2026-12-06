package tech.mmarca.openvitals.domain.medical

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How a doctor, a clinic or a place is reached: FHIR's contact point systems the app acts on. */
enum class ContactSystem(val code: String) {
    PHONE("phone"),
    EMAIL("email"),
    LINK("url"),
    ;

    companion object {
        /**
         * The system of a `telecom` entry, or null for one the app only shows, such as a fax. An
         * entry that names none is an email address when it has an `@`, else a phone number.
         */
        fun of(entry: JsonObject): ContactSystem? {
            val system = entry.string("system") ?: return if ('@' in entry.string("value").orEmpty()) EMAIL else PHONE
            return entries.firstOrNull { it.code == system }
        }
    }
}

/**
 * A directory record's `telecom` and the three fields of the form. The form holds the first phone
 * number, the first email address and the first link; every other entry stays as it is stored.
 */
internal object ManualTelecom {
    fun value(json: JsonObject, system: ContactSystem): String = owned(json.objects("telecom"), system)?.string("value").orEmpty()

    /**
     * The `telecom` to write: the three fields, each in the stored entry it came from so a `use`
     * or a `rank` beside it is kept, then the stored entries the form does not hold. Null when
     * that leaves nothing, as Health Connect refuses an empty list.
     */
    fun write(draft: ManualRecordDraft, stored: JsonObject): JsonArray? {
        val entries = stored.objects("telecom")
        val kept = ContactSystem.entries.mapNotNull { owned(entries, it) }
        val written = listOf(
            ContactSystem.PHONE to draft.phone.trim(),
            ContactSystem.EMAIL to draft.email.trim(),
            ContactSystem.LINK to bookingLinkOf(draft.bookingLink).orEmpty(),
        ).mapNotNull { (system, value) ->
            if (value.isEmpty()) return@mapNotNull null
            (owned(entries, system) ?: JsonObject(emptyMap())).with("system", JsonPrimitive(system.code)).with("value", JsonPrimitive(value))
        }
        return (written + entries.filter { entry -> kept.none { it === entry } }).takeIf { it.isNotEmpty() }?.let(::JsonArray)
    }

    private fun owned(entries: List<JsonObject>, system: ContactSystem): JsonObject? =
        entries.firstOrNull { !it.string("value").isNullOrBlank() && ContactSystem.of(it) == system }
}

/**
 * A booking link as it is stored: [typed] itself when it is a web address, with `https://` put
 * before one typed without a scheme. Null for nothing typed, and for what is not a web address.
 */
fun bookingLinkOf(typed: String): String? {
    val link = typed.trim()
    return when {
        link.isEmpty() || link.any { it.isWhitespace() } -> null
        link.startsWith("https://", ignoreCase = true) || link.startsWith("http://", ignoreCase = true) -> link
        "://" in link || '.' !in link -> null
        else -> "https://$link"
    }
}
