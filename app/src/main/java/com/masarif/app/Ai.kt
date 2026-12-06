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
    const val MODEL = "claude-haiku-5-5"

    private val SYSTEM = """You read bank, card and wallet SMS (Arabic or English). For each numbered message return:
type: "expense" (money left the account: purchase, payment, bill, withdrawal, outgoing transfer, fee), "income" (money came in), or "ignore" (OTP/code, ad, balance only, declined, failed, pending).
amount (number), currency (ISO code like EGP, SAR, USD), merchant (short name, empty if none), category (from the list).
Return one item per message, using its number as i."""

    private fun schema(): JSONObject {
        val item = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("i", JSONObject().put("type", "integer"))
                .put("type", JSONObject().put("type", "string").put("enum", JSONArray(listOf("expense", "income", "ignore"))))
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

    class AiError(msg: String) : Exception(msg)

    /** Returns parsed result per index in [batch]. */
    fun parse(apiKey: String, batch: List<Sms>): Map<Int, Parsed> {
        val text = buildString {
            batch.forEachIndexed { i, s -> append(i).append(". [").append(s.sender).append("] ").append(s.body.take(400).replace('\n', ' ')).append('\n') }
        }
        val req = JSONObject()
            .put("model", MODEL)
            .put("max_tokens", 300 + batch.size * 120)
            .put("system", SYSTEM)
            .put("output_config", JSONObject()
                .put("effort", "low")
                .put("format", JSONObject().put("type", "json_schema").put("schema", schema())))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", text)))

        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault(body.take(200))
                throw AiError("خطأ من Claude ($code): $msg")
            }
            val resp = JSONObject(body)
            if (resp.optString("stop_reason") == "refusal") throw AiError("Claude رفض الطلب")
            val content = resp.getJSONArray("content")
            var json: String? = null
            for (k in 0 until content.length()) {
                val b = content.getJSONObject(k)
                if (b.optString("type") == "text") json = b.getString("text")
            }
            val items = JSONObject(json ?: throw AiError("رد فاضي من Claude")).getJSONArray("items")
            val out = HashMap<Int, Parsed>()
            for (k in 0 until items.length()) {
                val o = items.getJSONObject(k)
                val i = o.getInt("i")
                if (i !in batch.indices) continue
                out[i] = Parsed(
                    type = o.getString("type"),
                    amount = o.optDouble("amount", 0.0),
                    currency = o.optString("currency").uppercase(),
                    merchant = o.optString("merchant").trim(),
                    category = o.optString("category").ifBlank { "أخرى" },
                )
            }
            return out
        } finally {
            conn.disconnect()
        }
    }
}
