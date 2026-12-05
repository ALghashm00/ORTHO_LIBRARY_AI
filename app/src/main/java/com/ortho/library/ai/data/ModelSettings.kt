package com.ortho.library.ai.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutations
import androidx.datastore.preferences.rxjava3.RxPreferenceDataStoreBuilder
import androidx.datastore.preferences.rxjava3.RxPreferenceDataStoreDelegate
import io.reactivex.rxjava3.core.BackpressureStrategy
import io.reactivex.rxjava3.core.Flowable
import kotlinx.coroutines.tasks.await

/**
 * Persistent model settings using DataStore.
 * Settings: nCtx, temperature, topP, topK
 */
class ModelSettings private constructor(
    private val dataStore: RxPreferenceDataStoreDelegate<Preferences>,
) {
    private val N_CTX_KEY = longPreferencesKey("n_ctx")
    private val TEMPERATURE_KEY = floatPreferencesKey("temperature")
    private val TOP_P_KEY = floatPreferencesKey("top_p")
    private val TOP_K_KEY = longPreferencesKey("top_k")

    companion object {
        const val DEFAULT_N_CTX = 4096L
        const val DEFAULT_TEMPERATURE = 0.1f
        const val DEFAULT_TOP_P = 0.9f
        const val DEFAULT_TOP_K = 20L

        @Volatile
        private var INSTANCE: ModelSettings? = null

        fun get(context: Context): ModelSettings =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: ModelSettings(
                    RxPreferenceDataStoreBuilder(context, "model_settings")
                        .build()
                ).also { INSTANCE = it }
            }
    }

    val nCtx: Flowable<Long> = dataStore.data
        .map { it[N_CTX_KEY] ?: DEFAULT_N_CTX }
        .toFlowable(BackpressureStrategy.LATEST)

    val temperature: Flowable<Float> = dataStore.data
        .map { it[TEMPERATURE_KEY] ?: DEFAULT_TEMPERATURE }
        .toFlowable(BackpressureStrategy.LATEST)

    val topP: Flowable<Float> = dataStore.data
        .map { it[TOP_P_KEY] ?: DEFAULT_TOP_P }
        .toFlowable(BackpressureStrategy.LATEST)

    val topK: Flowable<Long> = dataStore.data
        .map { it[TOP_K_KEY] ?: DEFAULT_TOP_K }
        .toFlowable(BackpressureStrategy.LATEST)

    /** Synchronous getters for immediate use */
    suspend fun getNContext(): Int = dataStore.data
        .firstElement()
        .map { it[N_CTX_KEY] ?: DEFAULT_N_CTX }
        .await()
        .toInt()

    suspend fun getTemperature(): Float = dataStore.data
        .firstElement()
        .map { it[TEMPERATURE_KEY] ?: DEFAULT_TEMPERATURE }
        .await()

    suspend fun getTopP(): Float = dataStore.data
        .firstElement()
        .map { it[TOP_P_KEY] ?: DEFAULT_TOP_P }
        .await()

    suspend fun getTopK(): Int = dataStore.data
        .firstElement()
        .map { it[TOP_K_KEY] ?: DEFAULT_TOP_K }
        .await()
        .toInt()

    suspend fun setNContext(value: Int) = dataStore.updateDataAsync { it.mutations { this[N_CTX_KEY] = value.toLong() } }.await()

    suspend fun setTemperature(value: Float) = dataStore.updateDataAsync { it.mutations { this[TEMPERATURE_KEY] = value } }.await()

    suspend fun setTopP(value: Float) = dataStore.updateDataAsync { it.mutations { this[TOP_P_KEY] = value } }.await()

    suspend fun setTopK(value: Int) = dataStore.updateDataAsync { it.mutations { this[TOP_K_KEY] = value.toLong() } }.await()

    data class Settings(
        val nCtx: Int = DEFAULT_N_CTX.toInt(),
        val temperature: Float = DEFAULT_TEMPERATURE,
        val topP: Float = DEFAULT_TOP_P,
        val topK: Int = DEFAULT_TOP_K.toInt(),
    )

    suspend fun getAll(): Settings = Settings(
        nCtx = getNContext(),
        temperature = getTemperature(),
        topP = getTopP(),
        topK = getTopK(),
    )
}