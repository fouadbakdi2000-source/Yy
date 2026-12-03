package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val systemPrompt: String,
    val preferredModelId: String,
    val isPinned: Boolean = false,
    val estimatedTokens: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["conversationId"])]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String, // "user", "assistant", "observation", "error"
    val content: String,
    val modelId: String? = null,
    val providerName: String? = null,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "provider_configs")
data class ProviderConfigEntity(
    @PrimaryKey val id: String, // "gemini", "groq", "kilo"
    val displayName: String,
    val baseUrl: String,
    val customApiKey: String = "",
    val lastTestStatus: String? = null,
    val lastTestSuccess: Boolean? = null,
    val lastTestedAt: Long? = null
)

@Entity(tableName = "ai_models")
data class AiModelEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val modelName: String,
    val label: String,
    val isDynamic: Boolean = false,
    val isEnabled: Boolean = true,
    val sortOrder: Int = 0
)

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val selectedModelId: String,
    val isModelPinned: Boolean = false,
    val temperature: Float = 0.2f,
    val defaultSystemPrompt: String,
    val localServerEnabled: Boolean = false,
    val localServerUrl: String = "http://127.0.0.1:5000",
    val activeConversationId: Long? = null
)
