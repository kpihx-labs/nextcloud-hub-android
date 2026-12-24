package org.nextcloudhub.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationParserTest {
    private val origin = "https://cloud.example.com"

    private val ocsBody = """
        {
          "ocs": {
            "meta": {
              "status": "ok",
              "statuscode": 200,
              "message": "OK"
            },
            "data": [
              {
                "notification_id": 3298,
                "app": "mail_notifier",
                "user": "alice",
                "timestamp": 1735689600,
                "subject": "New message",
                "message": "Hello from Bob",
                "link": "/apps/mail/#/box/5/message/3298",
                "type": "mail",
                "object_type": "message",
                "object_id": "3298"
              },
              {
                "notification_id": 3299,
                "app": "dav",
                "subject": "Event reminder",
                "message": "Standup in 10 minutes",
                "link": "/apps/calendar/?view=day"
              },
              {
                "notification_id": 3300,
                "app": "spreed",
                "subject": "Mention in Talk",
                "message": "@alice hello",
                "link": "https://cloud.example.com/apps/spreed/room/abc"
              },
              {
                "notification_id": 3301,
                "app": "notes",
                "subject": "Notes updated",
                "message": "Check your notes"
              }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun parsesOcsV2NotificationList() {
        val items = NotificationParser.parseOcsList(ocsBody)
        assertEquals(4, items.size)

        assertEquals("3298", items[0].id)
        assertEquals(3298L, items[0].sortId())
        assertEquals("mail_notifier", items[0].app)
        assertEquals(NotificationChannels.MAIL, NotificationParser.channelFor(items[0].app))
        assertEquals("New message", items[0].subject)
        assertEquals("Hello from Bob", items[0].message)
        assertEquals("/apps/mail/#/box/5/message/3298", items[0].link)
        assertEquals(1_735_689_600_000L, items[0].timestampMillis)

        assertEquals(NotificationChannels.CALENDAR, NotificationParser.channelFor(items[1].app))
        assertEquals(NotificationChannels.TALK, NotificationParser.channelFor(items[2].app))
        assertEquals(NotificationChannels.GENERAL, NotificationParser.channelFor(items[3].app))
    }

    @Test
    fun mapsNotificationAppsToDedicatedChannels() {
        assertEquals(NotificationChannels.MAIL, NotificationParser.channelFor("mail"))
        assertEquals(NotificationChannels.MAIL, NotificationParser.channelFor("mail_notifier"))
        assertEquals(NotificationChannels.MAIL, NotificationParser.channelFor("MAIL_NOTIFIER"))
        assertEquals(NotificationChannels.CALENDAR, NotificationParser.channelFor("dav"))
        assertEquals(NotificationChannels.CALENDAR, NotificationParser.channelFor("calendar"))
        assertEquals(NotificationChannels.TALK, NotificationParser.channelFor("spreed"))
        assertEquals(NotificationChannels.TALK, NotificationParser.channelFor("talk"))
        assertEquals(NotificationChannels.GENERAL, NotificationParser.channelFor("notes"))
        assertEquals(NotificationChannels.GENERAL, NotificationParser.channelFor(""))
    }

    @Test
    fun resolvesRelativeAndAbsoluteSameOriginDeepLinks() {
        assertEquals(
            "$origin/apps/mail/#/box/5/message/3298",
            NotificationParser.resolveDeepLink(
                origin, "mail_notifier", "/apps/mail/#/box/5/message/3298"
            )
        )
        assertEquals(
            "$origin/apps/calendar/?view=day",
            NotificationParser.resolveDeepLink(origin, "dav", "/apps/calendar/?view=day")
        )
        assertEquals(
            "$origin/apps/mail/?filter=unread#/thread/12",
            NotificationParser.resolveDeepLink(origin, "mail", "apps/mail/?filter=unread#/thread/12")
        )
        assertEquals(
            "$origin/apps/spreed/room/abc",
            NotificationParser.resolveDeepLink(origin, "spreed", "$origin/apps/spreed/room/abc")
        )
    }

    @Test
    fun rejectsForeignAndProtocolRelativeLinks() {
        assertEquals(
            "$origin/apps/mail/",
            NotificationParser.resolveDeepLink(origin, "mail_notifier", "https://other.example.org/phishing")
        )
        assertEquals(
            "$origin/apps/mail/",
            NotificationParser.resolveDeepLink(origin, "mail", "//other.example.org/apps/mail/")
        )
        assertEquals(
            "$origin/apps/mail/",
            NotificationParser.resolveDeepLink(origin, "mail", "http://cloud.example.com/apps/mail/")
        )
    }

    @Test
    fun fallsBackToModulePathWhenLinkIsBlank() {
        assertEquals("$origin/apps/mail/", NotificationParser.resolveDeepLink(origin, "mail_notifier", null))
        assertEquals("$origin/apps/mail/", NotificationParser.resolveDeepLink(origin, "mail", "  "))
        assertEquals("$origin/apps/calendar/", NotificationParser.resolveDeepLink(origin, "dav", ""))
        assertEquals("$origin/apps/calendar/", NotificationParser.resolveDeepLink(origin, "calendar", null))
        assertEquals("$origin/apps/spreed/", NotificationParser.resolveDeepLink(origin, "spreed", null))
        assertEquals("$origin/apps/spreed/", NotificationParser.resolveDeepLink(origin, "talk", ""))
        assertEquals("$origin/apps/dashboard/", NotificationParser.resolveDeepLink(origin, "notes", null))
        assertEquals("$origin/apps/dashboard/", NotificationParser.resolveDeepLink(origin, "custom_app", ""))
    }

    @Test
    fun handlesEmptyMalformedAndWrappedOcsBodies() {
        assertTrue(NotificationParser.parseOcsList("").isEmpty())
        assertTrue(NotificationParser.parseOcsList("not json").isEmpty())
        assertTrue(NotificationParser.parseOcsList("""{"ocs":{"data":[]}}""").isEmpty())
        val single = NotificationParser.parseOcsList(
            """{"ocs":{"data":{"notification_id":"42","app":"mail","subject":"S","message":"M"}}}"""
        )
        assertEquals(1, single.size)
        assertEquals("42", single[0].id)
        assertEquals(42L, single[0].sortId())
    }

    @Test
    fun parsesIsoTimestampsAndDefaultsSubject() {
        val body = """
            {"ocs":{"data":[{"notification_id":"7","app":"mail","datetime":"2025-01-01T00:00:00+00:00","message":"M"}]}}
        """.trimIndent()
        val item = NotificationParser.parseOcsList(body).single()
        assertEquals("", item.subject)
        assertEquals("M", item.message)
        assertEquals(1_735_689_600_000L, item.timestampMillis)
    }
}
