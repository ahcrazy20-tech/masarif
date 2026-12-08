package com.masarif.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sends only the messages the local rules could not read, in one batched request,
 * to the cheapest Claude model with low effort and a strict JSON schema.
 */
object Ai {
    const val CLAUDE_MODEL = "claude-haiku-5-5"
    const val GEMINI_MODEL = "gemini-3.5-flash-lite"
    /** Free second opinion on Groq (OpenAI-compatible). Fallback if it is retired. */
    /** gpt-oss-120b supports strict JSON-schema output on Groq, so its answers always parse. */
    const val GROQ_MODEL = "openai/gpt-oss-120b"
    private const val GROQ_FALLBACK = "openai/gpt-oss-20b"
    /** Messages per Groq request: small answers stay well under the free 8K tokens/min. */
    private const val GROQ_BATCH = 10
    /** Free tier ~8K tokens/min: one ~3K-token request every 25s stays under it. */
    private const val GROQ_GAP_MS = 25_000L
    /** Start of the last Groq reply/error, shown in the app when something goes wrong. */
    @Volatile var lastGroqRaw = ""
    @Volatile private var lastGroq = 0L
    /** Set when Groq hit its daily quota; cross-checking pauses until the next day. */
    @Volatile var groqPausedDay = -1
    /** Google alias that always points at the current Flash-Lite; used if the named model 404s. */
    private const val GEMINI_FALLBACK = "gemini-flash-lite-latest"
    fun modelName(provider: String, gemini: String = GEMINI_MODEL) = if (provider == "gemini") gemini else CLAUDE_MODEL

    private val SYSTEM = """You read bank, card and wallet SMS (Arabic or English). For each numbered message return:
type: "expense" (money left the account: purchase, card authorization, payment, bill, withdrawal, outgoing transfer, fee), "income" (money came in), "refund" (a previous purchase was refunded/reversed), or "ignore" (OTP/code, ad, balance only, declined, failed, pending, or a reminder that something WILL be charged later, e.g. Tabby/Tamara installment reminders).
The amount is the transaction amount only, never the account balance or available credit limit. Currency must be what the message says (EGP for Egyptian pounds, SAR for riyals).
amount (number), currency (ISO code like EGP, SAR, USD), merchant (short name, empty if none), category (from the list).
Return one item per message, using its number as i."""

    private fun schema(): JSONObject {
        val item = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("i", JSONObject().put("type", "integer"))
                .put("type", JSONObject().put("type", "string").put("enum", JSONArray(listOf("expense", "income", "refund", "ignore"))))
                .put("amount", JSONObject().put("type", "number"))
                .put("currency", JSONObject().put("type", "string"))
                .put("merchant", JSONObject().put("type", "string"))
                .put("category", JSONObject().put("type", "string").put("enum", JSONArray(CATEGORIES))))
            .put("required", JSONArray(listOf("i", "type", "amount", "currency", "merchant", "category")))
            .put("additionalProperties", false)
        return JSONObject()
            .put("type", "object")
            .put("properties", JSONObject().put("items", JSONObject().put("type", "array").put("items", item)))
            .put("required", JSONArray(listOf("items")))
            .put("additionalProperties", false)
    }

    private const val ANALYSIS_PROMPT = "أنت محلل مصاريف شخصية. هتاخد ملخص أرقام (مش رسايل). رد بالعامية المصرية وباختصار (أقل من 250 كلمة): ١) أهم ٣ ملاحظات ومقارنة بالشهور اللي فاتت ٢) أي حاجة غريبة أو مرتفعة ٣) ٣ نصايح عملية للتوفير بأرقام. متخترعش أرقام مش في البيانات."

    private const val ASK_PROMPT = "أنت مساعد مصاريف شخصية. هتاخد سؤال وبيانات مجمّعة (JSON لشهور وفئات وتجار وبنوك). جاوب بالعامية المصرية وباختصار وبأرقام من البيانات بس. لو الإجابة مش في البيانات قول إنك مش متأكد، ومتخترعش أرقام."
    fun ask(provider: String, apiKey: String, summary: String, question: String) =
        analyze(provider, apiKey, "السؤال: $question\nالبيانات: $summary", ASK_PROMPT)

    /** On-demand only: sends a compact aggregate to a stronger model and returns the plain-text insights. */
    fun analyze(provider: String, apiKey: String, summary: String, system: String = ANALYSIS_PROMPT): String {
        if (provider == "gemini") {
            val req = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", summary)))))
            var last: AiError? = null
            for (m in listOf("gemini-3.5-flash", GEMINI_FALLBACK)) {
                try {
                    val r = post("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent", mapOf("x-goog-api-key" to apiKey), req, "Gemini")
                    return r.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")
                        ?: throw AiError("رد فاضي")
                } catch (e: AiError) { last = e; if (e.code != 404 && e.code != 503) throw e }
            }
            throw last ?: AiError("Gemini مش متاح")
        }
        val req = JSONObject().put("model", "claude-opus-5-5").put("max_tokens", 2000).put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", summary)))
        val resp = post("https://api.anthropic.com/v1/messages", mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"), req, "Claude")
        val c = resp.getJSONArray("content")
        return (0 until c.length()).map { c.getJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("\n") { it.getString("text") }
            .ifBlank { throw AiError("رد فاضي") }
    }

    class AiError(msg: String, val code: Int = 0) : Exception(msg)

    /** Returns parsed result per index in [batch]. */
    private val FULL = """You are the accounting engine of a personal expense tracker. You read bank, card and wallet SMS (Arabic or English, Saudi and Egyptian). For each numbered message return type, amount, currency, merchant, category, conf (0-100 confidence).
LEDGER RULES:
- "expense": money really left the user to a third party: purchase, card authorization, bill, fee, ATM cash withdrawal, outgoing transfer to another person or business.
- "income": only salary or a genuine external credit (someone else paid the user). Category راتب for salary.
- "transfer": money moved between the user's OWN accounts. This includes: top-ups/adding money to a wallet (Barq, STC Pay, any wallet), transfers to the user's own account or wallet, credit-card bill payments and repayments (including a credit card message saying "Credited" or a payment received on a card, or the bank debit that pays a card), and standing orders between own accounts. These are never income and never expense, because the real spending is already counted from the card's own purchase messages.
- "refund": a purchase was refunded/reversed.
- "ignore": OTP/codes, ads, balance-only notices, declined/failed/pending, and reminders that something WILL be charged later (Tabby/Tamara installment notices).
The amount is only the transaction amount, never the balance, available limit or credit limit. If a purchase is in a foreign currency, use the currency stated for that amount. EGP = Egyptian pounds, SAR = riyals. Merchant: short clean name (empty if none). Return one item per message, using its number as i."""

    private fun batchText(batch: List<Sms>) = buildString {
        batch.forEachIndexed { i, s -> append(i).append(". [").append(s.sender).append("] ").append(s.body.take(400).replace('\n', ' ')).append('\n') }
    }

    /** The user's own fixes, shown to the model as examples to follow. */
    private fun withExamples(system: String, examples: String) =
        if (examples.isBlank()) system else "$system\nTHE USER CORRECTED THESE BEFORE. Treat similar messages the same way:\n$examples"

    fun parse(provider: String, apiKey: String, batch: List<Sms>, geminiModel: String = GEMINI_MODEL, full: Boolean = false, examples: String = ""): Map<Int, Parsed> {
        val text = batchText(batch)
        return if (provider == "gemini") parseGemini(apiKey, text, batch.size, geminiModel, withExamples(if (full) FULL else SYSTEM, examples)) else parseClaude(apiKey, text, batch.size)
    }

    /** Groq's 429 says "Please try again in 7.5s": wait that long (plus a little). */
    private fun retryAfterMs(e: AiError?): Long = e?.takeIf { it.code == 429 }?.message?.let {
        Regex("try again in ([0-9.]+)(ms|s)").find(it)?.let { m -> val v = m.groupValues[1].toDouble(); ((if (m.groupValues[2] == "ms") v else v * 1000) + 1500).toLong() }
    } ?: 0L

    private class BadJson : Exception()

    /** Pulls the items array out of a reply that may have code fences, prose around it, or be a bare array. */
    internal fun lenientItems(raw: String): JSONArray {
        val t = raw.replace(Regex("```(?:json)?", RegexOption.IGNORE_CASE), "").trim()
        val o = t.indexOf('{'); val a = t.indexOf('[')
        if (a >= 0 && (o < 0 || a < o)) return JSONArray(t.substring(a, t.lastIndexOf(']') + 1))
        val obj = JSONObject(t.substring(o, t.lastIndexOf('}') + 1))
        obj.optJSONArray("items")?.let { return it }
        obj.keys().forEach { k -> obj.optJSONArray(k)?.let { return it } }
        throw org.json.JSONException("no items")
    }

    /** If Groq's JSON is broken, retry the batch in halves (smaller answers come back clean far more often). */
    fun parseGroq(apiKey: String, batch: List<Sms>, model: String = GROQ_MODEL, examples: String = ""): Map<Int, Parsed> {
        if (batch.size <= GROQ_BATCH) return groqSplit(apiKey, batch, model, examples)
        val out = HashMap<Int, Parsed>()
        batch.chunked(GROQ_BATCH).forEachIndexed { k, part -> groqSplit(apiKey, part, model, examples).forEach { (i, p) -> out[k * GROQ_BATCH + i] = p } }
        return out
    }

    private fun groqSplit(apiKey: String, batch: List<Sms>, model: String, examples: String): Map<Int, Parsed> = try {
        groqOnce(apiKey, batch, model, examples)
    } catch (e: BadJson) {
        if (batch.size <= 2) throw AiError("رد Groq مش JSON سليم")
        val half = batch.size / 2
        val a = groqSplit(apiKey, batch.subList(0, half), model, examples)
        val b = groqSplit(apiKey, batch.subList(half, batch.size), model, examples)
        a + b.mapKeys { it.key + half }
    }

    /** Second opinion from Groq with the same ledger rules. Paced and retried for the free tier. */
    private fun groqOnce(apiKey: String, batch: List<Sms>, model: String, examples: String): Map<Int, Parsed> {
        val today = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        if (groqPausedDay == today) throw AiError("Groq خلّص حد اليوم المجاني", 429)
        val cats = CATEGORIES + INCOME_CATEGORIES
        val system = withExamples(FULL, examples) + "\nReply in JSON: {\"items\":[{\"i\":0,\"type\":\"expense\",\"amount\":0,\"currency\":\"SAR\",\"merchant\":\"\",\"category\":\"\",\"conf\":90}]}. type is one of expense, income, refund, transfer, ignore. category is one of: " + cats.joinToString(", ")
        fun req(m: String): JSONObject {
            val strict = m.startsWith("openai/gpt-oss") || m.startsWith("qwen/")
            val r = JSONObject().put("model", m).put("temperature", 0)
                .put("max_tokens", (if (strict) 2500 else 400) + batch.size * 120)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", batchText(batch))))
            if (strict) {
                fun t(x: String) = JSONObject().put("type", x)
                val item = JSONObject().put("type", "object").put("additionalProperties", false)
                    .put("properties", JSONObject()
                        .put("i", t("integer"))
                        .put("type", t("string").put("enum", JSONArray(listOf("expense", "income", "refund", "transfer", "ignore"))))
                        .put("amount", t("number")).put("currency", t("string")).put("merchant", t("string"))
                        .put("category", t("string").put("enum", JSONArray(cats))).put("conf", t("integer")))
                    .put("required", JSONArray(listOf("i", "type", "amount", "currency", "merchant", "category", "conf")))
                val schema = JSONObject().put("type", "object").put("additionalProperties", false)
                    .put("properties", JSONObject().put("items", JSONObject().put("type", "array").put("items", item)))
                    .put("required", JSONArray(listOf("items")))
                r.put("response_format", JSONObject().put("type", "json_schema").put("json_schema",
                    JSONObject().put("name", "sms_items").put("strict", true).put("schema", schema)))
                if (m.startsWith("openai/gpt-oss")) r.put("reasoning_effort", "low")
            } else r.put("response_format", JSONObject().put("type", "json_object"))
            return r
        }
        var last: AiError? = null
        loop@ for (m in listOf(model, GROQ_MODEL, GROQ_FALLBACK).distinct()) {
            for (wait in longArrayOf(0, 15_000, 40_000)) {
                synchronized(this) {
                    val gap = GROQ_GAP_MS - (System.currentTimeMillis() - lastGroq)
                    if (gap > 0) Thread.sleep(gap)
                    if (wait > 0) Thread.sleep(maxOf(wait, retryAfterMs(last)))
                    lastGroq = System.currentTimeMillis()
                }
                try {
                    val r = post("https://api.groq.com/openai/v1/chat/completions", mapOf("authorization" to "Bearer $apiKey"), req(m), "Groq")
                    val out = r.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                        ?: throw AiError("رد فاضي من Groq")
                    return try { toParsed(lenientItems(out), batch.size).also { lastGroqRaw = "" } } catch (_: Exception) {
                        lastGroqRaw = "$m: " + out.take(200).ifBlank { "(فاضي، finish=${r.optJSONArray("choices")?.optJSONObject(0)?.optString("finish_reason")})" }
                        throw BadJson()
                    }
                } catch (e: AiError) {
                    last = e; lastGroqRaw = "$m: ${e.message?.take(200)}"
                    if (e.code == 400 && "json" in (e.message ?: "").lowercase()) throw BadJson()
                    if (e.code == 429 && Regex("per day|TPD|RPD", RegexOption.IGNORE_CASE).containsMatchIn(e.message ?: "")) { groqPausedDay = today; throw e }
                    if (e.code == 404 || (e.code == 400 && "model" in (e.message ?: ""))) continue@loop
                    if (e.code != 429 && e.code != 503 && e.code != 500 && e.code != 498) throw e
                }
            }
        }
        throw last ?: AiError("Groq مش متاح دلوقتي")
    }

    private fun toParsed(items: JSONArray, n: Int): Map<Int, Parsed> {
        val out = HashMap<Int, Parsed>()
        for (k in 0 until items.length()) {
            val o = items.getJSONObject(k)
            val i = o.optInt("i", -1)
            if (i !in 0 until n) continue
            out[i] = Parsed(
                type = o.optString("type").lowercase().takeIf { it in setOf("expense", "income", "refund", "transfer", "ignore") } ?: continue,
                amount = o.optDouble("amount", 0.0),
                currency = o.optString("currency").uppercase(),
                merchant = o.optString("merchant").trim(),
                category = o.optString("category").takeIf { it in CATEGORIES || it in INCOME_CATEGORIES } ?: "أخرى",
                conf = o.optInt("conf", 85).coerceIn(0, 100),
            )
        }
        return out
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject, who: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20_000; readTimeout = 120_000; doOutput = true
            setRequestProperty("content-type", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text.take(200))
                throw AiError("خطأ من $who ($code): $msg", code)
            }
            return JSONObject(text)
        } finally { conn.disconnect() }
    }

    private fun geminiSchema(): JSONObject {
        fun t(x: String) = JSONObject().put("type", x)
        val item = JSONObject().put("type", "OBJECT").put("properties", JSONObject()
            .put("i", t("INTEGER"))
            .put("type", t("STRING").put("enum", JSONArray(listOf("expense", "income", "refund", "transfer", "ignore"))))
            .put("amount", t("NUMBER")).put("currency", t("STRING")).put("merchant", t("STRING")).put("conf", t("INTEGER"))
            .put("category", t("STRING").put("enum", JSONArray(CATEGORIES + INCOME_CATEGORIES))))
            .put("required", JSONArray(listOf("i", "type", "amount", "currency", "merchant", "category")))
        return JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject().put("items", JSONObject().put("type", "ARRAY").put("items", item)))
            .put("required", JSONArray(listOf("items")))
    }

    private fun parseGemini(apiKey: String, text: String, n: Int, model: String, system: String = SYSTEM): Map<Int, Parsed> {
        val req = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("temperature", 0)
                .put("responseMimeType", "application/json")
                .put("responseSchema", geminiSchema()))
        fun call(m: String) = post("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
            mapOf("x-goog-api-key" to apiKey), req, "Gemini")
        // Overloaded (503/429/500): retry with backoff, then try the next model. A missing model (404) moves on at once.
        var last: AiError? = null
        var resp: JSONObject? = null
        loop@ for (m in listOf(model, GEMINI_FALLBACK, "gemini-3.5-flash").distinct()) {
            for (wait in longArrayOf(0, 3_000, 8_000)) {
                if (wait > 0) Thread.sleep(wait)
                try { resp = call(m); break@loop } catch (e: AiError) {
                    last = e
                    if (e.code != 503 && e.code != 429 && e.code != 500) { if (e.code == 404) continue@loop else throw e }
                }
            }
        }
        if (resp == null) throw last ?: AiError("Gemini مش متاح دلوقتي")
        val out = resp.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?.optJSONObject(0)?.optString("text") ?: throw AiError("رد فاضي من Gemini")
        return toParsed(JSONObject(out).getJSONArray("items"), n)
    }

    private fun parseClaude(apiKey: String, text: String, n: Int): Map<Int, Parsed> {
        val req = JSONObject()
            .put("model", CLAUDE_MODEL)
            .put("max_tokens", 300 + n * 120)
            .put("system", SYSTEM)
            .put("output_config", JSONObject()
                .put("effort", "low")
                .put("format", JSONObject().put("type", "json_schema").put("schema", schema())))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", text)))
        val resp = post("https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"), req, "Claude")
        if (resp.optString("stop_reason") == "refusal") throw AiError("Claude رفض الطلب")
        val content = resp.getJSONArray("content")
        var json: String? = null
        for (k in 0 until content.length()) {
            val b = content.getJSONObject(k)
            if (b.optString("type") == "text") json = b.getString("text")
        }
        return toParsed(JSONObject(json ?: throw AiError("رد فاضي من Claude")).getJSONArray("items"), n)
    }
}
