package com.typoposter.app.date

import com.typoposter.app.data.Note
import org.junit.Assert.*
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

class CountdownReminderCalculatorTest {

    private val zone = ZoneId.of("UTC")
    private val nowMorning = LocalDateTime.of(2026, 12, 8, 8, 30)
    private val nowAfternoon = LocalDateTime.of(2026, 12, 8, 15, 0)

    @Test
    fun dateOnlyFutureTag_defaultsTo9AmOnDueDate() {
        val target = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Submit project report @tomorrow",
            now = nowAfternoon,
            zoneId = zone,
        )

        assertNotNull(target)
        assertEquals("@tomorrow", target!!.tag)
        assertFalse(target.hasExplicitTime)
        assertEquals(LocalDateTime.of(2026, 12, 9, 9, 0), target.triggerAt)
        assertEquals(
            Duration.between(nowAfternoon, LocalDateTime.of(2026, 12, 9, 9, 0)).toMillis(),
            target.delayMillis,
        )
    }

    @Test
    fun dateOnlyToday_schedulesBefore9AmAndIgnoresAfter9Am() {
        val beforeNine = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Morning standup @today",
            now = nowMorning,
            zoneId = zone,
        )
        assertNotNull(beforeNine)
        assertEquals(LocalDateTime.of(2026, 12, 8, 9, 0), beforeNine!!.triggerAt)

        val afterNine = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Morning standup @today",
            now = nowAfternoon,
            zoneId = zone,
        )
        assertNull(afterNine)
    }

    @Test
    fun explicitTime_schedulesAtExactDueTime() {
        val target = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Doctor appointment @5pm",
            now = nowAfternoon,
            zoneId = zone,
        )

        assertNotNull(target)
        assertTrue(target!!.hasExplicitTime)
        assertEquals(LocalDateTime.of(2026, 12, 8, 17, 0), target.triggerAt)
        assertEquals(2 * 60 * 60 * 1000L, target.delayMillis)
    }

    @Test
    fun pastDatesAndPastTimes_areIgnored() {
        val pastDate = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Old task @yesterday and @2026-12-01",
            now = nowAfternoon,
            zoneId = zone,
        )
        assertNull(pastDate)

        val pastTime = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Lunch @1pm",
            now = nowAfternoon,
            zoneId = zone,
        )
        assertNull(pastTime)
    }

    @Test
    fun multipleTags_picksNearestFutureTrigger() {
        val target = CountdownReminderCalculator.computeNextReminder(
            noteContent = "Done @yesterday, later @25 Dec, soon @tomorrow, very soon @6pm",
            now = nowAfternoon,
            zoneId = zone,
        )

        assertNotNull(target)
        assertEquals("@6pm", target!!.tag)
        assertEquals(LocalDateTime.of(2026, 12, 8, 18, 0), target.triggerAt)
    }

    @Test
    fun noTagsOrBlankNote_returnsNull() {
        assertNull(CountdownReminderCalculator.computeNextReminder("", nowAfternoon, zone))
        assertNull(CountdownReminderCalculator.computeNextReminder("Just a regular thought", nowAfternoon, zone))
    }

    @Test
    fun multiDateListNote_schedulesAllUniqueTimestampsAndExtractsExactAndGroupedDueLines() {
        val camDetailsContent = """
            **Cam Details**
            1. Main gate 500 @10 dec
            2. **Office recharge 710** @12 dec
            3. Store cam 400 @14 dec
            4. Garage 350 @16 dec
            5. Lobby 600 @18 dec
            6. Terrace 450 @20 dec
            7. Back gate 300 @22 dec
            8. ## [h1]1Vr Tripathy 350[/h1] @30 dec
            9. Parking 550 @24 dec
            10. Studio 700 @26 dec
            11. Annex 420 @28 dec
            12. Roof B 380 @2 jan
            13. **Surajnath Sir 300** @ 30 dec
            14. Shop 299 @3jan
            15. Warehouse 850 @24mar
            16. Leap check @30feb
        """.trimIndent()

        val note = Note(
            id = "cam_1",
            title = "Cam Details",
            content = camDetailsContent,
            updatedAt = nowAfternoon.atZone(zone).toInstant().toEpochMilli(),
            isLocked = false,
        )

        // All 15 unique trigger dates should be scheduled (16 lines with 2 sharing 30 Dec -> 15 unique groups)
        val groups = CountdownReminderCalculator.computeAllReminders(
            noteContent = note.content,
            now = nowAfternoon,
            zoneId = zone,
        )
        assertEquals(15, groups.size)

        // 1. Verify @12 dec extracts ONLY "2. Office recharge 710" with markdown stripped
        val dec12Group = groups.first { it.triggerAt == LocalDateTime.of(2026, 12, 12, 9, 0) }
        val dec12Content = CountdownReminderCalculator.buildNotificationContent(
            note = note,
            triggerTimestampEpochMs = dec12Group.triggerTimestampEpochMs,
            zoneId = zone,
        )
        assertNotNull(dec12Content)
        assertEquals("Cam Details · 12 Dec", dec12Content!!.title)
        assertEquals("2. Office recharge 710", dec12Content.collapsedText)
        assertEquals("2. Office recharge 710", dec12Content.expandedText)
        assertEquals(listOf("2. Office recharge 710"), dec12Content.dueLines)

        // 2. Verify @30 dec groups BOTH line 8 and line 13 together
        val dec30Group = groups.first { it.triggerAt == LocalDateTime.of(2026, 12, 30, 9, 0) }
        val dec30Content = CountdownReminderCalculator.buildNotificationContent(
            note = note,
            triggerTimestampEpochMs = dec30Group.triggerTimestampEpochMs,
            zoneId = zone,
        )
        assertNotNull(dec30Content)
        assertEquals("Cam Details · 2 due (30 Dec)", dec30Content!!.title)
        assertEquals("1Vr Tripathy 350, Surajnath Sir 300", dec30Content.collapsedText)
        assertEquals(
            "• 8. 1Vr Tripathy 350\n• 13. Surajnath Sir 300",
            dec30Content.expandedText,
        )
        assertEquals(
            listOf("8. 1Vr Tripathy 350", "13. Surajnath Sir 300"),
            dec30Content.dueLines,
        )
    }

    @Test
    fun lockedNote_strictlyRedactsTitleAndBody() {
        val secretNote = Note(
            id = "secret_1",
            title = "Bank PINs",
            content = "ATM code 9944 due @12 dec\nVault 1234 @30 dec",
            updatedAt = nowAfternoon.atZone(zone).toInstant().toEpochMilli(),
            isLocked = true,
        )

        val groups = CountdownReminderCalculator.computeAllReminders(
            noteContent = secretNote.content,
            now = nowAfternoon,
            zoneId = zone,
        )
        assertEquals(2, groups.size)

        val notif = CountdownReminderCalculator.buildNotificationContent(
            note = secretNote,
            triggerTimestampEpochMs = groups.first().triggerTimestampEpochMs,
            zoneId = zone,
        )
        assertNotNull(notif)
        assertEquals("Locked Note · Reminder due", notif!!.title)
        assertEquals("Unlock TypoPoster to view details", notif.collapsedText)
        assertEquals("Unlock TypoPoster to view details", notif.expandedText)
        assertFalse(notif.title.contains("Bank PINs"))
        assertFalse(notif.expandedText.contains("9944"))
    }

    @Test
    fun tinyDueLine_includesNextLineContext() {
        val note = Note(
            id = "n_short",
            title = "Errands",
            content = "@12 dec\nPick up passport from office",
            updatedAt = nowAfternoon.atZone(zone).toInstant().toEpochMilli(),
            isLocked = false,
        )
        val group = CountdownReminderCalculator.computeAllReminders(note.content, nowAfternoon, zone).single()
        val notif = CountdownReminderCalculator.buildNotificationContent(note, group.triggerTimestampEpochMs, zone)

        assertNotNull(notif)
        assertEquals("Errands · 12 Dec", notif!!.title)
        assertEquals("Pick up passport from office", notif.collapsedText)
    }
}
