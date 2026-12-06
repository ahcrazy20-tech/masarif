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

    @Test fun tamaraOtpWithAmount_isOtp() {
        assertTrue(Rules.isOtp(Rules.normalize("9376 هو رمز التحقق لتسجيل الدخول إلى تمارا لمبلغ SAR 285 لدى ألدو أونلاين. لا تشاركه مع أحد.")))
    }
    @Test fun installmentConfirmation_isNotAnExpense() {
        assertTrue(Rules.isBnplNotice("Tamara", "x"))
        assertTrue(Rules.isBnplNotice("INFO", "تأكيد دفعة مقسمة إلى 3\nالمتجر: Aldo Online - Alothaim Life\nالطلب: SAR 285.00\nالتاريخ: 03/01/2027"))
        assertFalse(Rules.isBnplNotice("RiyadBank", "Purchase SAR 95.00 at Tamara card XX1234"))
    }
    @Test fun arabicRefund_isRefundOfTemu() {
        val p = Rules.parse("تمت معالجة إستردادك بقيمة SAR 53.22 من Temu وإعادته إلى بطاقتك المنتهية بـ 3206. سيظهر المبلغ في حسابك خلال 7 أيام، حسب البنك الخاص بك. الرقم المرجعي هو 745538962732730943")
        assertNotNull(p); assertEquals("refund", p!!.type); assertEquals(53.22, p.amount, 0.001); assertEquals("Temu", p.merchant)
    }
    @Test fun metaBankCardMethod() {
        val m = Rules.meta("RiyadBank", "Purchase via Apple Pay SAR 20 at Panda, card ending 8687")
        assertEquals("بنك الرياض", m.bank); assertEquals("8687", m.card); assertEquals("Apple Pay", m.method)
        assertEquals("الإمارات دبي الوطني", Rules.meta("ENBD", "Your card XX1234 was used").bank)
        assertEquals("", Rules.meta("12345", "hello").bank)
    }

    @Test fun foreignPurchase_countsLocalCurrency() {
        val p = Rules.parse("Purchase USD 10.00 at Amazon. Amount deducted SAR 37.50 from card ending 1234")
        assertNotNull(p); assertEquals(37.5, p!!.amount, 0.001); assertEquals("SAR", p.currency)
    }
    @Test fun bnplInfo_readsStoreAndAmount() {
        val r = Rules.bnplInfo("تأكيد دفعة مقسمة إلى 3\nالمتجر: Aldo Online - Alothaim Life\nالطلب: SAR 285.00")
        assertNotNull(r); assertEquals(285.0, r!!.second, 0.001); assertTrue(r.first.startsWith("Aldo"))
    }
    @Test fun noCurrencyNoExpense() {
        assertFalse(Rules.mentionsMoney("Your parcel 123456 is out for delivery"))
    }
    @Test fun ownWalletDetected() {
        assertTrue(Rules.ownWalletRx.containsMatchIn("Transfer to STC Pay wallet"))
        assertTrue(Rules.ownWalletRx.containsMatchIn("تحويل الى محفظة برق"))
        assertFalse(Rules.ownWalletRx.containsMatchIn("Purchase at Noon"))
    }
    @Test fun barqTopUp_isInternal() {
        assertTrue(Rules.isInternalMove("إضافة اموال لمحفظة برق\nالمبلغ: SAR 1700.0\nالبطاقة: **6485"))
        assertTrue(Rules.isInternalMove("Add money to wallet SAR 200"))
    }
    @Test fun creditCardCredited_isInternal() {
        assertTrue(Rules.isInternalMove("Credit Card: Credited\nCard : XX8687;Credit Card Visa\nAmount: SAR 6,440.00\nBalance: SAR 15,214.71"))
        assertFalse(Rules.isInternalMove("Purchase at Noon SAR 100 using card XX8687"))
        assertFalse(Rules.isInternalMove("Salary credited SAR 9000 to account"))
    }
}
