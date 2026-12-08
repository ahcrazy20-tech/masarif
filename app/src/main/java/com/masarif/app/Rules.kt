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
    private val refundWords = Regex("(refund|reversal|reversed|returned|[اإأ]ستردا[دء]|مرتجع|[اإأ]رجاع|عكس عملية)", RegexOption.IGNORE_CASE)
    // "available credit limit is SAR 13,466.32", "الرصيد المتاح 500": never an amount of the transaction
    private val balanceMask = Regex(
        "(?:(?:available|avail\\.?|new|current|remaining)\\s+)?(?:credit\\s+)?(?:limit|balance)\\s*(?:is|:|=|of)?\\s*(?:(?:$CUR)\\s*)?(?:$NUM)(?:\\s*(?:$CUR))?" +
            "|(?:الرصيد|رصيدك|الحد)[^\\d]{0,25}(?:$NUM)(?:\\s*(?:$CUR))?",
        RegexOption.IGNORE_CASE
    )
    fun clean(body: String) = balanceMask.replace(body, " ")
    private val balanceRx = Regex(
        "(?:available|avail\\.?|new|current|remaining)?\\s*(?:credit\\s+)?\\b(?:limit|balance|bal)\\b\\.?\\s*(?:is|:|=|of)?\\s*(?:(?:$CUR)\\s*)?($NUM)" +
            "|(?:الرصيد|رصيدك|الحد)[^\\d]{0,25}($NUM)",
        RegexOption.IGNORE_CASE
    )
    /** Balance (or available limit) stated after the transaction, used to reconcile consecutive messages. */
    fun balance(body: String): Double? = balanceRx.findAll(body).lastOrNull()?.let { m ->
        (m.groupValues[1].ifBlank { m.groupValues[2] }).replace(",", "").toDoubleOrNull()
    }
    private val failedWords = Regex("(رفض|مرفوض|فشل|declined|failed|insufficient|غير كاف|pending|معلق)", RegexOption.IGNORE_CASE)
    // Latin merchant names inside Arabic text: "من Temu وإعادته ..." -> Temu
    private val latinMerchantRx = Regex("(?:من|from|at|لدى|عند)\\s+([A-Za-z][A-Za-z0-9&'._ -]{1,30}?)(?=\\s+[\\u0600-\\u06FF]|\\s+(?:on|using|via|card)\\b|[.,،:\\n]|$)", RegexOption.IGNORE_CASE)
    // Many banks print one field per line: "لدى: PANDA", "Merchant: STARBUCKS"
    private val labelMerchantRx = Regex("(?:التاجر|المتجر|merchant|store|لدى|عند|من|at|to|إلى)\\s*[:：]\\s*([^\\n\\r]{2,40})", RegexOption.IGNORE_CASE)
    private val labelAmountRx = Regex("(?:المبلغ|مبلغ|amount|amt)\\s*[:：]?\\s*($NUM)", RegexOption.IGNORE_CASE)
    private val transferWords = Regex("(تحويل|حوالة|transfer|top.?up|إضافة رصيد|اضافة رصيد|شحن|instapay|انستاباي)", RegexOption.IGNORE_CASE)
    private val salaryWords = Regex("(راتب|رواتب|salary|payroll)", RegexOption.IGNORE_CASE)
    val ownWalletRx = Regex("(barq|برق|stc\\s*pay|stcpay|اس تي سي باي|إس تي سي باي)", RegexOption.IGNORE_CASE)
    // Money moving between the user's own accounts: wallet top-ups, credit-card bill payments.
    private val topUpRx = Regex("(إضافة|اضافة|شحن)\\s*(أموال|اموال|رصيد|مبلغ)?[^\\n]{0,15}(محفظ|wallet)|(add(ed)?|top.?up|load(ed)?)\\s*(money|funds|balance)?[^\\n]{0,20}wallet|wallet\\s*(top.?up|recharge|load)", RegexOption.IGNORE_CASE)
    private val cardCreditRx = Regex("credit\\s*card\\s*[:\\-]?\\s*(credited|payment)|card\\s*payment\\s*(received|credited)|(سداد|تسديد)\\s*(ال)?(بطاقة|بطاقه|فيزا|ائتمان)|payment\\s*(received\\s*)?(thank|for your (credit )?card)|(الدفع|دفعة)\\s*(على|إلى|الى)\\s*(ال)?بطاقة\\s*(الائتمان|الائتمانية)", RegexOption.IGNORE_CASE)
    fun isInternalMove(body: String) = topUpRx.containsMatchIn(body) || cardCreditRx.containsMatchIn(body)
    fun isTransferLike(body: String) = transferWords.containsMatchIn(body)

    fun incomeCategory(body: String): String = when {
        salaryWords.containsMatchIn(body) -> "راتب"
        Regex("(عمولة|مكافأة|bonus|commission|cashback|كاش باك)", RegexOption.IGNORE_CASE).containsMatchIn(body) -> "عمولة / مكافأة"
        transferWords.containsMatchIn(body) -> "تحويل وارد"
        else -> "دخل آخر"
    }
    private val merchantRx = Regex(
        "(?:\\bat\\b|عند|لدى|لدي|\\bfrom\\b|(?<![\\u0600-\\u06FF])من|\\bto\\b|إلى|الى|لصالح|في)\\s+([A-Za-z\\u0600-\\u06FF0-9&'*._ -]{2,40}?)" +
            "(?=\\s+(?:on|في|بتاريخ|يوم|بتاريخ|date|using|via|بواسطة|ب?بطاقة|card)\\b|[.,،:\\n]|\$)",
        RegexOption.IGNORE_CASE
    )

    // BNPL apps (Tamara / Tabby) only announce plans and installments; the real charge is the bank's own SMS.
    private val bnplSender = Regex("tamara|tabby|تمارا|تابي", RegexOption.IGNORE_CASE)
    private val installmentNotice = Regex("(دفعة مقسمة|مقسمة إلى|مقسّمة|تأكيد دفعة|split (in|into) \\d|pay in \\d|in \\d+ (installments|payments))", RegexOption.IGNORE_CASE)
    fun isBnplNotice(sender: String, body: String) = bnplSender.containsMatchIn(sender) || installmentNotice.containsMatchIn(body)

    /** Amount + store from a BNPL notice, e.g. "المتجر: Aldo Online ... الطلب: SAR 285.00". */
    fun bnplInfo(body: String): Pair<String, Double>? {
        val b = clean(body)
        val m = amountCurFirst.find(b) ?: amountNumFirst.find(b) ?: return null
        val n = (if (m.groupValues[1].firstOrNull()?.isDigit() == true) m.groupValues[1] else m.groupValues[2]).replace(",", "").toDoubleOrNull() ?: return null
        val store = Regex("(?:المتجر|store|merchant)\\s*[:：]\\s*([^\\n]{2,40})", RegexOption.IGNORE_CASE).find(b)?.groupValues?.get(1)?.trim()
            ?: (latinMerchantRx.find(b) ?: merchantRx.find(b))?.groupValues?.get(1)?.trim() ?: ""
        return store to n
    }

    private val egyptBanks = setOf("CIB", "البنك الأهلي المصري", "بنك مصر")
    fun isEgyptBank(bank: String) = bank in egyptBanks

    data class Meta(val bank: String, val card: String, val method: String)

    private val banks = listOf(
        "بنك الرياض" to "riyad\\s*bank|riyadbank|بنك الرياض",
        "مصرف الراجحي" to "al\\s*rajhi|alrajhi|الراجحي",
        "البنك الأهلي (SNB)" to "\\bsnb\\b|alahli|al\\s*ahli|\\bncb\\b|الأهلي|الاهلي",
        "ساب" to "\\bsabb\\b|ساب",
        "الإنماء" to "alinma|الإنماء|الانماء",
        "البنك السعودي الفرنسي" to "\\bbsf\\b|fransi|الفرنسي",
        "البنك العربي" to "\\banb\\b|arab\\s*national|العربي الوطني",
        "بنك الجزيرة" to "aljazira|al\\s*jazira|الجزيرة",
        "بنك البلاد" to "albilad|al\\s*bilad|البلاد",
        "stc bank" to "stc\\s*bank|stcpay|stc\\s*pay",
        "برق" to "\\bbarq\\b|برق",
        "الإمارات دبي الوطني" to "emirates\\s*nbd|\\benbd\\b|الإمارات دبي",
        "أبوظبي التجاري" to "\\badcb\\b",
        "مشرق" to "mashreq|المشرق",
        "CIB" to "\\bcib\\b|التجاري الدولي",
        "البنك الأهلي المصري" to "\\bnbe\\b|national bank of egypt",
        "بنك مصر" to "banque\\s*misr|بنك مصر",
        "QNB" to "\\bqnb\\b",
        "Tabby" to "tabby",
        "Tamara" to "tamara|تمارا",
    ).map { it.first to Regex(it.second, RegexOption.IGNORE_CASE) }

    private val cardRx = Regex("(?:xx+|\\*+|ending(?:\\s+(?:in|with))?|المنتهية بـ?|تنتهي بـ?|رقم|card|بطاقة)\\s*[:#]?\\s*[xX*]*\\s*(\\d{4})\\b", RegexOption.IGNORE_CASE)
    private val methods = listOf(
        "Apple Pay" to "apple\\s*pay|ابل باي|آبل باي",
        "STC Pay" to "stc\\s*pay",
        "سحب صراف" to "\\batm\\b|صراف|سحب نقدي",
        "تحويل" to "transfer|تحويل|حوالة|instapay|انستاباي",
        "أونلاين" to "online|internet|اونلاين|أونلاين|انترنت|إنترنت",
        "نقاط بيع" to "\\bpos\\b|نقاط بيع|مدى",
    ).map { it.first to Regex(it.second, RegexOption.IGNORE_CASE) }

    /** Source bank (sender first, then the text), card last 4 digits and payment method. */
    fun meta(sender: String, body: String): Meta {
        val bank = banks.firstOrNull { it.second.containsMatchIn(sender) }?.first
            ?: banks.firstOrNull { it.second.containsMatchIn(body) }?.first ?: ""
        val card = cardRx.find(body)?.groupValues?.get(1) ?: ""
        val method = methods.firstOrNull { it.second.containsMatchIn(body) }?.first
            ?: if (card.isNotEmpty() && Regex("card|بطاقة", RegexOption.IGNORE_CASE).containsMatchIn(body)) "بطاقة" else ""
        return Meta(bank, card, method)
    }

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
    fun mentionsMoney(body: String) = clean(body).let { amountCurFirst.containsMatchIn(it) || amountNumFirst.containsMatchIn(it) || labelAmountRx.containsMatchIn(it) }

    /** Returns a result only when sure; null means "ask the AI". */
    fun parse(raw: String, sender: String = ""): Parsed? {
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
            else -> {
                // "المبلغ: 50.00" with no currency word: use the bank's home currency
                val la = labelAmountRx.find(body) ?: return null
                la.groupValues[1] to (if (isEgyptBank(meta(sender, raw).bank)) "EGP" else "SAR")
            }
        }
        var amount = num.replace(",", "").toDoubleOrNull() ?: return null
        var curTok = cur
        // Foreign purchase: "USD 10.00 ... SAR 37.50" -> count what actually left the account (SAR/EGP).
        val pairs = amountCurFirst.findAll(body).map { it.groupValues[2] to it.groupValues[1] } + amountNumFirst.findAll(body).map { it.groupValues[1] to it.groupValues[2] }
        pairs.firstOrNull { currencyCode(it.second) == "SAR" || currencyCode(it.second) == "EGP" }?.let { (n, c) ->
            if (currencyCode(curTok) != "SAR" && currencyCode(curTok) != "EGP") { n.replace(",", "").toDoubleOrNull()?.let { amount = it; curTok = c } }
        }
        if (amount <= 0) return null

        val merchant = (labelMerchantRx.find(body) ?: latinMerchantRx.find(body) ?: merchantRx.find(body))?.groupValues?.get(1)?.trim()?.trimEnd('-', '.', ' ').orEmpty()
        if (merchant.isEmpty() || merchant.all { it.isDigit() || it == '*' }) return null

        var conf = 92
        if (distinctAmounts(body) > 1) conf -= 25
        if (merchant.length > 30) conf -= 15
        if (exp && inc) conf -= 20
        return Parsed(
            type = if (refund) "refund" else if (exp) "expense" else "income",
            amount = amount,
            currency = currencyCode(curTok),
            merchant = merchant,
            category = if (!refund && !exp) incomeCategory(body) else guessCategory(merchant, body),
            review = conf < 70,
            conf = conf,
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
        "رسوم بنكية" to "\\bfees?\\b|\\bvat\\b|رسوم|ضريبة القيمة|عمولة",
        "تحويلات" to "instapay|transfer|تحويل|انستاباي|محفظة|wallet",
    ).map { it.first to Regex(it.second, RegexOption.IGNORE_CASE) }

    fun guessCategory(merchant: String, body: String): String =
        catKeywords.firstOrNull { it.second.containsMatchIn(merchant) }?.first
            ?: catKeywords.firstOrNull { it.second.containsMatchIn(body) }?.first
            ?: "أخرى"
}
