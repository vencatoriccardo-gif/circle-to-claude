package app.circletoclaude

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Minimal client for the Anthropic Messages API (no extra libraries). */
object ClaudeClient {

    private const val URL_MESSAGES = "https://api.anthropic.com/v1/messages"

    private const val SYSTEM_PROMPT =
        "The user circled part of their phone screen; the image is that region. " +
            "Answer concisely, in plain text without markdown, in the language of the user's question. " +
            "If they ask nothing specific, say what it is and explain it briefly."

    /** Encodes the crop as a base64 JPEG image block, scaled to a sensible size. */
    fun imageBlock(bmp: Bitmap): JSONObject {
        val maxSide = 1568
        val scale = minOf(1f, maxSide / maxOf(bmp.width, bmp.height).toFloat())
        val img = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else bmp
        val out = ByteArrayOutputStream()
        img.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        return JSONObject()
            .put("type", "image")
            .put(
                "source",
                JSONObject()
                    .put("type", "base64")
                    .put("media_type", "image/jpeg")
                    .put("data", b64),
            )
    }

    /** Blocking call — run it off the main thread. Returns Claude's text reply. */
    fun send(apiKey: String, model: String, messages: List<JSONObject>): String {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("system", SYSTEM_PROMPT)
            .put("messages", JSONArray(messages))

        val conn = (URL(URL_MESSAGES).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(text).getJSONObject("error").getString("message")
                }.getOrNull() ?: text.take(200)
                throw IOException("API error $code: $msg")
            }

            val content = JSONObject(text).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                if (block.optString("type") == "text") sb.append(block.getString("text"))
            }
            return sb.toString().trim()
        } finally {
            conn.disconnect()
        }
    }
}
