// IFI — developer: @yfeeeee
// JNI-обёртка над llama.cpp. Основана на логике примера examples/llama.android
// (тег b12823), с изменениями: настраиваемые контекст и потоки, обмен текстом через
// байтовые массивы UTF-8, перехват исключений C++ (в т.ч. нехватка памяти),
// безопасное освобождение ресурсов.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <sstream>
#include <string>
#include <vector>
#include <unistd.h>

#include "common.h"
#include "chat.h"
#include "sampling.h"
#include "llama.h"

#define LOG_TAG "ifi-llm"
#define LOGi(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGw(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)
#define LOGe(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static void ifi_log_callback(enum ggml_log_level level, const char *text, void *) {
    int prio = ANDROID_LOG_INFO;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  prio = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_DEBUG: prio = ANDROID_LOG_DEBUG; break;
        default: break;
    }
    __android_log_write(prio, LOG_TAG, text);
}

constexpr int   BATCH_SIZE        = 512;
constexpr int   OVERFLOW_HEADROOM = 4;
constexpr float SAMPLER_TEMP      = 0.4f;
constexpr float REPEAT_PENALTY    = 1.1f;

static llama_model                * g_model    = nullptr;
static llama_context              * g_context  = nullptr;
static common_batch                 g_batch;
static common_chat_templates_ptr    g_chat_templates;
static common_sampler             * g_sampler  = nullptr;
static int                          g_n_ctx    = 2048;
static int                          g_error    = 0;   // 0 = нет ошибки

static std::vector<common_chat_msg> chat_msgs;
static llama_pos                    system_prompt_position = 0;
static llama_pos                    current_position       = 0;
static llama_pos                    stop_generation_position = 0;
static std::string                  cached_token_chars;
static std::ostringstream           assistant_ss;
static bool                         assistant_committed = true;

static std::string to_std_string(JNIEnv *env, jbyteArray arr) {
    if (!arr) return {};
    const jsize n = env->GetArrayLength(arr);
    std::string s((size_t) n, '\0');
    if (n > 0) env->GetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte *>(&s[0]));
    return s;
}

static jbyteArray to_byte_array(JNIEnv *env, const std::string &s) {
    jbyteArray arr = env->NewByteArray((jsize) s.size());
    if (arr && !s.empty()) {
        env->SetByteArrayRegion(arr, 0, (jsize) s.size(), reinterpret_cast<const jbyte *>(s.data()));
    }
    return arr;
}

static bool is_valid_utf8(const std::string &str) {
    const auto *bytes = reinterpret_cast<const unsigned char *>(str.data());
    const size_t len = str.size();
    size_t i = 0;
    while (i < len) {
        int num;
        if ((bytes[i] & 0x80) == 0x00) num = 1;
        else if ((bytes[i] & 0xE0) == 0xC0) num = 2;
        else if ((bytes[i] & 0xF0) == 0xE0) num = 3;
        else if ((bytes[i] & 0xF8) == 0xF0) num = 4;
        else return false;
        if (i + num > len) return false;
        for (int k = 1; k < num; ++k) {
            if ((bytes[i + k] & 0xC0) != 0x80) return false;
        }
        i += num;
    }
    return true;
}

static void reset_short_term_states() {
    stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
    assistant_committed = true;
    g_error = 0;
}

static void reset_long_term_states(bool clear_kv_cache = true) {
    chat_msgs.clear();
    system_prompt_position = 0;
    current_position = 0;
    if (clear_kv_cache && g_context) {
        llama_memory_clear(llama_get_memory(g_context), false);
    }
}

static void shift_context() {
    const int n_discard = (current_position - system_prompt_position) / 2;
    if (n_discard <= 0) return;
    LOGi("shift_context: discarding %d tokens", n_discard);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, system_prompt_position,
                        system_prompt_position + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, system_prompt_position + n_discard,
                         current_position, -n_discard);
    current_position -= n_discard;
}

static std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;
    auto formatted = common_chat_format_single(
            g_chat_templates.get(), chat_msgs, new_msg, role == "user", /* use_jinja */ false);
    chat_msgs.push_back(new_msg);
    return formatted;
}

static int decode_tokens_in_batches(const llama_tokens &tokens, llama_pos start_pos,
                                    bool compute_last_logit) {
    for (int i = 0; i < (int) tokens.size(); i += BATCH_SIZE) {
        const int cur = std::min((int) tokens.size() - i, BATCH_SIZE);
        g_batch.clear();
        for (int j = 0; j < cur; j++) {
            const bool want_logit = compute_last_logit && (i + j == (int) tokens.size() - 1);
            g_batch.add(tokens[i + j], start_pos + i + j, 0, want_logit);
        }
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            LOGe("llama_process(decode) failed");
            return 1;
        }
    }
    return 0;
}

static void free_all() {
    if (g_sampler) { common_sampler_free(g_sampler); g_sampler = nullptr; }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context) { llama_free(g_context); g_context = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    chat_msgs.clear();
    system_prompt_position = current_position = stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
}

extern "C" {

JNIEXPORT void JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeInit(JNIEnv *env, jobject, jbyteArray nativeLibDir) {
    llama_log_set(ifi_log_callback, nullptr);
    const std::string dir = to_std_string(env, nativeLibDir);
    LOGi("Loading backends from %s", dir.c_str());
    ggml_backend_load_all_from_path(dir.c_str());
    llama_backend_init();
}

// 0 = успех, 1 = ошибка загрузки, 2 = исключение (вероятно, нехватка памяти)
JNIEXPORT jint JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeLoad(JNIEnv *env, jobject, jbyteArray modelPath) {
    try {
        free_all();
        const std::string path = to_std_string(env, modelPath);
        llama_model_params params = llama_model_default_params();
        g_model = llama_model_load_from_file(path.c_str(), params);
        return g_model ? 0 : 1;
    } catch (const std::exception &e) {
        LOGe("nativeLoad exception: %s", e.what());
        free_all();
        return 2;
    } catch (...) {
        free_all();
        return 2;
    }
}

JNIEXPORT jint JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativePrepare(JNIEnv *, jobject, jint nCtx, jint nThreads) {
    try {
        if (!g_model) return 1;
        g_n_ctx = std::max(256, (int) nCtx);
        const int threads = std::max(1, (int) nThreads);
        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = g_n_ctx;
        cp.n_batch = BATCH_SIZE;
        cp.n_ubatch = BATCH_SIZE;
        cp.n_threads = threads;
        cp.n_threads_batch = threads;
        g_context = llama_init_from_model(g_model, cp);
        if (!g_context) return 1;

        g_batch = common_batch(g_context);
        g_chat_templates = common_chat_templates_init(g_model, "");
        common_params_sampling sp;
        sp.temp = SAMPLER_TEMP;
        sp.penalty_repeat = REPEAT_PENALTY;
        g_sampler = common_sampler_init(g_model, sp);
        if (!g_sampler) return 1;
        return 0;
    } catch (...) {
        LOGe("nativePrepare exception");
        return 2;
    }
}

JNIEXPORT jbyteArray JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeSystemInfo(JNIEnv *env, jobject) {
    return to_byte_array(env, llama_print_system_info());
}

JNIEXPORT jint JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeProcessSystemPrompt(JNIEnv *env, jobject,
                                                                 jbyteArray jprompt) {
    try {
        if (!g_context) return 1;
        reset_long_term_states();
        reset_short_term_states();

        const std::string prompt = to_std_string(env, jprompt);
        std::string formatted = prompt;
        const bool has_template = common_chat_templates_was_explicit(g_chat_templates.get());
        if (has_template) formatted = chat_add_and_format("system", prompt);

        const auto tokens = common_tokenize(g_context, formatted, has_template, has_template);
        if ((int) tokens.size() > g_n_ctx / 2) {
            LOGe("system prompt too long: %d tokens", (int) tokens.size());
            return 1;
        }
        if (decode_tokens_in_batches(tokens, 0, false)) return 2;
        system_prompt_position = current_position = (int) tokens.size();
        return 0;
    } catch (...) {
        LOGe("processSystemPrompt exception");
        return 2;
    }
}

// 0 = ок, 2 = ошибка декодирования, 3 = запрос не помещается в контекст
JNIEXPORT jint JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeProcessUserPrompt(JNIEnv *env, jobject,
                                                               jbyteArray jprompt, jint nPredict) {
    try {
        if (!g_context) return 1;
        reset_short_term_states();

        const std::string prompt = to_std_string(env, jprompt);
        std::string formatted = prompt;
        const bool has_template = common_chat_templates_was_explicit(g_chat_templates.get());
        if (has_template) formatted = chat_add_and_format("user", prompt);

        auto tokens = common_tokenize(g_context, formatted, has_template, has_template);
        const int n_user = (int) tokens.size();

        // Освобождаем место сдвигом контекста, если нужно
        while (current_position + n_user + 8 >= g_n_ctx - OVERFLOW_HEADROOM &&
               current_position - system_prompt_position > 1) {
            shift_context();
        }
        if (current_position + n_user + 8 >= g_n_ctx - OVERFLOW_HEADROOM) {
            LOGe("user prompt does not fit: %d tokens", n_user);
            return 3;
        }

        assistant_committed = false;
        if (decode_tokens_in_batches(tokens, current_position, true)) {
            g_error = 2;
            return 2;
        }
        current_position += n_user;
        stop_generation_position = current_position + (int) nPredict;
        return 0;
    } catch (...) {
        LOGe("processUserPrompt exception");
        g_error = 2;
        return 2;
    }
}

static void commit_assistant() {
    if (!assistant_committed && g_chat_templates) {
        chat_add_and_format("assistant", assistant_ss.str());
    }
    assistant_committed = true;
}

// null = конец генерации (проверьте nativeLastError), пустой массив = неполный символ UTF-8
JNIEXPORT jbyteArray JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeGenerateNextToken(JNIEnv *env, jobject) {
    try {
        if (!g_context || !g_model) return nullptr;
        if (current_position >= g_n_ctx - OVERFLOW_HEADROOM) shift_context();
        if (current_position >= stop_generation_position) return nullptr;

        const llama_token id = common_sampler_sample(g_sampler, g_context, -1);
        common_sampler_accept(g_sampler, id, true);

        g_batch.clear();
        g_batch.add(id, current_position, 0, true);
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            LOGe("decode failed for generated token");
            g_error = 2;
            return nullptr;
        }
        current_position++;

        if (llama_vocab_is_eog(llama_model_get_vocab(g_model), id)) {
            commit_assistant();
            return nullptr;
        }

        cached_token_chars += common_token_to_piece(g_context, id);
        if (is_valid_utf8(cached_token_chars)) {
            jbyteArray out = to_byte_array(env, cached_token_chars);
            assistant_ss << cached_token_chars;
            cached_token_chars.clear();
            return out;
        }
        return env->NewByteArray(0);
    } catch (...) {
        LOGe("generateNextToken exception");
        g_error = 2;
        return nullptr;
    }
}

JNIEXPORT jint JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeLastError(JNIEnv *, jobject) {
    return g_error;
}

// Фиксирует (возможно, оборванную) реплику ассистента в истории шаблона чата.
JNIEXPORT void JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeCommitAssistant(JNIEnv *, jobject) {
    try { commit_assistant(); } catch (...) {}
}

JNIEXPORT void JNICALL
Java_dev_yfeeeee_ifi_llm_NativeBridge_nativeUnload(JNIEnv *, jobject) {
    try { free_all(); } catch (...) {}
}

} // extern "C"
