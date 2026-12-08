package com.masarif.app

data class Sms(val id: Long, val sender: String, val body: String, val date: Long)

/** type: expense | income | refund | transfer (between own accounts, counted nowhere) | ignore */
data class Parsed(
    val type: String,
    val amount: Double = 0.0,
    val currency: String = "",
    val merchant: String = "",
    val category: String = "أخرى",
    val review: Boolean = false,
    val bank: String = "",
    val card: String = "",
    val method: String = "",
    val conf: Int = 90,
    /** Cross-check result: agree | tiebreak | disagree | single | "" (rules only). */
    val verdict: String = "",
    /** What the other model said, when they disagreed. */
    val alt: String = "",
)

data class Tx(
    val id: Long,
    val smsId: Long,
    val date: Long,
    val type: String,
    val amount: Double,
    val currency: String,
    val merchant: String,
    val category: String,
    val source: String,
    val body: String,
    val review: Boolean = false,
    val bank: String = "",
    val card: String = "",
    val method: String = "",
    val conf: Int = 100,
    val verdict: String = "",
    val alt: String = "",
    /** Account balance stated in the SMS after this transaction, if any. */
    val balance: Double? = null,
)

val CATEGORIES = listOf(
    "أكل ومطاعم", "سوبرماركت", "مواصلات وبنزين", "فواتير واشتراكات", "تسوق",
    "صحة", "ترفيه", "تحويلات", "سحب نقدي", "تعليم", "رسوم بنكية", "أخرى",
)

val INCOME_CATEGORIES = listOf("راتب", "تحويل وارد", "عمولة / مكافأة", "دخل آخر")
