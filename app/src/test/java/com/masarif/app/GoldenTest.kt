package com.masarif.app

import org.junit.Assert.*
import org.junit.Test

/** Golden set: real message shapes seen on the user's phone, plus the Gemini/Groq cross-check rules. */
class GoldenTest {
    private data class Case(val sms: String, val type: String, val amount: Double = 0.0, val cur: String = "")

    private val golden = listOf(
        Case("Your credit card XX8687 was authorized for use at Tabby on 2026-12-04 06:16:00 for the amount of SAR 27.56. Your new available credit limit is SAR 13,466.32", "expense", 27.56, "SAR"),
        Case("Purchase SAR 35.00 at Starbucks. Available balance SAR 4,210.77", "expense", 35.0, "SAR"),
        Case("Your Noon payment of SAR 102.79 will be charged to your card tomorrow", "ignore"),
        Case("Refund of SAR 45.00 from Amazon credited to your card", "refund", 45.0, "SAR"),
        Case("تمت معالجة إستردادك بقيمة SAR 53.22 من Temu وإعادته إلى بطاقتك المنتهية بـ 3206.", "refund", 53.22, "SAR"),
        Case(Rules.normalize("تم خصم مبلغ ٢٥٠٫٥ جنيه من بطاقتك عند كارفور"), "expense", 250.5, "EGP"),
        Case("Purchase USD 10.00 at Amazon. Amount deducted SAR 37.50 from card ending 1234", "expense", 37.5, "SAR"),
    )

    @Test fun goldenRules() {
        golden.forEach { c ->
            val p = Rules.parse(c.sms)
            assertNotNull(c.sms, p)
            assertEquals(c.sms, c.type, p!!.type)
            if (c.type != "ignore") { assertEquals(c.sms, c.amount, p.amount, 0.001); assertEquals(c.sms, c.cur, p.currency) }
        }
    }

    @Test fun balanceExtracted() {
        assertEquals(4210.77, Rules.balance("Purchase SAR 35.00 at Starbucks. Available balance SAR 4,210.77")!!, 0.001)
        assertEquals(15214.71, Rules.balance("Credit Card: Credited\nAmount: SAR 6,440.00\nBalance: SAR 15,214.71")!!, 0.001)
        assertEquals(13466.32, Rules.balance("for the amount of SAR 27.56. Your new available credit limit is SAR 13,466.32")!!, 0.001)
        assertEquals(500.0, Rules.balance("تم خصم 20 ريال. الرصيد المتاح 500")!!, 0.001)
        assertNull(Rules.balance("Purchase SAR 20 at Panda"))
    }

    private fun p(type: String, amt: Double = 0.0, conf: Int = 80) = Parsed(type, amt, "SAR", "X", conf = conf)

    @Test fun bothAgree_highConfidenceNoReview() {
        val r = CrossCheck.decide(null, p("expense", 50.0, 60).copy(review = true), p("expense", 50.0))!!
        assertEquals("agree", r.verdict); assertFalse(r.review); assertTrue(r.conf >= 92)
    }
    @Test fun disagree_rulesBreakTie() {
        val r = CrossCheck.decide(p("transfer", 100.0), p("income", 100.0), p("transfer", 100.0))!!
        assertEquals("tiebreak", r.verdict); assertEquals("transfer", r.type); assertFalse(r.review)
    }
    @Test fun disagree_noRule_flagsReview() {
        val r = CrossCheck.decide(null, p("expense", 100.0), p("expense", 1000.0))!!
        assertEquals("disagree", r.verdict); assertTrue(r.review); assertTrue(r.conf <= 60); assertTrue(r.alt.contains("1000"))
    }
    @Test fun disagree_neverHidesARealTransaction() {
        val r = CrossCheck.decide(null, p("ignore"), p("expense", 75.0))!!
        assertEquals("expense", r.type); assertTrue(r.review)
    }
    @Test fun oneModelOnly_isSingle() {
        assertEquals("single", CrossCheck.decide(null, p("expense", 5.0), null)!!.verdict)
        assertNull(CrossCheck.decide(null, null, null))
    }

    @Test fun balanceGaps_findMissingTransaction() {
        fun tx(d: Long, amt: Double, bal: Double) = Tx(d, d, d, "expense", amt, "SAR", "m", "أخرى", "ai", "b", bank = "بنك الرياض", balance = bal)
        val (ok, gaps) = CrossCheck.balanceGaps(listOf(tx(1, 10.0, 990.0), tx(2, 20.0, 970.0), tx(3, 30.0, 900.0)))
        assertEquals(1, ok); assertEquals(1, gaps.size); assertEquals(40.0, gaps[0].diff, 0.001)
    }

    @Test fun groqReply_parsedLeniently() {
        assertEquals(1, Ai.lenientItems("```json\n{\"items\":[{\"i\":0}]}\n```").length())
        assertEquals(2, Ai.lenientItems("Here you go: [{\"i\":0},{\"i\":1}]").length())
        assertEquals(1, Ai.lenientItems("{\"results\":[{\"i\":0}]}").length())
    }
}
