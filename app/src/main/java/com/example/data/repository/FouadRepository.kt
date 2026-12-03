package com.example.data.repository

import com.example.BuildConfig
import com.example.data.local.AiModelEntity
import com.example.data.local.AppSettingsEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.FouadAgentDatabase
import com.example.data.local.MessageEntity
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.AiProviderClient
import com.example.data.network.ChatMessagePayload
import com.example.data.network.LocalServerClient
import com.example.data.network.LocalServerStatus
import com.example.data.network.ServerDirectoryListing
import com.example.data.network.ServerFileContent
import com.example.data.network.ServerSseEvent
import com.example.data.network.ServerStepDetail
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DirectSendOutcome(
    val conversationId: Long,
    val usedModelId: String,
    val usedProviderName: String,
    val fallbackOccurred: Boolean,
    val replyText: String
)

class FouadRepository(
    private val db: FouadAgentDatabase,
    private val aiClient: AiProviderClient = AiProviderClient(),
    private val localServerClient: LocalServerClient = LocalServerClient()
) {
    private val conversationDao = db.conversationDao()
    private val messageDao = db.messageDao()
    private val providerDao = db.providerDao()
    private val modelDao = db.modelDao()
    private val settingsDao = db.settingsDao()

    private val seedMutex = Mutex()
    private var seeded = false

    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "أنت FouadAgent، مساعد ذكاء اصطناعي احترافي ومتخصص في البرمجة والتحليل وحل المشكلات. " +
                "أجب باللغة العربية بوضوح ودقة، مع تنسيق الأكواد البرمجية داخل كتل Markdown واضحة."

        val STATIC_GOOGLE_MODELS = listOf(
            "gemini-3.8-flash" to "Google | Gemini 3.8 Flash",
            "gemini-3.7-flash" to "Google | Gemini 3.7 Flash",
            "gemini-3.5-flash" to "Google | Gemini 3.5 Flash",
            "gemini-3.5-flash-lite" to "Google | Gemini 3.5 Flash Lite",
            "gemini-flash-latest" to "Google | Gemini Flash Latest",
            "gemini-4-argon" to "Google | Gemini 4 Argon",
            "gemini-4-carbon" to "Google | Gemini 4 Carbon",
            "gemini-4-hydrogen" to "Google | Gemini 4 Hydrogen",
            "gemini-4-neon" to "Google | Gemini 4 Neon",
            "gemma-4-31b-it" to "Google | Gemma 4 31B IT",
            "gemma-4-26b-a4b-it" to "Google | Gemma 4 26B A4B IT"
        )
    }

    suspend fun ensureInitialized() {
        if (seeded) return
        seedMutex.withLock {
            if (seeded) return
            val defaultProviders = listOf(
                ProviderConfigEntity(
                    id = "gemini",
                    displayName = "Google Gemini",
                    baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                    customApiKey = ""
                ),
                ProviderConfigEntity(
                    id = "groq",
                    displayName = "Groq",
                    baseUrl = "https://api.groq.com/openai/v1",
                    customApiKey = ""
                ),
                ProviderConfigEntity(
                    id = "kilo",
                    displayName = "Kilo",
                    baseUrl = "https://api.kilo.ai/api/gateway",
                    customApiKey = ""
                )
            )
            providerDao.insertIgnoreProviders(defaultProviders)

            val staticModels = STATIC_GOOGLE_MODELS.mapIndexed { index, (id, label) ->
                AiModelEntity(
                    id = id,
                    providerId = "gemini",
                    modelName = id,
                    label = label,
                    isDynamic = false,
                    isEnabled = true,
                    sortOrder = index
                )
            } + listOf(
                AiModelEntity(
                    id = "groq:llama-3.3-70b-versatile",
                    providerId = "groq",
                    modelName = "llama-3.3-70b-versatile",
                    label = "Groq | llama-3.3-70b-versatile",
                    isDynamic = false,
                    isEnabled = true,
                    sortOrder = 200
                ),
                AiModelEntity(
                    id = "kilo:minimax/minimax-m2.5:free",
                    providerId = "kilo",
                    modelName = "minimax/minimax-m2.5:free",
                    label = "Kilo | minimax-m2.5:free",
                    isDynamic = false,
                    isEnabled = true,
                    sortOrder = 300
                )
            )
            modelDao.insertIgnoreModels(staticModels)

            if (settingsDao.getSettings() == null) {
                settingsDao.upsertSettings(
                    AppSettingsEntity(
                        id = 1,
                        selectedModelId = STATIC_GOOGLE_MODELS.first().first,
                        isModelPinned = false,
                        temperature = 0.2f,
                        defaultSystemPrompt = DEFAULT_SYSTEM_PROMPT,
                        localServerEnabled = false,
                        localServerUrl = "http://127.0.0.1:5000",
                        activeConversationId = null
                    )
                )
            }
            seeded = true
        }
    }

    fun observeConversations(query: String): Flow<List<ConversationEntity>> =
        if (query.isBlank()) {
            conversationDao.observeAllConversations()
        } else {
            conversationDao.searchConversations(query.trim())
        }

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        messageDao.observeMessagesForConversation(conversationId)

    fun observeConversation(conversationId: Long): Flow<ConversationEntity?> =
        conversationDao.observeConversationById(conversationId)

    fun observeProviders(): Flow<List<ProviderConfigEntity>> = providerDao.observeProviders()

    fun observeModels(): Flow<List<AiModelEntity>> = modelDao.observeModels()

    fun observeSettings(): Flow<AppSettingsEntity> =
        settingsDao.observeSettings().map {
            it ?: AppSettingsEntity(
                id = 1,
                selectedModelId = STATIC_GOOGLE_MODELS.first().first,
                defaultSystemPrompt = DEFAULT_SYSTEM_PROMPT
            )
        }

    fun getBuildConfigDefaultKey(providerId: String): String = when (providerId) {
        "gemini" -> BuildConfig.GEMINI_API_KEY
        "groq" -> BuildConfig.GROQ_API_KEY
        "kilo" -> BuildConfig.KILO_API_KEY
        else -> ""
    }

    fun getEffectiveApiKey(provider: ProviderConfigEntity): String {
        val custom = provider.customApiKey.trim()
        return custom.ifEmpty { getBuildConfigDefaultKey(provider.id).trim() }
    }

    suspend fun createNewConversation(
        title: String = "محادثة جديدة",
        preferredModelId: String? = null
    ): Long {
        ensureInitialized()
        val settings = settingsDao.getSettings()
        val now = System.currentTimeMillis()
        val convId = conversationDao.insertConversation(
            ConversationEntity(
                title = title,
                systemPrompt = settings?.defaultSystemPrompt ?: DEFAULT_SYSTEM_PROMPT,
                preferredModelId = preferredModelId ?: settings?.selectedModelId ?: STATIC_GOOGLE_MODELS.first().first,
                createdAt = now,
                updatedAt = now
            )
        )
        settingsDao.updateActiveConversation(convId)
        return convId
    }

    suspend fun selectConversation(conversationId: Long?) {
        ensureInitialized()
        settingsDao.updateActiveConversation(conversationId)
    }

    suspend fun togglePinConversation(conversationId: Long, isPinned: Boolean) {
        conversationDao.updateConversationPinned(conversationId, isPinned)
    }

    suspend fun renameConversation(conversationId: Long, newTitle: String) {
        val conv = conversationDao.getConversationById(conversationId) ?: return
        if (newTitle.isBlank()) return
        conversationDao.updateConversation(
            conv.copy(title = newTitle.trim(), updatedAt = System.currentTimeMillis())
        )
    }

    suspend fun deleteConversation(conversationId: Long) {
        val settings = settingsDao.getSettings()
        conversationDao.deleteConversationById(conversationId)
        if (settings?.activeConversationId == conversationId) {
            settingsDao.updateActiveConversation(null)
        }
    }

    suspend fun setSelectedModel(modelId: String, activeConversationId: Long?) {
        ensureInitialized()
        settingsDao.updateSelectedModel(modelId)
        if (activeConversationId != null) {
            conversationDao.updateConversationModel(activeConversationId, modelId)
        }
    }

    suspend fun setModelPinned(pinned: Boolean) {
        ensureInitialized()
        settingsDao.updateModelPinned(pinned)
    }

    suspend fun updateSettings(
        temperature: Float,
        defaultSystemPrompt: String,
        localServerEnabled: Boolean,
        localServerUrl: String
    ) {
        ensureInitialized()
        val current = settingsDao.getSettings() ?: AppSettingsEntity(
            id = 1,
            selectedModelId = STATIC_GOOGLE_MODELS.first().first,
            defaultSystemPrompt = DEFAULT_SYSTEM_PROMPT
        )
        settingsDao.upsertSettings(
            current.copy(
                temperature = temperature.coerceIn(0f, 1.5f),
                defaultSystemPrompt = defaultSystemPrompt.ifBlank { DEFAULT_SYSTEM_PROMPT },
                localServerEnabled = localServerEnabled,
                localServerUrl = localServerUrl.trim().ifBlank { "http://127.0.0.1:5000" }
            )
        )
    }

    suspend fun updateProviderKey(providerId: String, newKey: String) {
        ensureInitialized()
        providerDao.updateCustomKey(providerId, newKey.trim())
    }

    suspend fun refreshDynamicModels(): Int {
        ensureInitialized()
        val providers = providerDao.getProviders()
        var totalAdded = 0
        for (provider in providers) {
            if (provider.id == "gemini") continue
            val key = getEffectiveApiKey(provider)
            if (key.isBlank() || key.startsWith("MY_")) continue
            val filterFree = provider.id == "kilo"
            val fetched = aiClient.fetchModels(
                providerId = provider.id,
                providerDisplayName = provider.displayName,
                baseUrl = provider.baseUrl,
                apiKey = key,
                filterFreeOnly = filterFree
            ).getOrNull() ?: continue
            if (fetched.isNotEmpty()) {
                modelDao.deleteDynamicModelsForProvider(provider.id)
                modelDao.upsertModels(fetched)
                totalAdded += fetched.size
            }
        }
        return totalAdded
    }

    suspend fun testAllProviderKeys(onProgress: suspend (String) -> Unit = {}) {
        ensureInitialized()
        val providers = providerDao.getProviders()
        val models = modelDao.getModels()
        for (provider in providers) {
            val key = getEffectiveApiKey(provider)
            if (key.isBlank() || key.startsWith("MY_")) {
                providerDao.updateTestResult(
                    provider.id,
                    "لا يوجد مفتاح صالح",
                    false,
                    System.currentTimeMillis()
                )
                onProgress("${provider.displayName}: مفقود")
                continue
            }
            val sampleModel = models.firstOrNull { it.providerId == provider.id }?.modelName
                ?: when (provider.id) {
                    "gemini" -> "gemini-3.8-flash"
                    "groq" -> "llama-3.3-70b-versatile"
                    else -> "minimax/minimax-m2.5:free"
                }
            val (ok, status) = aiClient.testProviderKey(provider, key, sampleModel)
            providerDao.updateTestResult(provider.id, status, ok, System.currentTimeMillis())
            onProgress("${provider.displayName}: $status")
        }
    }

    suspend fun recordMessage(
        conversationId: Long,
        role: String,
        content: String,
        modelId: String? = null,
        providerName: String? = null,
        isError: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        messageDao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = role,
                content = content,
                modelId = modelId,
                providerName = providerName,
                isError = isError,
                createdAt = now
            )
        )
        val all = messageDao.getMessagesForConversation(conversationId)
        val tokens = all.sumOf { it.content.length } / 3
        conversationDao.updateConversationTokens(conversationId, tokens, now)
    }

    suspend fun sendDirectChatMessage(
        existingConversationId: Long?,
        userText: String,
        preferredModelId: String,
        isPinned: Boolean,
        onTryingModel: (String) -> Unit = {}
    ): Result<DirectSendOutcome> {
        ensureInitialized()
        val cleanText = userText.trim()
        if (cleanText.isEmpty()) {
            return Result.failure(IllegalArgumentException("الرسالة فارغة"))
        }

        val settings = settingsDao.getSettings()
        val now = System.currentTimeMillis()
        val conversationId = existingConversationId ?: createNewConversation(
            title = cleanText.take(42).replace('\n', ' '),
            preferredModelId = preferredModelId
        )

        val conv = conversationDao.getConversationById(conversationId)
        val isFirstUserMessage = messageDao.getMessagesForConversation(conversationId)
            .none { it.role == "user" }

        messageDao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = "user",
                content = cleanText,
                createdAt = now
            )
        )

        val history = messageDao.getMessagesForConversation(conversationId)
        val systemPrompt = conv?.systemPrompt?.ifBlank { DEFAULT_SYSTEM_PROMPT }
            ?: settings?.defaultSystemPrompt
            ?: DEFAULT_SYSTEM_PROMPT

        val payloadMessages = buildList {
            add(ChatMessagePayload(role = "system", content = systemPrompt))
            history.filter { it.role == "user" || it.role == "assistant" }.forEach { msg ->
                add(ChatMessagePayload(role = msg.role, content = msg.content))
            }
        }

        val allModels = modelDao.getModels()
        val providersById = providerDao.getProviders().associateBy { it.id }

        val preferred = allModels.firstOrNull { it.id == preferredModelId } ?: allModels.firstOrNull()
        if (preferred == null) {
            return Result.failure(IllegalStateException("لا توجد نماذج متاحة"))
        }

        val orderedModels = if (isPinned) {
            listOf(preferred)
        } else {
            // Prioritize preferred model, then diversify across providers if one fails
            val others = allModels.filter { it.id != preferred.id }
            val differentProviders = others.filter { it.providerId != preferred.providerId }
            val sameProviderFallbacks = others.filter { it.providerId == preferred.providerId }
            listOf(preferred) + sameProviderFallbacks.take(2) + differentProviders + sameProviderFallbacks.drop(2)
        }

        val errors = mutableListOf<String>()
        val temperature = settings?.temperature ?: 0.2f

        for (candidate in orderedModels) {
            val provider = providersById[candidate.providerId] ?: continue
            val apiKey = getEffectiveApiKey(provider)
            if (apiKey.isBlank() || apiKey.startsWith("MY_")) {
                errors.add("${provider.displayName}: مفتاح غير مضبوط")
                continue
            }

            onTryingModel(candidate.label)
            val attempt = aiClient.sendChatCompletion(
                baseUrl = provider.baseUrl,
                apiKey = apiKey,
                modelName = candidate.modelName,
                messages = payloadMessages,
                temperature = temperature
            )

            if (attempt.isSuccess) {
                val replyText = attempt.getOrThrow()
                val replyTime = System.currentTimeMillis()
                messageDao.insertMessage(
                    MessageEntity(
                        conversationId = conversationId,
                        role = "assistant",
                        content = replyText,
                        modelId = candidate.id,
                        providerName = provider.displayName,
                        createdAt = replyTime
                    )
                )

                val allAfter = messageDao.getMessagesForConversation(conversationId)
                val tokensEstimate = (systemPrompt.length + allAfter.sumOf { it.content.length }) / 3
                val newTitle = if (isFirstUserMessage) {
                    cleanText.take(42).replace('\n', ' ')
                } else {
                    conv?.title ?: cleanText.take(42)
                }
                conversationDao.updateConversationMeta(
                    id = conversationId,
                    title = newTitle,
                    tokens = tokensEstimate,
                    updatedAt = replyTime
                )

                return Result.success(
                    DirectSendOutcome(
                        conversationId = conversationId,
                        usedModelId = candidate.id,
                        usedProviderName = provider.displayName,
                        fallbackOccurred = candidate.id != preferred.id,
                        replyText = replyText
                    )
                )
            } else {
                val errMsg = attempt.exceptionOrNull()?.message ?: "خطأ غير معروف"
                errors.add("${candidate.modelName}: $errMsg")
            }
        }

        val summaryError = if (isPinned) {
            "فشل النموذج المثبت (${preferred.label}):\n${errors.joinToString("\n")}"
        } else {
            "تعذر الاتصال بجميع المزودين المتاحين:\n${errors.take(4).joinToString("\n")}"
        }

        messageDao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = "error",
                content = summaryError,
                isError = true,
                createdAt = System.currentTimeMillis()
            )
        )
        return Result.failure(IllegalStateException(summaryError))
    }

    // Local Server Bridge Delegations
    suspend fun fetchServerStatus(url: String): Result<LocalServerStatus> =
        localServerClient.fetchStatus(url)

    suspend fun startServerTask(url: String, task: String, modelId: String, reset: Boolean): Result<Boolean> =
        localServerClient.startTask(url, task, modelId, reset)

    suspend fun stopServerTask(url: String): Result<Boolean> =
        localServerClient.sendSimpleCommand(url, "/stop")

    suspend fun pauseServerTask(url: String): Result<Boolean> =
        localServerClient.sendSimpleCommand(url, "/pause")

    suspend fun resumeServerTask(url: String): Result<Boolean> =
        localServerClient.sendSimpleCommand(url, "/resume")

    suspend fun clearServerMemory(url: String): Result<Boolean> =
        localServerClient.sendSimpleCommand(url, "/clear")

    suspend fun testServerKeys(url: String): Result<Boolean> =
        localServerClient.sendSimpleCommand(url, "/test")

    suspend fun listServerFiles(url: String, dir: String): Result<ServerDirectoryListing> =
        localServerClient.listFiles(url, dir)

    suspend fun readServerFile(url: String, path: String): Result<ServerFileContent> =
        localServerClient.readFile(url, path)

    suspend fun fetchServerSteps(url: String): Result<List<ServerStepDetail>> =
        localServerClient.fetchSteps(url)

    fun observeServerSseEvents(url: String, since: Int = 0): Flow<ServerSseEvent> =
        localServerClient.observeEvents(url, since)
}
