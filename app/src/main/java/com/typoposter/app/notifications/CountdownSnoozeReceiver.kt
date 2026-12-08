package com.typoposter.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat

/**
 * Handles the "Snooze 15m" action on a countdown deadline notification.
 * Immediately dismisses the notification and schedules a 15-minute WorkManager reminder
 * carrying the same noteId and triggerTimestamp so the exact due items reappear.
 */
class CountdownSnoozeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SNOOZE) return

        val noteId = intent.getStringExtra(EXTRA_NOTE_ID) ?: return
        val triggerTimestamp = intent.getLongExtra(EXTRA_TRIGGER_TIMESTAMP, -1L)
        if (triggerTimestamp <= 0L) return

        val notificationId = intent.getIntExtra(
            EXTRA_NOTIFICATION_ID,
            CountdownScheduler.notificationIdFor(noteId, triggerTimestamp),
        )

        NotificationManagerCompat.from(context).cancel(notificationId)
        CountdownScheduler.scheduleSnooze15m(
            context = context,
            noteId = noteId,
            triggerTimestampEpochMs = triggerTimestamp,
        )
    }

    companion object {
        const val ACTION_SNOOZE = "com.typoposter.app.ACTION_SNOOZE_REMINDER"
        const val EXTRA_NOTE_ID = "extra_snooze_note_id"
        const val EXTRA_TRIGGER_TIMESTAMP = "extra_snooze_trigger_ts"
        const val EXTRA_NOTIFICATION_ID = "extra_snooze_notif_id"
    }
}
