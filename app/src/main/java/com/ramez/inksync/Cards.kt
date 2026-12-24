package com.ramez.inksync

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

enum class Grade { Again, Hard, Good, Easy }

/**
 * SM-2 style scheduling: one ease factor per card, an interval that grows with every successful
 * recall, and a ten minute relearn step when a card is missed. Pure functions, so the maths can be
 * tested without a device.
 */
object Srs {
    const val MIN_EASE = 1.3f
    const val MAX_EASE = 2.9f
    const val DAY_MS = 24L * 60L * 60L * 1000L
    const val RELEARN_MS = 10L * 60L * 1000L

    fun grade(c: Card, g: Grade, now: Long): Card {
        if (g == Grade.Again) {
            c.lapses += 1
            c.reps = 0
            c.ease = (c.ease - 0.2f).coerceIn(MIN_EASE, MAX_EASE)
            c.intervalDays = 0f
            c.dueAt = now + RELEARN_MS
            return c
        }
        val q = when (g) {
            Grade.Hard -> 3
            Grade.Good -> 4
            else -> 5
        }
        val delta = 0.1f - (5 - q) * (0.08f + (5 - q) * 0.02f)
        c.ease = (c.ease + delta).coerceIn(MIN_EASE, MAX_EASE)
        val next = when {
            c.reps == 0 -> if (g == Grade.Easy) 3f else 1f
            c.reps == 1 -> when (g) {
                Grade.Hard -> 3f
                Grade.Easy -> 8f
                else -> 6f
            }
            else -> {
                val base = c.intervalDays.coerceAtLeast(1f) * c.ease
                when (g) {
                    Grade.Hard -> base * 0.6f
                    Grade.Easy -> base * 1.3f
                    else -> base
                }
            }
        }
        c.reps += 1
        c.intervalDays = next.coerceAtLeast(0.5f)
        c.dueAt = now + (c.intervalDays * DAY_MS).toLong()
        return c
    }

    fun isDue(c: Card, now: Long): Boolean = c.dueAt <= now

    fun dueCount(cards: List<Card>, now: Long): Int = cards.count { isDue(it, now) }

    /** Only the cards that are due, the longest overdue first. A card never studied counts as due. */
    fun queue(cards: List<Card>, now: Long): List<Card> = cards.filter { isDue(it, now) }.sortedBy { it.dueAt }
}

object CardJson {

    fun toJson(cards: List<Card>): JSONArray {
        val a = JSONArray()
        for (c in cards) {
            val o = JSONObject()
            o.put("id", c.id)
            o.put("q", c.question)
            o.put("a", c.answer)
            o.put("ease", c.ease.toDouble())
            o.put("interval", c.intervalDays.toDouble())
            o.put("reps", c.reps)
            o.put("lapses", c.lapses)
            o.put("due", c.dueAt)
            o.put("page", c.pageId)
            a.put(o)
        }
        return a
    }

    fun fromJson(a: JSONArray?): List<Card> {
        if (a == null) return emptyList()
        val out = ArrayList<Card>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(
                Card(
                    id = o.optLong("id", i.toLong()),
                    question = o.optString("q", ""),
                    answer = o.optString("a", ""),
                    ease = o.optDouble("ease", 2.5).toFloat(),
                    intervalDays = o.optDouble("interval", 0.0).toFloat(),
                    reps = o.optInt("reps", 0),
                    lapses = o.optInt("lapses", 0),
                    dueAt = o.optLong("due", 0L),
                    pageId = o.optLong("page", 0L),
                ),
            )
        }
        return out
    }
}

/** Sample cards so the render tests show a real deck instead of an empty panel. */
fun Notebook.seedDemoCards() {
    cards.clear()
    cards.add(Card(1L, "What does Newton's second law say?", "F = m * a: force is mass times acceleration."))
    cards.add(Card(2L, "Unit of electric charge?", "The coulomb (C)."))
    cards.add(
        Card(
            3L, "Define angular momentum", "L = I * omega, conserved when no external torque acts.",
            ease = 2.3f, intervalDays = 4f, reps = 2, dueAt = System.currentTimeMillis() + 3L * Srs.DAY_MS,
        ),
    )
}

/** How soon a card comes back, in words, for the list in the panel. */
fun cardDueLabel(c: Card, now: Long): String {
    if (c.reps == 0 && c.lapses == 0) return "New"
    if (Srs.isDue(c, now)) return "Due now"
    val days = ((c.dueAt - now) / Srs.DAY_MS).toInt()
    if (days <= 0) return "Due within a day"
    return "Due in $days day" + (if (days == 1) "" else "s")
}

@Composable
internal fun CardsPanel(state: AppState) {
    val nb = state.open ?: return
    val now = System.currentTimeMillis()
    val due = Srs.dueCount(nb.cards, now)
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }

    Column(Modifier.width(300.dp).fillMaxHeight().background(Palette.Surface).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Flashcards", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
            Spacer(Modifier.width(8.dp))
            Text(
                if (due > 0) "$due due" else "${nb.cards.size} cards",
                fontSize = 11.sp,
                color = if (due > 0) Palette.Accent else Palette.TextTertiary,
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).clickable { state.showCards = false },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Glyph.Close, Palette.TextSecondary, 13)
            }
        }
        Spacer(Modifier.height(10.dp))
        val studyLabel = when {
            nb.cards.isEmpty() -> "No cards yet"
            due == 0 -> "Review all ${nb.cards.size}"
            else -> "Study $due due"
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(if (nb.cards.isEmpty()) Palette.Background else Palette.Accent)
                .clickable(enabled = nb.cards.isNotEmpty()) { state.startStudy() }
                .padding(vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                studyLabel, fontSize = 11.5.sp, fontWeight = FontWeight.Medium,
                color = if (nb.cards.isEmpty()) Palette.TextTertiary else Color.White,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            for (c in nb.cards) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(8.dp))
                        .background(Palette.Background).padding(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(c.question, fontSize = 11.5.sp, color = Palette.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(3.dp))
                        Text(c.answer, fontSize = 10.5.sp, color = Palette.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            cardDueLabel(c, now), fontSize = 9.5.sp,
                            color = if (Srs.isDue(c, now)) Palette.Accent else Palette.TextTertiary,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(22.dp).clickable { state.deleteCard(c.id) }, contentAlignment = Alignment.Center) {
                        Icon(Glyph.Trash, Palette.Danger, 12)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.height(1.dp).fillMaxWidth().background(Palette.Divider))
        Spacer(Modifier.height(8.dp))
        Text("New card", fontSize = 11.sp, color = Palette.TextSecondary)
        Spacer(Modifier.height(6.dp))
        CardField(question, "Question") { question = it }
        Spacer(Modifier.height(6.dp))
        CardField(answer, "Answer") { answer = it }
        Spacer(Modifier.height(8.dp))
        val canAdd = question.isNotBlank() && answer.isNotBlank()
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(if (canAdd) Palette.Accent else Palette.Background)
                .clickable(enabled = canAdd) {
                    state.addCard(question.trim(), answer.trim())
                    question = ""
                    answer = ""
                }
                .padding(vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Add card", fontSize = 11.5.sp, color = if (canAdd) Color.White else Palette.TextTertiary)
        }
    }
}

@Composable
private fun CardField(value: String, hint: String, onChange: (String) -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Background)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        if (value.isEmpty()) Text(hint, fontSize = 11.sp, color = Palette.TextTertiary)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            maxLines = 3,
            textStyle = TextStyle(fontSize = 11.sp, color = Palette.TextPrimary),
            cursorBrush = SolidColor(Palette.Accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun StudyOverlay(state: AppState) {
    val card = state.currentCard()
    val total = state.studyIds.size
    Box(Modifier.fillMaxSize().background(Color(0xCC111827)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(560.dp).clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Study mode", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextSecondary)
                Spacer(Modifier.weight(1f))
                Text(
                    "${(state.studyIndex + 1).coerceAtMost(total.coerceAtLeast(1))} of $total",
                    fontSize = 11.sp, color = Palette.TextTertiary,
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).clickable { state.studyOpen = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Glyph.Close, Palette.TextSecondary, 13)
                }
            }
            Spacer(Modifier.height(14.dp))
            if (card == null) {
                Text("Nothing to study right now.", fontSize = 13.sp, color = Palette.TextSecondary)
            } else {
                Text(card.question, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary)
                Spacer(Modifier.height(14.dp))
                if (state.studyRevealed) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Background).padding(14.dp),
                    ) {
                        Text(card.answer, fontSize = 15.sp, color = Palette.TextPrimary)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GradeButton("Again", Palette.Danger) { state.gradeCurrent(Grade.Again) }
                        GradeButton("Hard", Palette.TextSecondary) { state.gradeCurrent(Grade.Hard) }
                        GradeButton("Good", Palette.Accent) { state.gradeCurrent(Grade.Good) }
                        GradeButton("Easy", Palette.Success) { state.gradeCurrent(Grade.Easy) }
                    }
                } else {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Accent)
                            .clickable { state.studyRevealed = true }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Show answer", fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.GradeButton(label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(Palette.Background)
            .clickable(onClick = onClick).padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tint)
    }
}
