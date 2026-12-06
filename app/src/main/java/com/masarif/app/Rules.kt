package com.masarif.app

/** Local, free parsing. Anything these rules aren't sure about goes to the AI. */
object Rules {
    private val otpWords = Regex(
        "(otp|one[ -]?time|verification|verify|passcode|password|\\bpin\\b|\\bcode\\b|كود|رمز|كلمة (ال)?(سر|مرور)|الرقم السري|رقم سري|التحقق|تفعيل)",
        RegexOption.IGNORE_CASE
    )
    private val standaloneCode = Regex("(?<![*xX\\d]|\\d[.,])\\d{4,8}(?!\\d|[.,]\\d)")

    private const val CUR = "EGP|LE|L\\.E|جنيه|جنية|جم|ج\\.م|SAR|SR|ريال|ر\\.س|USD|US\\$|\\$|AED|درهم|KWD|EUR|€"
    private const val NUM = "\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?"
    private const val LB = "(?<![A-Za-z\\u0600-\\u06FF])"
    private const val RB = "(?![A-Za-z\\u0600-\\u06FF])"
    private val amountCurFirst = Regex("$LB($CUR)$RB\\s*[:.]?\\s*($NUM)", RegexOption.IGNORE_CASE)
    private val amountNumFirst = Regex("($NUM)\\s*($CUR)$RB", RegexOption.IGNORE_CASE)
    // "credit card" / "debit card" / "بطاقة ائتمان" say nothing about direction
    private val cardPhrase = Regex("\\b(debit|credit|mada|visa|master)\\s*card\\b|بطاقة\\s*(ال)?(ائتمان\\w*|مدى)|مدى", RegexOption.IGNORE_CASE)

    private val expenseWords = Regex(
        "(خصم|مخصوم|شراء|مشتريات|سحب|دفع|مدفوع|سداد|purchase|authorized|authorised|debited|\\bdebit\\b|spent|withdraw|payment|\\bpaid\\b|\\bpos\\b|تحويل صادر|تم تحويل)",
        RegexOption.IGNORE_CASE
    )
    private val incomeWords = Regex(
        "(إيداع|ايداع|إضافة|اضافة|استلام|استلمت|وارد|credited|\\bcredit\\b|received|deposit|refund|استرداد|راتب|salary)",
        RegexOption.IGNORE_CASE
    )
    // Reminders / future charges (e.g. Tabby "will be charged tomorrow"): the real charge arrives as its own bank SMS.
    private val reminderWords = Regex("(will be (charged|debited|deducted)|is due|due (on|tomorrow|today)|reminder|upcoming|سيتم (خصم|سحب)|سوف يتم|تذكير|مستحق|القسط القادم)", RegexOption.IGNORE_CASE)
    private val refundWords = Regex("(refund|reversal|reversed|returned|استرداد|مرتجع|إرجاع|ارجاع|عكس عملية)", RegexOption.IGNORE_CASE)
    // "available credit limit is SAR 13,466.32", "الرصيد المتاح 500": never an amount of the transaction
    private val balanceMask = Regex(
        "(?:(?:available|avail\\.?|new|current|remaining)\\s+)?(?:credit\\s+)?(?:limit|balance)\\s*(?:is|:|=|of)?\\s*(?:(?:$CUR)\\s*)?(?:$NUM)(?:\\s*(?:$CUR))?" +
            "|(?:الرصيد|رصيدك|الحد)[^\\d]{0,25}(?:$NUM)(?:\\s*(?:$CUR))?",
        RegexOption.IGNORE_CASE
    )
    fun clean(body: String) = balanceMask.replace(body, " ")
    private val failedWords = Regex("(رفض|مرفوض|فشل|declined|failed|insufficient|غير كاف|pending|معلق)", RegexOption.IGNORE_CASE)
    private val merchantRx = Regex(
        "(?:\\bat\\b|عند|لدى|لدي|\\bfrom\\b|\\bto\\b|إلى|الى|لصالح|في)\\s+([A-Za-z\\u0600-\\u06FF0-9&'*._ -]{2,40}?)" +
            "(?=\\s+(?:on|في|بتاريخ|يوم|بتاريخ|date|using|via|بواسطة|ب?بطاقة|card)\\b|[.,،:\\n]|\$)",
        RegexOption.IGNORE_CASE
    )

    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) sb.append(
            when (ch) {
                in '٠'..'٩' -> '0' + (ch - '٠')
                in '۰'..'۹' -> '0' + (ch - '۰')
                '٫' -> '.'
                '٬' -> ','
                else -> ch
            }
        )
        return sb.toString()
    }

    /** Sender is a normal phone number: a personal SMS, never read further. */
    fun isPersonalSender(sender: String) = sender.count { it.isDigit() } >= 9 && sender.none { it.isLetter() }

    fun isOtp(body: String) = otpWords.containsMatchIn(body) && standaloneCode.containsMatchIn(body)

    /** Cheap check that the message mentions money at all. */
    fun mentionsMoney(body: String) = clean(body).let { amountCurFirst.containsMatchIn(it) || amountNumFirst.containsMatchIn(it) }

    /** Returns a result only when sure; null means "ask the AI". */
    fun parse(raw: String): Parsed? {
        val body = clean(raw)
        if (failedWords.containsMatchIn(body) || reminderWords.containsMatchIn(body)) return Parsed("ignore")
        val dir = cardPhrase.replace(body, " ")
        val refund = refundWords.containsMatchIn(dir)
        val exp = expenseWords.containsMatchIn(dir)
        val inc = incomeWords.containsMatchIn(dir)
        if (!refund && exp == inc) return null

        val m1 = amountNumFirst.find(body)
        val m2 = amountCurFirst.find(body)
        val (num, cur) = when {
            m1 != null && (m2 == null || m1.range.first <= m2.range.first) -> m1.groupValues[1] to m1.groupValues[2]
            m2 != null -> m2.groupValues[2] to m2.groupValues[1]
            else -> return null
        }
        val amount = num.replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0) return null

        val merchant = merchantRx.find(body)?.groupValues?.get(1)?.trim()?.trimEnd('-', '.', ' ').orEmpty()
        if (merchant.isEmpty() || merchant.all { it.isDigit() || it == '*' }) return null

        return Parsed(
            type = if (refund) "refund" else if (exp) "expense" else "income",
            amount = amount,
            currency = currencyCode(cur),
            merchant = merchant,
            category = guessCategory(merchant, body),
            review = distinctAmounts(body) > 1,
        )
    }

    /** How many different amounts the message holds (fees, installments...): more than one means "please check". */
    private fun distinctAmounts(body: String): Int =
        (amountCurFirst.findAll(body).map { it.groupValues[2] } + amountNumFirst.findAll(body).map { it.groupValues[1] })
            .map { it.replace(",", "").toDoubleOrNull() }.filterNotNull().toSet().size

    fun currencyCode(c: String): String = when (c.uppercase().replace(".", "")) {
        "EGP", "LE", "جنيه", "جنية", "جم", "جم" -> "EGP"
        "SAR", "SR", "ريال", "رس" -> "SAR"
        "USD", "US$", "$" -> "USD"
        "AED", "درهم" -> "AED"
        "EUR", "€" -> "EUR"
        "KWD" -> "KWD"
        else -> c.uppercase()
    }

    private val catKeywords = listOf(
        "أكل ومطاعم" to "talabat|mcdonald|kfc|starbucks|cafe|coffee|restaurant|pizza|burger|hungerstation|jahez|elmenus|مطعم|كافيه|قهوة",
        "سوبرماركت" to "carrefour|spinneys|hyper|panda|danube|othaim|kazyon|metro|seoudi|gourmet|lulu|tamimi|breadfast|rabbit|ماركت|هايبر|بنده|كارفور",
        "مواصلات وبنزين" to "uber|careem|didi|indrive|swvl|petrol|fuel|wataniya|chillout|aldrees|sasco|total|بنزين|محطة|اوبر|كريم",
        "فواتير واشتراكات" to "vodafone|orange|etisalat|\\bwe\\b|stc|mobily|zain|netflix|spotify|shahid|apple|google|youtube|osn|كهرباء|electric|water|مياه|غاز|انترنت|فودافون|اورنج",
        "تسوق" to "amazon|noon|jumia|shein|zara|h&m|ikea|namshi|extra|jarir|تسوق",
        "صحة" to "pharmacy|صيدلية|صيدلي|hospital|clinic|مستشفى|عيادة|seif|el ezaby|العزبي|نهدي|nahdi|dawaa",
        "ترفيه" to "cinema|vox|playstation|steam|سينما",
        "سحب نقدي" to "\\batm\\b|صراف|سحب نقدي",
        "تحويلات" to "instapay|transfer|تحويل|انستاباي|محفظة|wallet",
    ).map { it.first to Regex(it.second, RegexOption.IGNORE_CASE) }

    fun guessCategory(merchant: String, body: String): String =
        catKeywords.firstOrNull { it.second.containsMatchIn(merchant) }?.first
            ?: catKeywords.firstOrNull { it.second.containsMatchIn(body) }?.first
            ?: "أخرى"
}
