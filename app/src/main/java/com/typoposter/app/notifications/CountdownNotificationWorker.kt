package com.typoposter.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.typoposter.app.MainActivity
import com.typoposter.app.R
import com.typoposter.app.data.Note
import com.typoposter.app.data.NoteStore
import com.typoposter.app.date.CountdownReminderCalculator
import com.typoposter.app.date.NotificationDisplayContent
import kotlinx.coroutines.flow.first
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

class CountdownNotificationWorker(
    context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val noteId = inputData.getString(KEY_NOTE_ID) ?: return Result.success()
        val triggerTimestamp = inputData.getLong(KEY_TRIGGER_TIMESTAMP, -1L)
        if (triggerTimestamp <= 0L) return Result.success()

        val store = NoteStore(applicationContext)
        val remindersEnabled = store.countdownRemindersEnabled.first()
        if (!remindersEnabled) return Result.success()

        val note = store.getNoteById(noteId) ?: return Result.success()

        val content = CountdownReminderCalculator.buildNotificationContent(
            note = note,
            triggerTimestampEpochMs = triggerTimestamp,
        ) ?: return Result.success()

        showReminderNotification(
            note = note,
            triggerTimestamp = triggerTimestamp,
            content = content,
        )

        return Result.success()
    }

    private fun showReminderNotification(
        note: Note,
        triggerTimestamp: Long,
        content: NotificationDisplayContent,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        CountdownScheduler.ensureNotificationChannel(applicationContext)

        val notificationId = CountdownScheduler.notificationIdFor(note.id, triggerTimestamp)

        val tapIntent = Intent(applicationContext, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("EXTRA_NOTE_ID", note.id)
            putExtra("EXTRA_ACTION", if (note.isLocked) "ACTION_UNLOCK" else "ACTION_VIEW")
        }

        val tapPendingIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(applicationContext, CountdownSnoozeReceiver::class.java).apply {
            action = CountdownSnoozeReceiver.ACTION_SNOOZE
            putExtra(CountdownSnoozeReceiver.EXTRA_NOTE_ID, note.id)
            putExtra(CountdownSnoozeReceiver.EXTRA_TRIGGER_TIMESTAMP, triggerTimestamp)
            putExtra(CountdownSnoozeReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }

        val snoozePendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            notificationId xor 0x5A5A5A5A,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, CountdownScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(content.title)
            .setContentText(content.collapsedText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.expandedText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(tapPendingIntent)
            .addAction(
                R.drawable.ic_notification,
                "Snooze 15m",
                snoozePendingIntent
            )
            .build()

        try {
            NotificationManagerCompat.from(applicationContext)
                .notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently
        }
    }

    companion object {
        const val KEY_NOTE_ID = "note_id"
        const val KEY_TRIGGER_TIMESTAMP = "trigger_timestamp"
    }
}

object CountdownScheduler {

    const val CHANNEL_ID = "countdown_reminders"
    const val CHANNEL_NAME = "Countdown Reminders"
    const val TAG_REMINDER = "countdown_reminder"
    private const val SNOOZE_MINUTES = 15L

    fun noteTag(noteId: String): String = "countdown_note_$noteId"

    fun uniqueWorkName(noteId: String, triggerTimestampEpochMs: Long): String =
        "countdown_reminder_${noteId}_$triggerTimestampEpochMs"

    fun snoozeWorkName(noteId: String, triggerTimestampEpochMs: Long): String =
        "countdown_snooze_${noteId}_$triggerTimestampEpochMs"

    fun notificationIdFor(noteId: String, triggerTimestampEpochMs: Long): Int {
        val tsMix = (triggerTimestampEpochMs xor (triggerTimestampEpochMs ushr 32)).toInt()
        return (noteId.hashCode() * 31) xor tsMix
    }

    fun ensureNotificationChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Offline deadline reminders for @date and @time note countdowns"
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun scheduleForNote(
        context: Context,
        note: Note,
        remindersEnabled: Boolean,
        now: LocalDateTime = LocalDateTime.now(),
    ) {
        val wm = WorkManager.getInstance(context)
        // Always cancel stale scheduled and snoozed jobs for this note before rescheduling
        wm.cancelAllWorkByTag(noteTag(note.id))
        wm.cancelUniqueWork("countdown_reminder_${note.id}")

        if (!remindersEnabled) return

        val groups = CountdownReminderCalculator.computeAllReminders(note.content, now)
        if (groups.isEmpty()) return

        ensureNotificationChannel(context)

        groups.forEach { group ->
            val request = OneTimeWorkRequestBuilder<CountdownNotificationWorker>()
                .setInitialDelay(group.delayMillis, TimeUnit.MILLISECONDS)
                .setInputData(
                    workDataOf(
                        CountdownNotificationWorker.KEY_NOTE_ID to note.id,
                        CountdownNotificationWorker.KEY_TRIGGER_TIMESTAMP to group.triggerTimestampEpochMs,
                    )
                )
                .addTag(TAG_REMINDER)
                .addTag(noteTag(note.id))
                .build()

            wm.enqueueUniqueWork(
                uniqueWorkName(note.id, group.triggerTimestampEpochMs),
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    fun scheduleSnooze15m(
        context: Context,
        noteId: String,
        triggerTimestampEpochMs: Long,
    ) {
        ensureNotificationChannel(context)

        val request = OneTimeWorkRequestBuilder<CountdownNotificationWorker>()
            .setInitialDelay(SNOOZE_MINUTES, TimeUnit.MINUTES)
            .setInputData(
                workDataOf(
                    CountdownNotificationWorker.KEY_NOTE_ID to noteId,
                    CountdownNotificationWorker.KEY_TRIGGER_TIMESTAMP to triggerTimestampEpochMs,
                )
            )
            .addTag(TAG_REMINDER)
            .addTag(noteTag(noteId))
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            snoozeWorkName(noteId, triggerTimestampEpochMs),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelForNote(context: Context, noteId: String) {
        val wm = WorkManager.getInstance(context)
        wm.cancelAllWorkByTag(noteTag(noteId))
        wm.cancelUniqueWork("countdown_reminder_$noteId")
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG_REMINDER)
    }

    fun syncAll(
        context: Context,
        notes: List<Note>,
        remindersEnabled: Boolean,
        now: LocalDateTime = LocalDateTime.now(),
    ) {
        if (!remindersEnabled) {
            cancelAll(context)
            return
        }
        notes.forEach { note ->
            scheduleForNote(context, note, remindersEnabled = true, now = now)
        }
    }

    fun countSchedulableNotes(
        notes: List<Note>,
        remindersEnabled: Boolean,
        now: LocalDateTime = LocalDateTime.now(),
    ): Int {
        if (!remindersEnabled) return 0
        return notes.sumOf { CountdownReminderCalculator.computeAllReminders(it.content, now).size }
    }
}
