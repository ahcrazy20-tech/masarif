package com.masarif.app

import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    @Test fun tabbyCardAuthorization_isExpense_notLimit() {
        val p = Rules.parse("Your credit card XX8687 was authorized for use at Tabby on 2026-12-04 06:16:00 for the amount of SAR 27.56. Your new available credit limit is SAR 13,466.32")
        assertNotNull(p); assertEquals("expense", p!!.type); assertEquals(27.56, p.amount, 0.001); assertEquals("SAR", p.currency)
    }
    @Test fun tabbyReminder_isIgnored() {
        assertEquals("ignore", Rules.parse("Your Noon payment of SAR 102.79 will be charged to your card tomorrow")?.type)
    }
    @Test fun otp_isDetected() {
        assertTrue(Rules.isOtp("Your verification code is 482913. Do not share it"))
        assertTrue(Rules.isOtp("رمز التحقق 5521 صالح لمدة 5 دقائق"))
        assertFalse(Rules.isOtp("Purchase of SAR 120.50 at Panda card ending 1234"))
    }
    @Test fun refund_isRefund() {
        assertEquals("refund", Rules.parse("Refund of SAR 45.00 from Amazon credited to your card")?.type)
    }
    @Test fun arabicEgyptDigits_parseAsEgp() {
        val p = Rules.parse(Rules.normalize("تم خصم مبلغ ٢٥٠٫٥ جنيه من بطاقتك عند كارفور"))
        assertNotNull(p); assertEquals(250.5, p!!.amount, 0.001); assertEquals("EGP", p.currency)
    }
    @Test fun balanceIsNeverTheAmount() {
        val p = Rules.parse("Purchase SAR 35.00 at Starbucks. Available balance SAR 4,210.77")
        assertEquals(35.0, p!!.amount, 0.001)
    }
}
