package com.example.aichat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class Img(val mime: String, val b64: String)
data class Msg(val role: String, val text: String, val img: Img? = null, val isError: Boolean = false)
data class Cfg(
    val provider: String = "anthropic",
    val key: String = "",
    val model: String = "",
    val baseUrl: String = "",
    val system: String = ""
)

class Store(c: Context) {
    private val p = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    fun load() = Cfg(
        p.getString("pr", "anthropic")!!, p.getString("ky", "")!!,
        p.getString("md", "")!!, p.getString("bu", "")!!, p.getString("sp", "")!!
    )

    fun save(c: Cfg) {
        p.edit().putString("pr", c.provider).putString("ky", c.key).putString("md", c.model)
            .putString("bu", c.baseUrl).putString("sp", c.system).apply()
    }

    companion object {
        fun readImage(ctx: Context, uri: Uri): Img? {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scale = minOf(1f, 1280f / maxOf(bmp.width, bmp.height))
            val out = if (scale < 1f)
                Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
            else bmp
            val bos = ByteArrayOutputStream()
            out.compress(Bitmap.CompressFormat.JPEG, 85, bos)
            return Img("image/jpeg", Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
        }
    }
}

object Api {
    val PROVIDERS = listOf(
        "anthropic" to "Anthropic (Claude)",
        "openai" to "OpenAI",
        "gemini" to "Google Gemini",
        "openrouter" to "OpenRouter",
        "custom" to "Custom (OpenAI-compatible)"
    )
    val DEF = mapOf(
        "anthropic" to "claude-sonnet-4-6",
        "openai" to "gpt-4o",
        "gemini" to "gemini-2.0-flash",
        "openrouter" to "anthropic/claude-sonnet-4.5",
        "custom" to ""
    )
    private const val SYS =
        "You are an expert software engineer and UI designer. Write complete, working code. " +
        "When given an image of a UI, reproduce the design as closely as possible (layout, spacing, colors, typography). " +
        "Infer missing details from brief hints. Reply in the user's language."

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun chat(cfg: Cfg, all: List<Msg>, web: Boolean): String = withContext(Dispatchers.IO) {
        val hist = all.filter { !it.isError }
        val model = cfg.model.ifBlank { DEF[cfg.provider] ?: "" }
        val sys = cfg.system.ifBlank { SYS }
        when (cfg.provider) {
            "anthropic" -> anthropic(cfg, model, sys, hist, web)
            "gemini" -> gemini(cfg, model, sys, hist, web)
            else -> openai(cfg, model, sys, hist, web)
        }
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val rb = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> rb.addHeader(k, v) }
        client.newCall(rb.build()).execute().use { r ->
            val s = r.body?.string() ?: ""
            val j = try { JSONObject(s) } catch (e: Exception) { JSONObject().put("error", s) }
            if (!r.isSuccessful) {
                val e = j.opt("error")
                throw Exception(if (e is JSONObject) e.optString("message") else (e?.toString() ?: s))
            }
            return j
        }
    }

    private fun anthropic(cfg: Cfg, model: String, sys: String, hist: List<Msg>, web: Boolean): String {
        val msgs = JSONArray()
        hist.forEach { m ->
            val c = JSONArray()
            m.img?.let {
                c.put(JSONObject().put("type", "image").put("source",
                    JSONObject().put("type", "base64").put("media_type", it.mime).put("data", it.b64)))
            }
            c.put(JSONObject().put("type", "text").put("text", m.text))
            msgs.put(JSONObject().put("role", m.role).put("content", c))
        }
        val body = JSONObject().put("model", model).put("max_tokens", 8000)
            .put("system", sys).put("messages", msgs)
        if (web) body.put("tools", JSONArray().put(JSONObject()
            .put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 5)))
        val j = post("https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to cfg.key, "anthropic-version" to "2023-06-01"), body)
        val arr = j.getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("type") == "text") sb.append(o.optString("text"))
        }
        return sb.toString()
    }

    private fun gemini(cfg: Cfg, model: String, sys: String, hist: List<Msg>, web: Boolean): String {
        val contents = JSONArray()
        hist.forEach { m ->
            val parts = JSONArray()
            m.img?.let {
                parts.put(JSONObject().put("inlineData",
                    JSONObject().put("mimeType", it.mime).put("data", it.b64)))
            }
            parts.put(JSONObject().put("text", m.text))
            contents.put(JSONObject().put("role", if (m.role == "user") "user" else "model").put("parts", parts))
        }
        val body = JSONObject().put("contents", contents).put("systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
        if (web) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        val j = post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to cfg.key), body)
        val parts = j.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    private fun openai(cfg: Cfg, model: String, sys: String, hist: List<Msg>, web: Boolean): String {
        val base = when (cfg.provider) {
            "openai" -> "https://api.openai.com/v1"
            "openrouter" -> "https://openrouter.ai/api/v1"
            else -> cfg.baseUrl.trimEnd('/')
        }
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", sys))
        hist.forEach { m ->
            if (m.img != null) {
                val c = JSONArray()
                c.put(JSONObject().put("type", "image_url").put("image_url",
                    JSONObject().put("url", "data:${m.img.mime};base64,${m.img.b64}")))
                c.put(JSONObject().put("type", "text").put("text", m.text))
                msgs.put(JSONObject().put("role", m.role).put("content", c))
            } else msgs.put(JSONObject().put("role", m.role).put("content", m.text))
        }
        val mdl = if (cfg.provider == "openrouter" && web && !model.endsWith(":online")) "$model:online" else model
        val j = post("$base/chat/completions", mapOf("Authorization" to "Bearer ${cfg.key}"),
            JSONObject().put("model", mdl).put("messages", msgs))
        return j.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
    }
}
