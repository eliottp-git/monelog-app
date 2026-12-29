package com.monelog.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class TransactionQueryTest {
    private fun error(json: String) = assertThrows(InvalidQueryException::class.java) { TransactionQuery.fromJson(json) }.message!!

    @Test fun survivesJson() {
        val q = TransactionQuery("tea", listOf(TextRule(TextField.NOTE, TextOp.NOT_CONTAINS, "x")), MatchRules.ANY,
            LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), 1.0, 2.0, "EUR", RecordType.EXPENSE, setOf("id"), setOf("USD"), setOf("ES", "none"), true,
            SortOrder.LOWEST_AMOUNT, 10, 5)
        assertEquals(q, TransactionQuery.fromJson(q.toJson()))
        assertEquals(TransactionQuery(), TransactionQuery.fromJson("{}"))
    }

    @Test fun saysWhatIsWrong() {
        assertTrue(error("""{"keyword":"tea"}""").contains("keyword"))
        assertTrue(error("""{"text_rules":[{"op":"begins","value":"a"}]}""").contains("begins"))
        assertTrue(error("""{"from":"01/02/2026"}""").contains("yyyy-MM-dd"))
        assertTrue(error("""{"from":"2026-02-01","to":"2026-01-01"}""").contains("after"))
        assertTrue(error("""{"min_amount":5,"max_amount":1}""").contains("above"))
        assertTrue(error("""{"text_rules":[{"value":" "}]}""").contains("empty"))
        assertTrue(error("""{"currencies":["dollars"]}""").contains("currency code"))
        assertTrue(error("""{"limit":0}""").contains("limit"))
        error("not json")
    }

    /** The examples in the docs are real queries. */
    @Test fun documentedExamplesAreValid() {
        val doc = listOf("../docs/search.md", "docs/search.md").map(::File).first { it.exists() }.readText()
        val examples = Regex("```json\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(doc).map { it.groupValues[1] }.toList()
        assertTrue(examples.isNotEmpty())
        examples.forEach { TransactionQuery.fromJson(it) }
    }
}
