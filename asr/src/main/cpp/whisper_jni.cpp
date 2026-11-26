// Narrow JNI bridge to the pinned whisper.cpp. Never logs audio or transcribed text.
#include <jni.h>
#include <string>
#include <cstdlib>
#include "whisper.h"
#include "whisper_decode.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_app_securekeyboard_asr_WhisperBridge_nativeInit(JNIEnv *env, jobject, jstring path) {
    // ggml can fork()/exec a debugger to print a backtrace when it aborts; never allow that.
    setenv("GGML_NO_BACKTRACE", "1", 1);
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false; // CPU only: deterministic, no vendor driver code in the privacy surface
    whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT jstring JNICALL
Java_app_securekeyboard_asr_WhisperBridge_nativeTranscribe(JNIEnv *env, jobject, jlong handle,
                                                           jfloatArray pcm, jstring lang,
                                                           jint threads, jstring prompt) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (ctx == nullptr) return env->NewStringUTF("");

    const jsize n = env->GetArrayLength(pcm);
    if (n <= 0) return env->NewStringUTF("");
    jfloat *samples = env->GetFloatArrayElements(pcm, nullptr);
    if (samples == nullptr) return env->NewStringUTF("");
    const char *language = env->GetStringUTFChars(lang, nullptr);
    const char *promptChars = prompt != nullptr ? env->GetStringUTFChars(prompt, nullptr) : nullptr;
    const std::string out = sk_whisper_transcribe(ctx, samples, (int) n, language, (int) threads, promptChars);
    if (promptChars != nullptr) env->ReleaseStringUTFChars(prompt, promptChars);
    env->ReleaseStringUTFChars(lang, language);
    env->ReleaseFloatArrayElements(pcm, samples, JNI_ABORT);
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT void JNICALL
Java_app_securekeyboard_asr_WhisperBridge_nativeFree(JNIEnv *, jobject, jlong handle) {
    if (handle != 0) whisper_free(reinterpret_cast<whisper_context *>(handle));
}

} // extern "C"
