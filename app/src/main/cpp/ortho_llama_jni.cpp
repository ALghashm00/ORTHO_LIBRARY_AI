#include <jni.h>

#include <android/log.h>

#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

namespace {

constexpr const char * kTag = "OrthoLlamaJni";

struct Session {
    llama_model * model;
    llama_context * ctx;
    const llama_vocab * vocab;
    int32_t n_ctx;
};

std::string jstringToStd(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars == nullptr ? std::string() : std::string(chars);
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return result;
}

void throwIllegalState(JNIEnv * env, const char * message) {
    jclass clazz = env->FindClass("java/lang/IllegalStateException");
    if (clazz != nullptr) {
        env->ThrowNew(clazz, message);
        env->DeleteLocalRef(clazz);
    }
}

void batchSetTokens(llama_batch_ext * batch, const llama_token * tokens, int32_t count, llama_pos pos0) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; ++i) {
        const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos pos = pos0 + i;
        llama_batch_ext_set_pos(batch, idx, &pos);
    }
    if (count > 0) {
        llama_batch_ext_set_output_logits(batch, count - 1, true);
    }
}

std::string applyChatTemplate(const Session * session, const std::string & system, const std::string & user) {
    const char * tmpl = llama_model_chat_template(session->model, nullptr);
    if (tmpl == nullptr) {
        return system + "\n\n" + user + "\n";
    }

    llama_chat_message messages[2] = {
        {"system", system.c_str()},
        {"user", user.c_str()},
    };

    std::vector<char> buffer(static_cast<size_t>(system.size() + user.size() + 4096));
    int32_t length = llama_chat_apply_template(tmpl, messages, 2, true, buffer.data(), static_cast<int32_t>(buffer.size()));
    if (length < 0) {
        return system + "\n\n" + user + "\n";
    }
    if (length > static_cast<int32_t>(buffer.size())) {
        buffer.resize(static_cast<size_t>(length) + 16);
        length = llama_chat_apply_template(tmpl, messages, 2, true, buffer.data(), static_cast<int32_t>(buffer.size()));
        if (length < 0) {
            return system + "\n\n" + user + "\n";
        }
    }
    return std::string(buffer.data(), static_cast<size_t>(length));
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_ortho_library_ai_model_LlamaEngine_nativeLoad(
        JNIEnv * env,
        jclass,
        jstring jPath,
        jint nCtx,
        jint nThreads) {
    static bool backendReady = false;
    if (!backendReady) {
        llama_backend_init();
        backendReady = true;
    }

    const std::string path = jstringToStd(env, jPath);
    if (path.empty()) {
        throwIllegalState(env, "Model path is empty");
        return 0;
    }

    llama_model_params modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;

    llama_model * model = llama_model_load_from_file(path.c_str(), modelParams);
    if (model == nullptr) {
        throwIllegalState(env, "Cannot load GGUF model");
        return 0;
    }

    llama_context_params contextParams = llama_context_default_params();
    contextParams.n_ctx = nCtx;
    contextParams.n_batch = nCtx;
    contextParams.n_threads = nThreads;
    contextParams.n_threads_batch = nThreads;

    llama_context * ctx = llama_init_from_model(model, contextParams);
    if (ctx == nullptr) {
        llama_model_free(model);
        throwIllegalState(env, "Cannot create llama context");
        return 0;
    }

    auto * session = new Session{model, ctx, llama_model_get_vocab(model), nCtx};
    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ortho_library_ai_model_LlamaEngine_nativeGenerate(
        JNIEnv * env,
        jobject,
        jlong handle,
        jstring jSystem,
        jstring jUser,
        jstring jGrammar,
        jint maxTokens) {
    // Default parameters - delegate to the full version
    return Java_com_ortho_library_ai_model_LlamaEngine_nativeGenerateWithParams(
        env, nullptr, handle, jSystem, jUser, jGrammar, maxTokens,
        0.1f, 0.9f, 20
    );
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ortho_library_ai_model_LlamaEngine_nativeGenerateWithParams(
        JNIEnv * env,
        jobject,
        jlong handle,
        jstring jSystem,
        jstring jUser,
        jstring jGrammar,
        jint maxTokens,
        jfloat temperature,
        jfloat topP,
        jint topK) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr) {
        throwIllegalState(env, "Model is not loaded");
        return nullptr;
    }
    if (maxTokens <= 0) {
        throwIllegalState(env, "maxTokens must be positive");
        return nullptr;
    }

    // Each answer attempt starts from a clean KV cache. Otherwise a retry after a long
    // generation reuses stale positions and can produce no text at all.
    llama_memory_clear(llama_get_memory(session->ctx), true);

    const std::string system = jstringToStd(env, jSystem);
    const std::string user = jstringToStd(env, jUser);
    const std::string grammar = jstringToStd(env, jGrammar);
    const std::string prompt = applyChatTemplate(session, system, user);

    const int promptTokens = -llama_tokenize(
            session->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            nullptr, 0, true, true);
    if (promptTokens <= 0) {
        throwIllegalState(env, "Prompt tokenization failed");
        return nullptr;
    }
    if (promptTokens + maxTokens + 8 > session->n_ctx) {
        throwIllegalState(env, "Context window too small for this evidence pack");
        return nullptr;
    }

    std::vector<llama_token> tokens(static_cast<size_t>(promptTokens));
    if (llama_tokenize(
            session->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            tokens.data(), static_cast<int32_t>(tokens.size()), true, true) < 0) {
        throwIllegalState(env, "Prompt tokenization failed");
        return nullptr;
    }

    llama_sampler_chain_params samplerParams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(samplerParams);
    if (sampler == nullptr) {
        throwIllegalState(env, "Cannot create sampler");
        return nullptr;
    }

    if (!grammar.empty()) {
        llama_sampler * grammarSampler = llama_sampler_init_grammar(session->vocab, grammar.c_str(), "root");
        if (grammarSampler == nullptr) {
            llama_sampler_free(sampler);
            throwIllegalState(env, "Invalid evidence grammar");
            return nullptr;
        }
        llama_sampler_chain_add(sampler, grammarSampler);
    }

    // Use custom sampling parameters
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(topK));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(topP, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(1234U));

    llama_batch_ext * batch = llama_batch_ext_init(session->ctx);
    if (batch == nullptr) {
        llama_sampler_free(sampler);
        throwIllegalState(env, "Cannot create llama batch");
        return nullptr;
    }

    batchSetTokens(batch, tokens.data(), static_cast<int32_t>(tokens.size()), 0);

    std::string output;
    output.reserve(static_cast<size_t>(maxTokens) * 4);
    llama_pos pos = static_cast<llama_pos>(tokens.size());

    for (int produced = 0; produced < maxTokens; ++produced) {
        if (llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            break;
        }

        const llama_token next = llama_sampler_sample(sampler, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, next)) {
            break;
        }

        char piece[256];
        const int written = llama_token_to_piece(
                session->vocab, next, piece, sizeof(piece), 0, true);
        if (written <= 0) {
            break;
        }
        output.append(piece, static_cast<size_t>(written));

        batchSetTokens(batch, &next, 1, pos++);
    }

    llama_batch_ext_free(batch);
    llama_sampler_free(sampler);

    if (output.empty()) {
        throwIllegalState(env, "Model produced no text");
        return nullptr;
    }
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_ortho_library_ai_model_LlamaEngine_nativeFree(
        JNIEnv *,
        jclass,
        jlong handle) {
    auto * session = reinterpret_cast<Session *>(handle);
    if (session == nullptr) return;
    llama_free(session->ctx);
    llama_model_free(session->model);
    delete session;
}
