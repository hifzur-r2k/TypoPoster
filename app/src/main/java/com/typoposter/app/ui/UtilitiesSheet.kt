package com.typoposter.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typoposter.app.data.BackupPayload
import com.typoposter.app.data.RestoreMode
import com.typoposter.app.theme.PosterTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UtilitiesSheet(
    theme: PosterTheme,
    remindersEnabled: Boolean,
    scheduledReminderCount: Int,
    hasNotificationPermission: Boolean,
    hasLockedNotes: Boolean,
    isActiveNoteLocked: Boolean = false,
    totalNotesCount: Int,
    onSortByDate: () -> Unit = {},
    onToggleReminders: (Boolean) -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    fun tick() = haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = theme.surfaceVariant,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(theme.textSecondary.copy(alpha = 0.4f))
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .navigationBarsPadding(),
        ) {
            Text(
                text = "UTILITIES",
                color = theme.textSecondary,
                fontSize = 11.sp,
                fontFamily = theme.headerFont,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.5.sp,
                modifier = Modifier.padding(bottom = 18.dp),
            )

            // ── 1. Sort Active Note by Nearest Date ────────
            UtilityActionCard(
                title = "Sort by Nearest Date",
                subtitle = if (isActiveNoteLocked) {
                    "Unlock private note to sort"
                } else {
                    "Order @date lines soonest-first & keep completed below"
                },
                badgeText = if (isActiveNoteLocked) "LOCKED" else "SORT",
                enabled = !isActiveNoteLocked,
                theme = theme,
                onClick = {
                    tick()
                    onSortByDate()
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // ── 2. Countdown Reminders Toggle ──────────────
            val reminderSubtitle = when {
                !remindersEnabled -> "Off • Offline @date / @time alerts paused"
                !hasNotificationPermission -> "Notification permission required on Android 13+"
                scheduledReminderCount == 0 -> "On • No upcoming @date or @time tags"
                scheduledReminderCount == 1 -> "On • 1 active reminder scheduled"
                else -> "On • $scheduledReminderCount active reminders scheduled"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(theme.background)
                    .border(
                        width = 1.dp,
                        color = theme.textSecondary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .clickable {
                        tick()
                        onToggleReminders(!remindersEnabled)
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Countdown Reminders",
                        color = theme.textPrimary,
                        fontFamily = theme.headerFont,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = reminderSubtitle,
                        color = if (remindersEnabled && !hasNotificationPermission) {
                            theme.accent
                        } else {
                            theme.textSecondary
                        },
                        fontFamily = theme.bodyFont,
                        fontSize = 11.5.sp,
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Switch(
                    checked = remindersEnabled,
                    onCheckedChange = { checked ->
                        tick()
                        onToggleReminders(checked)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = theme.background,
                        checkedTrackColor = theme.accent,
                        uncheckedThumbColor = theme.textSecondary,
                        uncheckedTrackColor = theme.surfaceVariant,
                        uncheckedBorderColor = theme.textSecondary.copy(alpha = 0.35f),
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // ── 2. Export Backup (.json) ───────────────────
            val exportSubtitle = if (hasLockedNotes) {
                "$totalNotesCount note(s) • Biometric check required for locked notes"
            } else {
                "$totalNotesCount note(s) • Save offline .json copy"
            }

            UtilityActionCard(
                title = "Export Backup (.json)",
                subtitle = exportSubtitle,
                badgeText = "EXPORT",
                theme = theme,
                onClick = {
                    tick()
                    onExportBackup()
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // ── 3. Restore Backup (.json) ──────────────────
            UtilityActionCard(
                title = "Restore Backup (.json)",
                subtitle = "Import from local file via Merge or Replace All",
                badgeText = "IMPORT",
                theme = theme,
                onClick = {
                    tick()
                    onRestoreBackup()
                }
            )

            Spacer(modifier = Modifier.height(22.dp))
        }
    }
}

@Composable
private fun UtilityActionCard(
    title: String,
    subtitle: String,
    badgeText: String,
    theme: PosterTheme,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(theme.background.copy(alpha = if (enabled) 1f else 0.55f))
            .border(
                width = 1.dp,
                color = theme.textSecondary.copy(alpha = if (enabled) 0.14f else 0.08f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = theme.textPrimary.copy(alpha = if (enabled) 1f else 0.45f),
                fontFamily = theme.headerFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = theme.textSecondary.copy(alpha = if (enabled) 1f else 0.45f),
                fontFamily = theme.bodyFont,
                fontSize = 11.5.sp,
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = badgeText,
            color = theme.accent.copy(alpha = if (enabled) 1f else 0.4f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
        )
    }
}

@Composable
fun RestoreBackupDialog(
    payload: BackupPayload,
    theme: PosterTheme,
    onConfirmRestore: (RestoreMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val formattedDate = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
        .format(Date(payload.exportedAt))
    val lockedCount = payload.notes.count { it.isLocked }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.surfaceVariant,
        title = {
            Text(
                text = "Restore Backup",
                color = theme.onSurface,
                fontFamily = theme.headerFont,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Found ${payload.notes.size} note${if (payload.notes.size == 1) "" else "s"} exported on $formattedDate.",
                    color = theme.textPrimary,
                    fontFamily = theme.bodyFont,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                if (lockedCount > 0) {
                    Text(
                        text = "$lockedCount locked note${if (lockedCount == 1) "" else "s"} will remain protected by biometric lock.",
                        color = theme.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Text(
                    text = "Choose Merge to keep existing notes and add new ones without duplicates, or Replace All to restore the exact snapshot.",
                    color = theme.textSecondary,
                    fontFamily = theme.bodyFont,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onConfirmRestore(RestoreMode.REPLACE_ALL) }) {
                    Text(
                        text = "Replace All",
                        color = Color(0xFFFF6B6B),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                TextButton(onClick = { onConfirmRestore(RestoreMode.MERGE) }) {
                    Text(
                        text = "Merge",
                        color = theme.accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "Cancel", color = theme.textSecondary)
            }
        },
    )
}
