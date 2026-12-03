package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class LocalServerStatus(
    val status: String,
    val step: Int,
    val maxSteps: Int,
    val tokens: Int,
    val maxTokens: Int,
    val activeModel: String,
    val phase: String,
    val msgCount: Int,
    val running: Boolean,
    val paused: Boolean,
    val verificationPassed: Boolean,
    val logs: List<String>
)

data class ServerDirectoryItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val mtime: String
)

data class ServerDirectoryListing(
    val cwd: String,
    val parent: String?,
    val items: List<ServerDirectoryItem>
)

data class ServerFileContent(
    val name: String,
    val path: String,
    val mode: String,
    val truncated: Boolean,
    val content: String
)

data class ServerStepDetail(
    val step: Int,
    val status: String,
    val phase: String,
    val model: String,
    val code: String,
    val stdout: String,
    val stderr: String,
    val verified: Boolean
)

data class ServerSseEvent(
    val id: Int,
    val type: String,
    val text: String,
    val role: String? = null
)

class LocalServerClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun cleanUrl(baseUrl: String): String =
        baseUrl.trim().trimEnd('/').ifBlank { "http://127.0.0.1:5000" }

    suspend fun fetchStatus(baseUrl: String): Result<LocalServerStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("${cleanUrl(baseUrl)}/status").get().build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                val obj = JSONObject(body)
                val logsArr = obj.optJSONArray("logs")
                val logs = buildList {
                    if (logsArr != null) {
                        for (i in 0 until logsArr.length()) {
                            add(logsArr.optString(i))
                        }
                    }
                }
                LocalServerStatus(
                    status = obj.optString("status", "Ready"),
                    step = obj.optInt("step", 0),
                    maxSteps = obj.optInt("max_steps", 2000),
                    tokens = obj.optInt("tokens", 0),
                    maxTokens = obj.optInt("max_tokens", 5_000_000),
                    activeModel = obj.optString("active_model", "-"),
                    phase = obj.optString("phase", "Ready"),
                    msgCount = obj.optInt("msg_count", 0),
                    running = obj.optBoolean("running", false),
                    paused = obj.optBoolean("paused", false),
                    verificationPassed = obj.optBoolean("verification_passed", false),
                    logs = logs
                )
            }
        }
    }

    suspend fun startTask(
        baseUrl: String,
        task: String,
        modelId: String,
        reset: Boolean
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("task", task)
                .put("model", modelId)
                .put("reset", reset)
                .toString()
            val request = Request.Builder()
                .url("${cleanUrl(baseUrl)}/start")
                .post(body.toRequestBody(jsonMediaType))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string().orEmpty()
                    throw IllegalStateException("HTTP ${response.code}: $err")
                }
                true
            }
        }
    }

    suspend fun sendSimpleCommand(baseUrl: String, endpoint: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url("${cleanUrl(baseUrl)}/${endpoint.trimStart('/')}")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    true
                }
            }
        }

    suspend fun listFiles(baseUrl: String, dir: String): Result<ServerDirectoryListing> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(dir, "UTF-8")
                val request = Request.Builder()
                    .url("${cleanUrl(baseUrl)}/files?dir=$encoded")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    val obj = JSONObject(raw)
                    if (!obj.optBoolean("ok", false)) {
                        throw IllegalStateException(obj.optString("error", "تعذر قراءة المجلد"))
                    }
                    val arr = obj.optJSONArray("items")
                    val items = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val it = arr.optJSONObject(i) ?: continue
                                add(
                                    ServerDirectoryItem(
                                        name = it.optString("name"),
                                        path = it.optString("path"),
                                        isDir = it.optBoolean("is_dir", false),
                                        size = it.optLong("size", 0L),
                                        mtime = it.optString("mtime", "")
                                    )
                                )
                            }
                        }
                    }
                    val parentVal = if (obj.isNull("parent")) null else obj.optString("parent")
                    ServerDirectoryListing(
                        cwd = obj.optString("cwd", dir),
                        parent = parentVal,
                        items = items
                    )
                }
            }
        }

    suspend fun readFile(baseUrl: String, path: String): Result<ServerFileContent> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(path, "UTF-8")
                val request = Request.Builder()
                    .url("${cleanUrl(baseUrl)}/read?path=$encoded")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    val obj = JSONObject(raw)
                    if (!obj.optBoolean("ok", false)) {
                        throw IllegalStateException(obj.optString("error", "تعذر قراءة الملف"))
                    }
                    ServerFileContent(
                        name = obj.optString("name", path),
                        path = obj.optString("path", path),
                        mode = obj.optString("mode", "text"),
                        truncated = obj.optBoolean("truncated", false),
                        content = obj.optString("content", "")
                    )
                }
            }
        }

    suspend fun fetchSteps(baseUrl: String): Result<List<ServerStepDetail>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url("${cleanUrl(baseUrl)}/steps")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                    val obj = JSONObject(raw)
                    val arr = obj.optJSONArray("details")
                    buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val d = arr.optJSONObject(i) ?: continue
                                add(
                                    ServerStepDetail(
                                        step = d.optInt("step", 0),
                                        status = d.optString("status", "running"),
                                        phase = d.optString("phase", "-"),
                                        model = d.optString("model", "-"),
                                        code = d.optString("code", ""),
                                        stdout = d.optString("stdout", ""),
                                        stderr = d.optString("stderr", ""),
                                        verified = d.optBoolean("verified", false)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

    fun observeEvents(baseUrl: String, initialSince: Int = 0): Flow<ServerSseEvent> = flow {
        val sseClient = client.newBuilder()
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url("${cleanUrl(baseUrl)}/stream?since=$initialSince")
            .addHeader("Accept", "text/event-stream")
            .get()
            .build()
        sseClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use
            val source = response.body?.source() ?: return@use
            while (currentCoroutineContext().isActive && !source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                if (line.startsWith("data:")) {
                    val jsonStr = line.removePrefix("data:").trim()
                    if (jsonStr.isNotEmpty()) {
                        runCatching {
                            val obj = JSONObject(jsonStr)
                            ServerSseEvent(
                                id = obj.optInt("id", 0),
                                type = obj.optString("type", "log"),
                                text = obj.optString("text", ""),
                                role = if (obj.isNull("role")) null else obj.optString("role")
                            )
                        }.getOrNull()?.let { emit(it) }
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)
}
