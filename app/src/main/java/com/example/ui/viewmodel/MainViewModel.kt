package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AiModelEntity
import com.example.data.local.AppSettingsEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.MessageEntity
import com.example.data.local.ProviderConfigEntity
import com.example.data.network.LocalServerStatus
import com.example.data.network.ServerDirectoryListing
import com.example.data.network.ServerFileContent
import com.example.data.network.ServerStepDetail
import com.example.data.repository.FouadRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatUiState(
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversation: ConversationEntity? = null,
    val messages: List<MessageEntity> = emptyList(),
    val models: List<AiModelEntity> = emptyList(),
    val providers: List<ProviderConfigEntity> = emptyList(),
    val settings: AppSettingsEntity = AppSettingsEntity(
        id = 1,
        selectedModelId = "gemini-3.8-flash",
        defaultSystemPrompt = FouadRepository.DEFAULT_SYSTEM_PROMPT
    ),
    val searchQuery: String = "",
    val composerText: String = "",
    val isSending: Boolean = false,
    val activeTryingModel: String? = null,
    val isTestingKeys: Boolean = false,
    val isRefreshingModels: Boolean = false,
    val snackbarMessage: String? = null
)

data class LocalServerUiState(
    val isConnected: Boolean = false,
    val isSseStreaming: Boolean = false,
    val status: LocalServerStatus? = null,
    val liveLogs: List<String> = emptyList(),
    val steps: List<ServerStepDetail> = emptyList(),
    val directoryListing: ServerDirectoryListing? = null,
    val openedFile: ServerFileContent? = null,
    val currentDirInput: String = "",
    val resetServerContext: Boolean = false,
    val isBusy: Boolean = false,
    val lastError: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val repository: FouadRepository
) : ViewModel() {

    private val searchQueryFlow = MutableStateFlow("")
    private val composerTextFlow = MutableStateFlow("")
    private val isSendingFlow = MutableStateFlow(false)
    private val activeTryingModelFlow = MutableStateFlow<String?>(null)
    private val isTestingKeysFlow = MutableStateFlow(false)
    private val isRefreshingModelsFlow = MutableStateFlow(false)
    private val snackbarMessageFlow = MutableStateFlow<String?>(null)

    private val _serverState = MutableStateFlow(LocalServerUiState())
    val serverState: StateFlow<LocalServerUiState> = _serverState.asStateFlow()

    private var sendJob: Job? = null
    private var sseJob: Job? = null
    private var lastSseId = 0

    private val settingsFlow = repository.observeSettings()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = AppSettingsEntity(
                id = 1,
                selectedModelId = "gemini-3.8-flash",
                defaultSystemPrompt = FouadRepository.DEFAULT_SYSTEM_PROMPT
            )
        )

    private val activeConversationFlow = settingsFlow.flatMapLatest { settings ->
        val id = settings.activeConversationId
        if (id == null) flowOf(null) else repository.observeConversation(id)
    }

    private val messagesFlow = settingsFlow.flatMapLatest { settings ->
        val id = settings.activeConversationId
        if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
    }

    private val conversationsFlow = searchQueryFlow.flatMapLatest { q ->
        repository.observeConversations(q)
    }

    val chatState: StateFlow<ChatUiState> = combine(
        conversationsFlow,
        activeConversationFlow,
        messagesFlow,
        repository.observeModels(),
        repository.observeProviders(),
        settingsFlow,
        searchQueryFlow,
        composerTextFlow,
        isSendingFlow,
        activeTryingModelFlow,
        isTestingKeysFlow,
        isRefreshingModelsFlow,
        snackbarMessageFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        ChatUiState(
            conversations = values[0] as List<ConversationEntity>,
            activeConversation = values[1] as ConversationEntity?,
            messages = values[2] as List<MessageEntity>,
            models = values[3] as List<AiModelEntity>,
            providers = values[4] as List<ProviderConfigEntity>,
            settings = values[5] as AppSettingsEntity,
            searchQuery = values[6] as String,
            composerText = values[7] as String,
            isSending = values[8] as Boolean,
            activeTryingModel = values[9] as String?,
            isTestingKeys = values[10] as Boolean,
            isRefreshingModels = values[11] as Boolean,
            snackbarMessage = values[12] as String?
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ChatUiState()
    )

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
            // Silently refresh dynamic models from Groq & Kilo on startup
            runCatching { repository.refreshDynamicModels() }
        }
    }

    fun updateComposerText(text: String) {
        composerTextFlow.value = text
    }

    fun updateSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun clearSnackbar() {
        snackbarMessageFlow.value = null
    }

    fun startNewChat() {
        viewModelScope.launch {
            repository.selectConversation(null)
        }
    }

    fun selectConversation(conversationId: Long) {
        viewModelScope.launch {
            repository.selectConversation(conversationId)
        }
    }

    fun togglePinConversation(conversationId: Long, currentlyPinned: Boolean) {
        viewModelScope.launch {
            repository.togglePinConversation(conversationId, !currentlyPinned)
        }
    }

    fun renameConversation(conversationId: Long, newTitle: String) {
        viewModelScope.launch {
            repository.renameConversation(conversationId, newTitle)
        }
    }

    fun deleteConversation(conversationId: Long) {
        viewModelScope.launch {
            repository.deleteConversation(conversationId)
            snackbarMessageFlow.value = "تم حذف المحادثة"
        }
    }

    fun selectModel(modelId: String) {
        viewModelScope.launch {
            repository.setSelectedModel(modelId, chatState.value.activeConversation?.id)
        }
    }

    fun toggleModelPinned(pinned: Boolean) {
        viewModelScope.launch {
            repository.setModelPinned(pinned)
            snackbarMessageFlow.value = if (pinned) {
                "تم تثبيت النموذج المختار دون تبديل تلقائي"
            } else {
                "تم تفعيل التبديل التلقائي بين المزودين"
            }
        }
    }

    fun sendMessage() {
        val text = composerTextFlow.value.trim()
        if (text.isEmpty() || isSendingFlow.value) return
        val current = chatState.value

        if (current.settings.localServerEnabled) {
            sendTaskToLocalServer(text, current.settings)
            return
        }

        composerTextFlow.value = ""
        isSendingFlow.value = true
        sendJob = viewModelScope.launch {
            try {
                val modelId = current.activeConversation?.preferredModelId
                    ?.takeIf { it.isNotBlank() }
                    ?: current.settings.selectedModelId

                val result = repository.sendDirectChatMessage(
                    existingConversationId = current.activeConversation?.id,
                    userText = text,
                    preferredModelId = modelId,
                    isPinned = current.settings.isModelPinned,
                    onTryingModel = { label -> activeTryingModelFlow.value = label }
                )

                result.onSuccess { outcome ->
                    if (outcome.fallbackOccurred) {
                        snackbarMessageFlow.value =
                            "تم التبديل تلقائياً إلى ${outcome.usedProviderName} (${outcome.usedModelId})"
                    }
                }.onFailure { err ->
                    snackbarMessageFlow.value = err.message?.lines()?.firstOrNull() ?: "تعذر إرسال الرسالة"
                }
            } finally {
                isSendingFlow.value = false
                activeTryingModelFlow.value = null
            }
        }
    }

    fun cancelGeneration() {
        sendJob?.cancel()
        sendJob = null
        isSendingFlow.value = false
        activeTryingModelFlow.value = null
        snackbarMessageFlow.value = "تم إيقاف الطلب"
    }

    fun getEffectiveApiKey(provider: ProviderConfigEntity): String =
        repository.getEffectiveApiKey(provider)

    fun saveProviderKey(providerId: String, customKey: String) {
        viewModelScope.launch {
            repository.updateProviderKey(providerId, customKey)
            snackbarMessageFlow.value = "تم حفظ مفتاح $providerId محلياً"
        }
    }

    fun testAllProviders() {
        if (isTestingKeysFlow.value) return
        isTestingKeysFlow.value = true
        viewModelScope.launch {
            try {
                repository.testAllProviderKeys()
                snackbarMessageFlow.value = "اكتمل اختبار جميع المفاتيح"
            } finally {
                isTestingKeysFlow.value = false
            }
        }
    }

    fun refreshDynamicModels() {
        if (isRefreshingModelsFlow.value) return
        isRefreshingModelsFlow.value = true
        viewModelScope.launch {
            try {
                val count = repository.refreshDynamicModels()
                snackbarMessageFlow.value = if (count > 0) {
                    "تم تحديث $count نموذجاً من Groq و Kilo"
                } else {
                    "تم التحقق من قائمة النماذج"
                }
            } finally {
                isRefreshingModelsFlow.value = false
            }
        }
    }

    fun saveAppSettings(
        temperature: Float,
        defaultSystemPrompt: String,
        localServerEnabled: Boolean,
        localServerUrl: String
    ) {
        viewModelScope.launch {
            repository.updateSettings(
                temperature = temperature,
                defaultSystemPrompt = defaultSystemPrompt,
                localServerEnabled = localServerEnabled,
                localServerUrl = localServerUrl
            )
            snackbarMessageFlow.value = "تم حفظ الإعدادات في SQLite"
        }
    }

    fun toggleLocalServerMode(enabled: Boolean) {
        val current = chatState.value.settings
        viewModelScope.launch {
            repository.updateSettings(
                temperature = current.temperature,
                defaultSystemPrompt = current.defaultSystemPrompt,
                localServerEnabled = enabled,
                localServerUrl = current.localServerUrl
            )
            if (enabled) {
                refreshServerStatus()
            }
        }
    }

    // --- Local Server Hub ---

    private fun sendTaskToLocalServer(taskText: String, settings: AppSettingsEntity) {
        composerTextFlow.value = ""
        isSendingFlow.value = true
        viewModelScope.launch {
            try {
                val convId = chatState.value.activeConversation?.id ?: repository.createNewConversation(
                    title = "خادم محلي: ${taskText.take(30)}"
                )
                repository.recordMessage(convId, role = "user", content = taskText)
                repository.startServerTask(
                    url = settings.localServerUrl,
                    task = taskText,
                    modelId = settings.selectedModelId,
                    reset = _serverState.value.resetServerContext
                ).onSuccess {
                    _serverState.update { it.copy(resetServerContext = false, lastError = null) }
                    snackbarMessageFlow.value = "تم إرسال المهمة للخادم المحلي"
                    startSseStream()
                    refreshServerStatus()
                }.onFailure { err ->
                    val errMsg = "تعذر الاتصال بالخادم المحلي: ${err.message}"
                    repository.recordMessage(convId, role = "error", content = errMsg, isError = true)
                    snackbarMessageFlow.value = errMsg
                }
            } finally {
                isSendingFlow.value = false
            }
        }
    }

    fun refreshServerStatus() {
        val url = chatState.value.settings.localServerUrl
        viewModelScope.launch {
            _serverState.update { it.copy(isBusy = true) }
            val statusRes = repository.fetchServerStatus(url)
            val stepsRes = repository.fetchServerSteps(url)
            statusRes.onSuccess { st ->
                _serverState.update {
                    it.copy(
                        isConnected = true,
                        status = st,
                        liveLogs = st.logs,
                        steps = stepsRes.getOrDefault(it.steps),
                        isBusy = false,
                        lastError = null
                    )
                }
            }.onFailure { err ->
                _serverState.update {
                    it.copy(
                        isConnected = false,
                        isBusy = false,
                        lastError = err.message ?: "الخادم المحلي غير متاح"
                    )
                }
            }
        }
    }

    fun startSseStream() {
        if (sseJob?.isActive == true) return
        val url = chatState.value.settings.localServerUrl
        sseJob = viewModelScope.launch {
            _serverState.update { it.copy(isSseStreaming = true) }
            try {
                repository.observeServerSseEvents(url, lastSseId).collect { event ->
                    if (event.id > lastSseId) lastSseId = event.id
                    if (event.type == "chat" && event.text.isNotBlank()) {
                        val activeId = chatState.value.activeConversation?.id
                        if (activeId != null && event.role != "user") {
                            repository.recordMessage(
                                conversationId = activeId,
                                role = if (event.role == "observation") "observation" else "assistant",
                                content = event.text,
                                providerName = "الخادم المحلي"
                            )
                        }
                    }
                    if (event.text.isNotBlank()) {
                        _serverState.update { state ->
                            val updatedLogs = (state.liveLogs + event.text).takeLast(400)
                            state.copy(isConnected = true, liveLogs = updatedLogs)
                        }
                    }
                }
            } catch (_: Exception) {
                // Stream closed or unreachable
            } finally {
                _serverState.update { it.copy(isSseStreaming = false) }
            }
        }
    }

    fun stopSseStream() {
        sseJob?.cancel()
        sseJob = null
        _serverState.update { it.copy(isSseStreaming = false) }
    }

    fun setResetServerContext(reset: Boolean) {
        _serverState.update { it.copy(resetServerContext = reset) }
    }

    fun updateCurrentDirInput(dir: String) {
        _serverState.update { it.copy(currentDirInput = dir) }
    }

    fun executeServerCommand(action: String) {
        val url = chatState.value.settings.localServerUrl
        viewModelScope.launch {
            val res = when (action) {
                "stop" -> repository.stopServerTask(url)
                "pause" -> repository.pauseServerTask(url)
                "resume" -> repository.resumeServerTask(url)
                "clear" -> repository.clearServerMemory(url)
                "test" -> repository.testServerKeys(url)
                else -> Result.failure(IllegalArgumentException("Unknown"))
            }
            res.onSuccess {
                delay(300)
                refreshServerStatus()
            }.onFailure { err ->
                snackbarMessageFlow.value = err.message ?: "فشل تنفيذ الأمر"
            }
        }
    }

    fun loadServerDirectory(dir: String) {
        val url = chatState.value.settings.localServerUrl
        viewModelScope.launch {
            _serverState.update { it.copy(isBusy = true) }
            repository.listServerFiles(url, dir).onSuccess { listing ->
                _serverState.update {
                    it.copy(
                        isConnected = true,
                        directoryListing = listing,
                        currentDirInput = listing.cwd,
                        isBusy = false,
                        lastError = null
                    )
                }
            }.onFailure { err ->
                _serverState.update {
                    it.copy(isBusy = false, lastError = err.message ?: "تعذر جلب الملفات")
                }
            }
        }
    }

    fun readServerFile(path: String) {
        val url = chatState.value.settings.localServerUrl
        viewModelScope.launch {
            _serverState.update { it.copy(isBusy = true) }
            repository.readServerFile(url, path).onSuccess { file ->
                _serverState.update {
                    it.copy(openedFile = file, isBusy = false, lastError = null)
                }
            }.onFailure { err ->
                _serverState.update {
                    it.copy(isBusy = false, lastError = err.message ?: "تعذر قراءة الملف")
                }
            }
        }
    }

    fun injectOpenedFileToChat() {
        val file = _serverState.value.openedFile ?: return
        val existing = composerTextFlow.value
        val snippet = "اقرأ وحلل الملف: ${file.path}"
        composerTextFlow.value = if (existing.isBlank()) snippet else "$existing\n$snippet"
        snackbarMessageFlow.value = "تمت إضافة مسار الملف إلى مربع المحادثة"
    }

    class Factory(private val repository: FouadRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository) as T
        }
    }
}
