package com.typoposter.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.typoposter.app.R
import com.typoposter.app.data.Note
import com.typoposter.app.data.NoteSearchHelper
import com.typoposter.app.data.NoteSearchResult
import com.typoposter.app.theme.PosterTheme
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(
    notes: List<Note>,
    theme: PosterTheme,
    onSelectNote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var query by remember { mutableStateOf("") }
    val results = remember(notes, query) {
        NoteSearchHelper.search(notes = notes, query = query)
    }

    LaunchedEffect(Unit) {
        delay(80L)
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    ModalBottomSheet(
        onDismissRequest = {
            keyboardController?.hide()
            onDismiss()
        },
        sheetState = sheetState,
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
                .fillMaxHeight(0.78f)
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "SEARCH",
                color = theme.textSecondary,
                fontSize = 11.sp,
                fontFamily = theme.headerFont,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.5.sp,
                modifier = Modifier.padding(bottom = 14.dp),
            )

            // ── Editorial Search Input ───────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(theme.background)
                    .border(
                        width = 1.dp,
                        color = if (query.isNotEmpty()) theme.accent.copy(alpha = 0.55f)
                        else theme.textSecondary.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_search),
                    contentDescription = "Search",
                    tint = if (query.isNotEmpty()) theme.accent else theme.textSecondary,
                    modifier = Modifier.size(16.dp),
                )

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search notes, amounts, dates...",
                            color = theme.textSecondary.copy(alpha = 0.55f),
                            fontSize = 14.sp,
                            fontFamily = theme.bodyFont,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        textStyle = TextStyle(
                            color = theme.textPrimary,
                            fontSize = 15.sp,
                            fontFamily = theme.bodyFont,
                            fontWeight = FontWeight.Normal,
                        ),
                        cursorBrush = SolidColor(theme.accent),
                    )
                }

                AnimatedVisibility(
                    visible = query.isNotEmpty(),
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150)),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                query = ""
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_close),
                            contentDescription = "Clear search",
                            tint = theme.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ── Results or Empty State ───────────────────
            if (query.isBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Type to search notes, names, amounts, or dates",
                        color = theme.textSecondary.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                        fontFamily = theme.bodyFont,
                    )
                }
            } else if (results.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No matches found",
                        color = theme.textSecondary.copy(alpha = 0.7f),
                        fontSize = 14.sp,
                        fontFamily = theme.bodyFont,
                    )
                }
            } else {
                val trimmedQuery = query.trim()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(
                        items = results,
                        key = { it.note.id },
                    ) { result ->
                        SearchResultCard(
                            result = result,
                            query = trimmedQuery,
                            theme = theme,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                keyboardController?.hide()
                                onSelectNote(result.note.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    result: NoteSearchResult,
    query: String,
    theme: PosterTheme,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(theme.background)
            .border(
                width = 1.dp,
                color = theme.textSecondary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = buildHighlightedText(
                    text = result.note.title,
                    query = query,
                    accentColor = theme.accent,
                    baseColor = theme.textPrimary,
                ),
                fontFamily = theme.headerFont,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            Spacer(modifier = Modifier.width(10.dp))

            if (result.isLocked) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lock),
                        contentDescription = "Locked",
                        tint = theme.accent,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = "LOCKED",
                        color = theme.accent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    )
                }
            } else {
                val matchLabel = if (result.totalMatchCount == 1) {
                    "1 match"
                } else {
                    "${result.totalMatchCount} matches"
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(theme.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = matchLabel,
                        color = theme.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (result.isLocked) {
            Text(
                text = "Locked note",
                color = theme.textSecondary.copy(alpha = 0.75f),
                fontFamily = theme.bodyFont,
                fontSize = 12.5.sp,
            )
        } else {
            result.matchingLines.forEach { line ->
                Text(
                    text = buildHighlightedText(
                        text = line,
                        query = query,
                        accentColor = theme.accent,
                        baseColor = theme.textSecondary,
                    ),
                    fontFamily = theme.bodyFont,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun buildHighlightedText(
    text: String,
    query: String,
    accentColor: Color,
    baseColor: Color,
): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(text)

    return buildAnnotatedString {
        append(text)
        addStyle(SpanStyle(color = baseColor), 0, text.length)

        var startIndex = 0
        while (true) {
            val found = text.indexOf(query, startIndex = startIndex, ignoreCase = true)
            if (found < 0) break
            val end = found + query.length
            addStyle(
                SpanStyle(
                    color = accentColor,
                    background = accentColor.copy(alpha = 0.16f),
                    fontWeight = FontWeight.Bold,
                ),
                start = found,
                end = end,
            )
            startIndex = end
        }
    }
}
