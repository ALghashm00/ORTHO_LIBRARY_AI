package com.ortho.library.ai.model

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/** Minimal, blocking text interface so the evidence verifier can be tested without a real model. */
interface TextGenerator {
    fun generate(system: String, user: String, grammar: String, maxTokens: Int): String
}

/** Sampling parameters for generation */
data class SamplingParams(
    val temperature: Float = 0.1f,
    val topP: Float = 0.9f,
    val topK: Int = 20,
)

/** Thin JNI wrapper around the locally built llama.cpp. The model file never leaves the app. */
class LlamaEngine private constructor(
    private val handle: Long,
    private val nCtx: Int,
) : TextGenerator, AutoCloseable {

    @Volatile
    private var closed = false

    @Synchronized
    override fun generate(system: String, user: String, grammar: String, maxTokens: Int): String {
        check(!closed) { "Model already released" }
        return try {
            nativeGenerate(handle, system, user, grammar, maxTokens.coerceAtMost(nCtx / 2))
        } catch (e: OutOfMemoryError) {
            // Attempt recovery: free native memory and re-throw with context
            close()
            throw OutOfMemoryError("Model generation OOM (nCtx=$nCtx). Try a smaller model or reduce nCtx.").apply { initCause(e) }
        }
    }

    /** Generate with custom sampling parameters */
    @Synchronized
    fun generate(
        system: String,
        user: String,
        grammar: String,
        maxTokens: Int,
        params: SamplingParams,
    ): String {
        check(!closed) { "Model already released" }
        return try {
            nativeGenerate(handle, system, user, grammar, maxTokens.coerceAtMost(nCtx / 2), params.temperature, params.topP, params.topK)
        } catch (e: OutOfMemoryError) {
            close()
            throw OutOfMemoryError("Model generation OOM (nCtx=$nCtx). Try a smaller model or reduce nCtx.").apply { initCause(e) }
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        nativeFree(handle)
        closed = true
    }

    companion object {
        init {
            System.loadLibrary("ortho_llama_jni")
        }

        @JvmStatic
        private external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Long

        @JvmStatic
        private external fun nativeFree(handle: Long)

        /**
         * Load a GGUF model with memory safety checks.
         *
         * @param context Android context for memory info
         * @param path Path to GGUF file
         * @param nCtx Context window size (default 4096)
         * @param nThreads Thread count (default: CPU cores, clamped 1-4)
         * @throws IllegalStateException if insufficient memory or model fails to load
         * @throws OutOfMemoryError if device memory is too low for the requested context
         */
        fun load(
            context: Context,
            path: String,
            nCtx: Int = 4096,
            nThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
        ): LlamaEngine {
            // Check available memory before loading
            checkMemoryAvailable(context, path, nCtx)

            val handle = nativeLoad(path, nCtx, nThreads)
            if (handle == 0L) {
                throw IllegalStateException("Could not open GGUF model at $path")
            }
            return LlamaEngine(handle, nCtx)
        }

        /**
         * Estimates memory required for a model with given context size.
         * Rough heuristic: model weights (file size) + KV cache (nCtx * layers * 2 * 4 bytes) + overhead.
         */
        private fun estimateRequiredMemory(modelPath: String, nCtx: Int): Long {
            val fileSize = java.io.File(modelPath).length()
            // KV cache estimate: nCtx * 32 layers * 2 (k+v) * 4 bytes (fp32) ~ nCtx * 256 KB per layer
            // For typical 1.7B model with 24 layers: nCtx * 24 * 2 * 4KB ≈ nCtx * 192 KB
            // Conservative estimate: fileSize + nCtx * 256 KB + 512 MB overhead
            val kvCacheEstimate = nCtx.toLong() * 256L * 1024L
            val overhead = 512L * 1024L * 1024L // 512 MB
            return fileSize + kvCacheEstimate + overhead
        }

        private fun checkMemoryAvailable(context: Context, modelPath: String, nCtx: Int) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)

            val estimated = estimateRequiredMemory(modelPath, nCtx)

            // Require at least 1.5x estimated memory available
            val required = (estimated * 1.5).toLong()
            if (memInfo.availMem < required) {
                val availMB = memInfo.availMem / (1024 * 1024)
                val requiredMB = required / (1024 * 1024)
                throw OutOfMemoryError(
                    "Insufficient memory to load model: ${availMB} MB available, ~${requiredMB} MB required " +
                    "(nCtx=$nCtx). Close other apps or use a smaller model."
                )
            }

            // Also check low memory threshold
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val threshold = am.memoryClass * 1024L * 1024L // memoryClass is in MB
                if (memInfo.availMem < threshold * 0.3) {
                    throw OutOfMemoryError(
                        "Device memory critically low (${memInfo.availMem / (1024*1024)} MB available). " +
                        "Cannot safely load LLM."
                    )
                }
            }
        }
    }

    private external fun nativeGenerate(
        handle: Long,
        system: String,
        user: String,
        grammar: String,
        maxTokens: Int,
    ): String

    private external fun nativeGenerate(
        handle: Long,
        system: String,
        user: String,
        grammar: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
    ): String
}
