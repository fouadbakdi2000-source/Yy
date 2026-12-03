package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAllConversations(): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT DISTINCT c.* FROM conversations c
        LEFT JOIN messages m ON c.id = m.conversationId
        WHERE c.title LIKE '%' || :query || '%' OR m.content LIKE '%' || :query || '%'
        ORDER BY c.isPinned DESC, c.updatedAt DESC
        """
    )
    fun searchConversations(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    fun observeConversationById(id: Long): Flow<ConversationEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversationById(id: Long)

    @Query("UPDATE conversations SET title = :title, estimatedTokens = :tokens, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateConversationMeta(id: Long, title: String, tokens: Int, updatedAt: Long)

    @Query("UPDATE conversations SET estimatedTokens = :tokens, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateConversationTokens(id: Long, tokens: Int, updatedAt: Long)

    @Query("UPDATE conversations SET isPinned = :isPinned WHERE id = :id")
    suspend fun updateConversationPinned(id: Long, isPinned: Boolean)

    @Query("UPDATE conversations SET preferredModelId = :modelId WHERE id = :id")
    suspend fun updateConversationModel(id: Long, modelId: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observeMessagesForConversation(conversationId: Long): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessagesForConversation(conversationId: Long): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessageById(id: Long)
}

@Dao
interface ProviderDao {
    @Query("SELECT * FROM provider_configs ORDER BY CASE id WHEN 'gemini' THEN 0 WHEN 'groq' THEN 1 ELSE 2 END")
    fun observeProviders(): Flow<List<ProviderConfigEntity>>

    @Query("SELECT * FROM provider_configs ORDER BY CASE id WHEN 'gemini' THEN 0 WHEN 'groq' THEN 1 ELSE 2 END")
    suspend fun getProviders(): List<ProviderConfigEntity>

    @Query("SELECT * FROM provider_configs WHERE id = :id LIMIT 1")
    suspend fun getProviderById(id: String): ProviderConfigEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreProviders(providers: List<ProviderConfigEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(provider: ProviderConfigEntity)

    @Query("UPDATE provider_configs SET customApiKey = :customKey WHERE id = :id")
    suspend fun updateCustomKey(id: String, customKey: String)

    @Query("UPDATE provider_configs SET lastTestStatus = :status, lastTestSuccess = :success, lastTestedAt = :testedAt WHERE id = :id")
    suspend fun updateTestResult(id: String, status: String, success: Boolean, testedAt: Long)
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM ai_models WHERE isEnabled = 1 ORDER BY sortOrder ASC, label ASC")
    fun observeModels(): Flow<List<AiModelEntity>>

    @Query("SELECT * FROM ai_models WHERE isEnabled = 1 ORDER BY sortOrder ASC, label ASC")
    suspend fun getModels(): List<AiModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModels(models: List<AiModelEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnoreModels(models: List<AiModelEntity>)

    @Query("DELETE FROM ai_models WHERE providerId = :providerId AND isDynamic = 1")
    suspend fun deleteDynamicModelsForProvider(providerId: String)
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    fun observeSettings(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    suspend fun getSettings(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: AppSettingsEntity)

    @Query("UPDATE app_settings SET activeConversationId = :conversationId WHERE id = 1")
    suspend fun updateActiveConversation(conversationId: Long?)

    @Query("UPDATE app_settings SET selectedModelId = :modelId WHERE id = 1")
    suspend fun updateSelectedModel(modelId: String)

    @Query("UPDATE app_settings SET isModelPinned = :pinned WHERE id = 1")
    suspend fun updateModelPinned(pinned: Boolean)
}
