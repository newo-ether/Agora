#include <jni.h>
#include <algorithm>
#include <chrono>
#include <string>
#include <vector>
#include <cstring>
#include <cstdint>
#include <cstdio>
#include <unistd.h>
#include "llama.h"
#include "chat.h"
#include "sampling.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include "jni_utf8.h"
#include "llama_chat_callbacks.h"
#include "llama_chat_generation.h"
#include "llama_chat_handle.h"
#include "llama_chat_log.h"
#include "llama_chat_parser.h"
#include "llama_chat_template.h"

using agora::chat::ChatHandle;
using agora::chat::NativeChatCallbacks;
using agora::chat::NativeChatParser;
using agora::chat::TemplateSamplingMetadata;
using agora::chat::CALLBACK_TOKEN_BATCH;
using agora::chat::CALLBACK_BYTE_BATCH;
using agora::chat::clear_text_cache;
using agora::chat::token_to_piece;
using agora::chat::init_chat_sampler;
using agora::chat::is_preserved_token;
using agora::chat::init_callbacks;
using agora::chat::read_template_metadata;
using agora::chat::report_error;
using agora::chat::report_done;
using agora::chat::utf8_complete_prefix_len;
using agora::jni::read_java_path;

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_newoether_agora_api_LlamaChatEngine_nativeChatLoadMmproj(
    JNIEnv * env, jclass /*clazz*/, jlong handle_ptr, jstring mmproj_path) {

    if (!handle_ptr) return JNI_FALSE;
    ChatHandle * handle = reinterpret_cast<ChatHandle *>(handle_ptr);
    if (!handle->model) return JNI_FALSE;

    std::string mmproj_str;
    if (!read_java_path(env, mmproj_path, mmproj_str)) return JNI_FALSE;

    mtmd_context_params params = mtmd_context_params_default();
    params.use_gpu = false;
    params.n_threads = 4;
    params.print_timings = false;

    // Try loading new mmproj first (don't free old one yet)
    mtmd_context * new_mtmd = mtmd_init_from_file(mmproj_str.c_str(), handle->model, params);

    if (!new_mtmd) {
        LOGE("Failed to load mmproj, keeping previous if any");
        return JNI_FALSE;
    }

    // Success: free old, install new
    if (handle->mtmd_ctx) {
        mtmd_free(handle->mtmd_ctx);
    }
    handle->mtmd_ctx = new_mtmd;

    LOGD("mmproj loaded successfully");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_newoether_agora_api_LlamaChatEngine_nativeChatUnloadMmproj(
    JNIEnv * /*env*/, jclass /*clazz*/, jlong handle_ptr) {

    if (!handle_ptr) return;
    ChatHandle * handle = reinterpret_cast<ChatHandle *>(handle_ptr);
    if (handle->mtmd_ctx) {
        mtmd_free(handle->mtmd_ctx);
        handle->mtmd_ctx = nullptr;
        LOGD("mmproj unloaded");
    }
}

JNIEXPORT jboolean JNICALL
Java_com_newoether_agora_api_LlamaChatEngine_nativeChatHasMmproj(
    JNIEnv * /*env*/, jclass /*clazz*/, jlong handle_ptr) {

    if (!handle_ptr) return JNI_FALSE;
    ChatHandle * handle = reinterpret_cast<ChatHandle *>(handle_ptr);
    return handle->mtmd_ctx != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_newoether_agora_api_LlamaChatEngine_nativeChatGenerateWithImages(
    JNIEnv * env, jclass /*clazz*/, jlong handle_ptr,
    jobject template_result, jobjectArray image_paths,
    jfloat temperature, jfloat top_p,
    jfloat frequency_penalty, jfloat presence_penalty, jint max_tokens,
    jobject callback) {

    NativeChatCallbacks callbacks;
    if (!init_callbacks(env, callback, callbacks)) return -1;
    if (!handle_ptr) {
        return report_error(env, callback, callbacks, "Invalid model handle", 0, 0);
    }
    ChatHandle * handle = reinterpret_cast<ChatHandle *>(handle_ptr);
    if (!handle->ctx || !handle->vocab) {
        return report_error(env, callback, callbacks, "Model is not loaded", 0, 0);
    }
    if (!handle->mtmd_ctx) {
        return report_error(
            env, callback, callbacks,
            "Vision projector not loaded. Add mmproj file in model settings.", 0, 0
        );
    }

    if (handle->cancelled.load(std::memory_order_relaxed)) {
        return report_done(env, callback, callbacks, "cancelled", 0, 0);
    }
    const auto request_started = std::chrono::steady_clock::now();

    TemplateSamplingMetadata metadata;
    if (!read_template_metadata(env, template_result, metadata)) {
        return report_error(env, callback, callbacks, "Unable to read chat template", 0, 0);
    }
    {
        std::lock_guard<std::mutex> guard(handle->parser_mutex);
        metadata.parser = handle->last_parser;
    }
    const std::string & prompt_text = metadata.prompt;
    if (prompt_text.empty()) {
        return report_error(env, callback, callbacks, "Prompt is empty", 0, 0);
    }

    const auto prefill_started = std::chrono::steady_clock::now();

    // --- Build bitmaps from image paths ---
    jint n_images = env->GetArrayLength(image_paths);
    std::vector<mtmd_bitmap *> bitmaps(n_images, nullptr);
    std::vector<std::string> image_path_storage(n_images);
    const mtmd_helper_init_opt init_opt = mtmd_helper_init_opt_default();

    for (jint i = 0; i < n_images; i++) {
        if (handle->cancelled.load(std::memory_order_relaxed)) {
            for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
            return report_done(env, callback, callbacks, "cancelled", 0, 0);
        }
        jstring jpath = (jstring)env->GetObjectArrayElement(image_paths, i);
        if (!jpath) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
            return report_error(
                env, callback, callbacks, "Unable to read image path.", 0, 0
            );
        }
        if (!read_java_path(env, jpath, image_path_storage[i])) {
            env->DeleteLocalRef(jpath);
            if (env->ExceptionCheck()) env->ExceptionClear();
            for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
            return report_error(
                env, callback, callbacks, "Unable to read image path.", 0, 0
            );
        }
        env->DeleteLocalRef(jpath);

        const mtmd_helper_bitmap_wrapper loaded = mtmd_helper_bitmap_init_from_file(
            handle->mtmd_ctx, image_path_storage[i].c_str(), false, init_opt
        );
        if (!loaded.bitmap) {
            LOGE("Failed to load image at index %d of %d", i, n_images);
            // Clean up already-loaded bitmaps
            for (jint j = 0; j < i; j++) {
                if (bitmaps[j]) mtmd_bitmap_free(bitmaps[j]);
            }
            return report_error(
                env, callback, callbacks, "Failed to load image for multimodal input.", 0, 0
            );
        }
        // Still-image input never produces a video context; free defensively if one appears.
        if (loaded.video_ctx) mtmd_helper_video_free(loaded.video_ctx);
        bitmaps[i] = loaded.bitmap;
    }

    // --- Tokenize prompt with image markers ---
    mtmd_input_text text_input;
    text_input.text         = prompt_text.c_str();
    text_input.add_special  = true;
    text_input.parse_special = true;

    std::vector<const mtmd_bitmap *> bitmap_ptrs;
    for (auto & b : bitmaps) bitmap_ptrs.push_back(b);

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    if (!chunks) {
        for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
        return report_error(
            env, callback, callbacks, "Unable to allocate multimodal prompt chunks.", 0, 0
        );
    }
    int32_t tok_ret = mtmd_tokenize(handle->mtmd_ctx, chunks, &text_input,
                                    bitmap_ptrs.data(), bitmap_ptrs.size());
    if (tok_ret != 0) {
        LOGE("mtmd_tokenize failed with code %d (images=%d)", tok_ret, n_images);
        for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
        mtmd_input_chunks_free(chunks);
        return report_error(
            env, callback, callbacks, "Failed to tokenize multimodal prompt.", 0, 0
        );
    }

    llama_pos n_past = 0;
    int32_t n_ctx = llama_n_ctx(handle->ctx);
    if (handle->cancelled.load(std::memory_order_relaxed)) {
        for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
        mtmd_input_chunks_free(chunks);
        return report_done(env, callback, callbacks, "cancelled", 0, 0);
    }
    // The 6th argument is the helper's BATCH size, not the context size: passing n_ctx made it
    // build batches larger than the context's n_batch, which llama_decode rejects.
    clear_text_cache(handle);
    int32_t eval_ret = mtmd_helper_eval_chunks(handle->mtmd_ctx, handle->ctx,
                                                chunks, n_past, 0,
                                                static_cast<int32_t>(llama_n_batch(handle->ctx)),
                                                true, &n_past);
    // Free bitmaps and chunks after evaluation
    for (auto & b : bitmaps) if (b) mtmd_bitmap_free(b);
    mtmd_input_chunks_free(chunks);

    if (handle->cancelled.load(std::memory_order_relaxed)) {
        clear_text_cache(handle);
        return report_done(
            env, callback, callbacks, "cancelled", static_cast<int32_t>(n_past), 0
        );
    }
    if (eval_ret != 0) {
        LOGE("mtmd_helper_eval_chunks failed with code %d", eval_ret);
        clear_text_cache(handle);
        return report_error(
            env, callback, callbacks, "Multimodal prefill failed.",
            static_cast<int32_t>(n_past), 0
        );
    }

    const auto prefill_finished = std::chrono::steady_clock::now();
    const auto prefill_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        prefill_finished - prefill_started
    ).count();
    LOGD("Multimodal prefill: input_tokens=%lld, images=%d, duration_ms=%lld",
         (long long)n_past, n_images, (long long)prefill_ms);

    // --- Generation loop (same as text-only path) ---
    std::string sampler_error;
    common_sampler * smpl = init_chat_sampler(
        handle, metadata, temperature, top_p,
        frequency_penalty, presence_penalty, sampler_error
    );
    if (!smpl) {
        const char * message = sampler_error.empty()
            ? "Unable to initialize chat sampler"
            : sampler_error.c_str();
        clear_text_cache(handle);
        return report_error(
            env, callback, callbacks, message, static_cast<int32_t>(n_past), 0
        );
    }

    const int32_t context_after_prefill =
        llama_memory_seq_pos_max(llama_get_memory(handle->ctx), 0) + 1;
    const int32_t remaining_context = std::max(0, n_ctx - context_after_prefill);
    const int32_t generation_limit = std::min(max_tokens, remaining_context);
    const bool context_limited = generation_limit < max_tokens;

    int32_t generated = 0;
    int32_t callback_tokens = 0;
    std::string utf8_pending;
    std::string callback_buffer;
    NativeChatParser parser(metadata, handle->vocab);
    const char * stop_reason = nullptr;
    std::string failure;
    bool consumer_closed = false;
    const auto decode_started = std::chrono::steady_clock::now();
    while (generated < generation_limit) {
        if (handle->cancelled.load(std::memory_order_relaxed)) {
            stop_reason = "cancelled";
            break;
        }

        int32_t n_ctx_used = llama_memory_seq_pos_max(llama_get_memory(handle->ctx), 0) + 1;
        if (n_ctx_used + 1 > n_ctx) {
            stop_reason = "context_full";
            break;
        }

        llama_token new_token_id = common_sampler_sample(smpl, handle->ctx, -1);
        common_sampler_accept(smpl, new_token_id, true);

        if (llama_vocab_is_eog(handle->vocab, new_token_id) &&
            !is_preserved_token(metadata, new_token_id)) {
            stop_reason = "eog";
            break;
        }

        std::string piece;
        if (!token_to_piece(handle->vocab, new_token_id, piece)) {
            failure = "Token conversion failed";
            break;
        }

        llama_batch single = llama_batch_get_one(&new_token_id, 1);
        if (llama_decode(handle->ctx, single) != 0) {
            failure = "Decode failed";
            break;
        }
        generated++;

        parser.pending.append(piece, new_token_id);
        utf8_pending.append(piece);
        const size_t complete_len = utf8_complete_prefix_len(utf8_pending);
        if (complete_len > 0) {
            callback_buffer.append(utf8_pending.data(), complete_len);
            utf8_pending.erase(0, complete_len);
        }
        callback_tokens++;
        while (!callback_buffer.empty() &&
               (callback_tokens >= CALLBACK_TOKEN_BATCH ||
                callback_buffer.size() >= CALLBACK_BYTE_BATCH)) {
            size_t emit_len = std::min(callback_buffer.size(), CALLBACK_BYTE_BATCH);
            while (emit_len < callback_buffer.size() && emit_len > 0 &&
                   (static_cast<unsigned char>(callback_buffer[emit_len]) & 0xC0) == 0x80) {
                emit_len--;
            }
            if (!parser.update(
                    env, callback, callbacks,
                    callback_buffer.data(), emit_len, true, failure
                )) {
                if (failure.empty()) failure = "Stream consumer closed";
                consumer_closed = true;
                break;
            }
            callback_buffer.erase(0, emit_len);
            callback_tokens = 0;
        }
        if (consumer_closed) break;
    }

    if (failure.empty() && !stop_reason) {
        stop_reason = context_limited ? "context_full" : "max_tokens";
    }
    if (!consumer_closed && !callback_buffer.empty()) {
        if (!parser.update(
                env, callback, callbacks,
                callback_buffer.data(), callback_buffer.size(), true, failure
            )) {
            if (failure.empty()) failure = "Stream consumer closed";
            consumer_closed = true;
        }
    }
    if (failure.empty() && !utf8_pending.empty()) {
        failure = "Generated incomplete UTF-8 output";
    }
    if (failure.empty() && !consumer_closed && stop_reason &&
        std::strcmp(stop_reason, "cancelled") != 0 &&
        !parser.finish(env, callback, callbacks, failure)) {
        if (failure.empty()) failure = "Stream consumer closed";
        consumer_closed = true;
    }
    const auto decode_finished = std::chrono::steady_clock::now();
    const auto decode_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        decode_finished - decode_started
    ).count();
    const auto request_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        decode_finished - request_started
    ).count();
    const double tokens_per_second = decode_ms > 0
        ? generated * 1000.0 / static_cast<double>(decode_ms)
        : 0.0;
    LOGD("Multimodal decode: output_tokens=%d, duration_ms=%lld, tokens_per_second=%.2f, terminal=%s",
         generated, (long long)decode_ms, tokens_per_second,
         failure.empty() ? stop_reason : "error");
    LOGD("Multimodal request: input_tokens=%lld, output_tokens=%d, total_ms=%lld",
         (long long)n_past, generated, (long long)request_ms);
    common_sampler_free(smpl);
    const int32_t input_tokens = static_cast<int32_t>(n_past);
    clear_text_cache(handle);
    if (!failure.empty()) {
        return report_error(
            env, callback, callbacks, failure.c_str(), input_tokens, generated
        );
    }
    return report_done(
        env, callback, callbacks, stop_reason, input_tokens, generated
    );
}

} // extern "C"
