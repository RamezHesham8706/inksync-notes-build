package com.ramez.inksync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The spaced repetition maths, and the cards surviving the notebook file. */
class SrsTest {

    private val day = Srs.DAY_MS

    @Test
    fun firstGoodComesBackTomorrow() {
        val c = Card(1L, "q", "a")
        Srs.grade(c, Grade.Good, 0L)
        assertEquals(1f, c.intervalDays, 0.001f)
        assertEquals(day, c.dueAt)
        assertEquals(1, c.reps)
    }

    @Test
    fun secondGoodComesBackInSixDays() {
        val c = Card(1L, "q", "a")
        Srs.grade(c, Grade.Good, 0L)
        Srs.grade(c, Grade.Good, day)
        assertEquals(6f, c.intervalDays, 0.001f)
        assertEquals(2, c.reps)
    }

    @Test
    fun thirdGoodGrowsByTheEaseFactor() {
        val c = Card(1L, "q", "a")
        Srs.grade(c, Grade.Good, 0L)
        Srs.grade(c, Grade.Good, day)
        val ease = c.ease
        Srs.grade(c, Grade.Good, 7 * day)
        assertEquals(6f * ease, c.intervalDays, 0.01f)
    }

    @Test
    fun aMissResetsTheCardAndBringsItBackInTenMinutes() {
        val c = Card(1L, "q", "a")
        Srs.grade(c, Grade.Good, 0L)
        Srs.grade(c, Grade.Good, day)
        Srs.grade(c, Grade.Again, 7 * day)
        assertEquals(0, c.reps)
        assertEquals(1, c.lapses)
        assertEquals(0f, c.intervalDays, 0.001f)
        assertEquals(7 * day + Srs.RELEARN_MS, c.dueAt)
        assertTrue(c.ease < 2.5f)
    }

    @Test
    fun easeNeverDropsBelowTheFloor() {
        val c = Card(1L, "q", "a")
        repeat(20) { Srs.grade(c, Grade.Again, 0L) }
        assertEquals(Srs.MIN_EASE, c.ease, 0.0001f)
    }

    @Test
    fun hardIsShorterThanEasy() {
        val hard = Card(1L, "q", "a")
        Srs.grade(hard, Grade.Good, 0L)
        Srs.grade(hard, Grade.Hard, day)
        val easy = Card(2L, "q", "a")
        Srs.grade(easy, Grade.Good, 0L)
        Srs.grade(easy, Grade.Easy, day)
        assertTrue(hard.intervalDays < easy.intervalDays)
    }

    @Test
    fun theQueueHoldsOnlyDueCardsOldestFirst() {
        val now = 10 * day
        val a = Card(1L, "a", "a", dueAt = 5 * day)
        val b = Card(2L, "b", "b", dueAt = 9 * day)
        val c = Card(3L, "c", "c", dueAt = 40 * day)
        assertEquals(listOf(1L, 2L), Srs.queue(listOf(c, b, a), now).map { it.id })
        assertEquals(2, Srs.dueCount(listOf(a, b, c), now))
    }

    @Test
    fun cardsSurviveTheNotebookFile() {
        val nb = Notebook(4L, "Physics", listOf(), mutableListOf(Page(1L)))
        nb.cards.add(
            Card(1L, "What is F = ma?", "Newton's second law.", ease = 2.2f, intervalDays = 6f, reps = 2, lapses = 1, dueAt = 1234L, pageId = 1L),
        )
        val back = InkJson.notebookFromJson(JSONObject(InkJson.notebookToJson(nb).toString()))
        assertEquals(1, back.cards.size)
        val c = back.cards[0]
        assertEquals("What is F = ma?", c.question)
        assertEquals("Newton's second law.", c.answer)
        assertEquals(2.2f, c.ease, 0.001f)
        assertEquals(6f, c.intervalDays, 0.001f)
        assertEquals(2, c.reps)
        assertEquals(1, c.lapses)
        assertEquals(1234L, c.dueAt)
        assertEquals(1L, c.pageId)
    }

    @Test
    fun anOlderNotebookWithoutCardsStillOpens() {
        val nb = InkJson.notebookFromJson(JSONObject().put("id", 5L).put("title", "Old note"))
        assertTrue(nb.cards.isEmpty())
        assertEquals(1, nb.pages.size)
    }
}
