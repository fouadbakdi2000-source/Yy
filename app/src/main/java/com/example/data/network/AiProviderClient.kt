package com.example.data.network

import com.example.data.local.AiModelEntity
import com.example.data.local.ProviderConfigEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ChatMessagePayload(
    val role: String,
    val content: String
)

class AiProviderClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun sendChatCompletion(
        baseUrl: String,
        apiKey: String,
        modelName: String,
        messages: List<ChatMessagePayload>,
        temperature: Float
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || apiKey.startsWith("MY_")) {
            return@withContext Result.failure(IllegalStateException("مفتاح API غير مضبوط"))
        }

        val charLimit = if (baseUrl.contains("googleapis", ignoreCase = true)) {
            15_000_000 // ~5M tokens
        } else {
            120_000
        }
        val trimmed = trimContext(messages, charLimit)

        val messagesArray = JSONArray()
        for (msg in trimmed) {
            messagesArray.put(
                JSONObject()
                    .put("role", msg.role)
                    .put("content", msg.content)
            )
        }

        val payload = JSONObject()
            .put("model", modelName)
            .put("messages", messagesArray)
            .put("temperature", temperature.toDouble())
            .toString()

        val cleanBase = baseUrl.trimEnd('/')
        val request = Request.Builder()
            .url("$cleanBase/chat/completions")
            .addHeader("Content-Type", "application/json")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("User-Agent", "FouadAgent-Android/1.0")
            .post(payload.toRequestBody(jsonMediaType))
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val snippet = parseApiError(rawBody).ifBlank { rawBody.take(180) }
                    throw IllegalStateException("HTTP ${response.code}: $snippet")
                }
                val root = JSONObject(rawBody)
                val choices = root.optJSONArray("choices")
                    ?: throw IllegalStateException("لا توجد نتائج (choices) في رد المزود")
                if (choices.length() == 0) {
                    throw IllegalStateException("رد فارغ من المزود")
                }
                val msgObj = choices.getJSONObject(0).optJSONObject("message")
                    ?: throw IllegalStateException("تنسيق الرسالة غير مكتمل")
                val content = msgObj.optString("content", "").ifBlank {
                    msgObj.optString("reasoning_content", "")
                }
                if (content.isBlank()) {
                    throw IllegalStateException("المحتوى المرجع فارغ")
                }
                content.trim()
            }
        }
    }

    suspend fun fetchModels(
        providerId: String,
        providerDisplayName: String,
        baseUrl: String,
        apiKey: String,
        filterFreeOnly: Boolean = false
    ): Result<List<AiModelEntity>> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || apiKey.startsWith("MY_")) {
            return@withContext Result.failure(IllegalStateException("مفتاح API مفقود"))
        }
        val cleanBase = baseUrl.trimEnd('/')
        val request = Request.Builder()
            .url("$cleanBase/models")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("User-Agent", "FouadAgent-Android/1.0")
            .get()
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}: ${rawBody.take(140)}")
                }
                val root = JSONObject(rawBody)
                val data = root.optJSONArray("data") ?: JSONArray()
                val result = mutableListOf<AiModelEntity>()
                val baseOrder = when (providerId) {
                    "gemini" -> 100
                    "groq" -> 200
                    else -> 300
                }
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val modelId = item.optString("id", "").trim()
                    if (modelId.isEmpty()) continue
                    val lower = modelId.lowercase()
                    if (listOf("whisper", "tts", "guard", "embed").any { lower.contains(it) }) {
                        continue
                    }
                    if (filterFreeOnly && !modelId.contains(":free")) {
                        continue
                    }
                    result.add(
                        AiModelEntity(
                            id = "$providerId:$modelId",
                            providerId = providerId,
                            modelName = modelId,
                            label = "$providerDisplayName | $modelId",
                            isDynamic = true,
                            isEnabled = true,
                            sortOrder = baseOrder + result.size
                        )
                    )
                    if (result.size >= 12) break
                }
                result
            }
        }
    }

    suspend fun testProviderKey(
        provider: ProviderConfigEntity,
        effectiveKey: String,
        sampleModelName: String
    ): Pair<Boolean, String> {
        val result = sendChatCompletion(
            baseUrl = provider.baseUrl,
            apiKey = effectiveKey,
            modelName = sampleModelName,
            messages = listOf(ChatMessagePayload(role = "user", content = "Reply with OK")),
            temperature = 0.0f
        )
        return result.fold(
            onSuccess = { reply -> true to "متصل (${reply.take(24)})" },
            onFailure = { err -> false to (err.message ?: "فشل الاتصال").take(90) }
        )
    }

    private fun trimContext(
        messages: List<ChatMessagePayload>,
        limitChars: Int
    ): List<ChatMessagePayload> {
        val total = messages.sumOf { it.content.length }
        if (total <= limitChars || messages.size <= 2) return messages

        val head = messages.take(2)
        var current = head.sumOf { it.content.length }
        val tail = mutableListOf<ChatMessagePayload>()
        for (msg in messages.drop(2).asReversed()) {
            val len = msg.content.length
            if (current + len > limitChars) break
            tail.add(msg)
            current += len
        }
        return head + tail.asReversed()
    }

    private fun parseApiError(rawBody: String): String {
        return try {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message").orEmpty()
                .ifBlank { obj.optString("message", "") }
        } catch (_: Exception) {
            ""
        }
    }
}
