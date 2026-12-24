package org.nextcloudhub.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/** Android notification channel identifiers created by this application. */
object NotificationChannels {
    const val MAIL = "nc_mail"
    const val CALENDAR = "nc_calendar"
    const val TALK = "nc_talk"
    const val GENERAL = "nc_general"
}

/** A single Nextcloud OCS notification entry. */
data class OcsNotification(
    val id: String,
    val app: String,
    val subject: String,
    val message: String,
    val link: String,
    val timestampMillis: Long?
) {
    /** Numeric sort key used to detect notifications newer than the last seen one. */
    fun sortId(): Long = id.toLongOrNull() ?: 0L
}

/**
 * Pure parsing and routing rules for the Nextcloud OCS notification API.
 * No Android framework types are referenced here so everything is JVM-unit-testable.
 */
object NotificationParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseOcsList(body: String): List<OcsNotification> = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val ocs = root["ocs"] as? JsonObject ?: return emptyList()
        val data = ocs["data"] ?: return emptyList()
        when (data) {
            is JsonArray -> data.mapNotNull { element -> parseNotification(element) }
            is JsonObject -> listOfNotNull(parseNotification(data))
            else -> emptyList()
        }
    }.getOrDefault(emptyList())

    private fun parseNotification(element: JsonElement): OcsNotification? {
        val obj = element as? JsonObject ?: return null
        val id = obj.string("notification_id") ?: obj.string("id") ?: return null
        if (id.isBlank()) return null
        return OcsNotification(
            id = id,
            app = obj.string("app").orEmpty(),
            subject = obj.string("subject").orEmpty(),
            message = obj.string("message").orEmpty(),
            link = obj.string("link").orEmpty(),
            timestampMillis = parseTimestamp(obj)
        )
    }

    /** Maps a Nextcloud app id to one of this app's native notification channels. */
    fun channelFor(app: String): String {
        val normalized = app.trim().lowercase(Locale.ROOT)
        return when {
            normalized == "mail" || normalized == "mail_notifier" ||
                normalized == "mailnotifier" || normalized.startsWith("mail") ->
                NotificationChannels.MAIL
            normalized == "dav" || normalized == "calendar" || normalized == "caldav" ||
                normalized.startsWith("dav") || normalized.startsWith("calendar") ->
                NotificationChannels.CALENDAR
            normalized == "spreed" || normalized == "talk" ||
                normalized.startsWith("spreed") || normalized.startsWith("talk") ->
                NotificationChannels.TALK
            else -> NotificationChannels.GENERAL
        }
    }

    /** Fallback in-app module path for a Nextcloud app id. */
    fun modulePathFor(app: String): String {
        val normalized = app.trim().lowercase(Locale.ROOT)
        return when {
            normalized == "mail" || normalized == "mail_notifier" ||
                normalized == "mailnotifier" || normalized.startsWith("mail") -> "/apps/mail/"
            normalized == "dav" || normalized == "calendar" || normalized == "caldav" ||
                normalized.startsWith("dav") || normalized.startsWith("calendar") -> "/apps/calendar/"
            normalized == "spreed" || normalized == "talk" ||
                normalized.startsWith("spreed") || normalized.startsWith("talk") -> "/apps/spreed/"
            else -> "/apps/dashboard/"
        }
    }

    /**
     * Resolves a notification link to an absolute in-app URL on the configured origin.
     * Relative links are prefixed with the origin; blank or foreign absolute links fall back
     * to the module URL for the notification's app.
     */
    fun resolveDeepLink(originInput: String, app: String, rawLink: String?): String {
        val origin = UrlRules.normalizeOrigin(originInput) ?: originInput.trim().trimEnd('/')
        val link = rawLink?.trim().orEmpty()
        if (link.isEmpty()) return origin + modulePathFor(app)
        if (link.startsWith("/") && !link.startsWith("//")) return origin + link
        if (link.startsWith("//")) return origin + modulePathFor(app)

        val lower = link.lowercase(Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            if (lower.startsWith("https://")) {
                val target = runCatching { URI(link) }.getOrNull()
                val originUri = runCatching { URI(origin) }.getOrNull()
                if (target != null && originUri != null &&
                    target.host.equals(originUri.host, ignoreCase = true) &&
                    effectivePort(target) == effectivePort(originUri)
                ) {
                    return buildString {
                        append(origin)
                        append(target.rawPath.orEmpty())
                        target.rawQuery?.let { append('?').append(it) }
                        target.rawFragment?.let { append('#').append(it) }
                    }
                }
            }
            return origin + modulePathFor(app)
        }
        return origin + "/" + link.trimStart('/')
    }

    private fun effectivePort(uri: URI): Int =
        if (uri.port != -1) uri.port else if (uri.scheme.equals("https", true)) 443 else 80

    private fun parseTimestamp(obj: JsonObject): Long? {
        val raw = obj.string("datetime") ?: obj.string("timestamp")
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { value ->
            return if (value in 1..9_999_999_999L) value * 1000 else value
        }
        return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    private fun JsonObject.string(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.contentOrNull
    }
}
