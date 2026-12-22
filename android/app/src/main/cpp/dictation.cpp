#include <jni.h>
#include <transcribe.h>
#include <atomic>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

namespace {
struct Session {
    transcribe_session *engine = nullptr;
    transcribe_run_params params{};
    std::string language;
    std::atomic<bool> cancelled{false};
    bool streaming = false;

    ~Session() { if (engine) transcribe_close(engine); }
};

bool check(JNIEnv *env, transcribe_status status) {
    if (status == TRANSCRIBE_OK) return true;
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), transcribe_status_string(status));
    return false;
}

transcribe_model_load_params cpu() {
    transcribe_model_load_params p;
    transcribe_model_load_params_init(&p);
    p.backend = TRANSCRIBE_BACKEND_CPU;
    return p;
}
}

extern "C" JNIEXPORT jstring JNICALL
Java_computer_bake_well_dictation_Speech_version(JNIEnv *env, jobject) {
    return env->NewStringUTF(transcribe_version());
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_computer_bake_well_dictation_Speech_languages(JNIEnv *env, jobject, jstring path) {
    auto load = cpu();
    load.metadata_only = true;
    const char *file = env->GetStringUTFChars(path, nullptr);
    if (!file) return nullptr;
    transcribe_model *raw = nullptr;
    const auto status = transcribe_model_load_file(file, &load, &raw);
    env->ReleaseStringUTFChars(path, file);
    if (!check(env, status)) return nullptr;
    std::unique_ptr<transcribe_model, decltype(&transcribe_model_free)> model(raw, transcribe_model_free);
    if (!(transcribe_model_roles(raw) & TRANSCRIBE_ROLE_ASR)) return nullptr;
    transcribe_capabilities caps;
    transcribe_capabilities_init(&caps);
    if (!check(env, transcribe_model_get_capabilities(raw, &caps))) return nullptr;
    const int offset = caps.supports_language_detect ? 1 : 0;
    auto languages = env->NewObjectArray(caps.n_languages + offset, env->FindClass("java/lang/String"), env->NewStringUTF(""));
    if (!languages) return nullptr;
    for (int i = 0; i < caps.n_languages; ++i) {
        auto code = env->NewStringUTF(caps.languages[i]);
        env->SetObjectArrayElement(languages, i + offset, code);
        env->DeleteLocalRef(code);
    }
    return languages;
}

extern "C" JNIEXPORT jlong JNICALL
Java_computer_bake_well_dictation_Speech_open(JNIEnv *env, jobject, jstring path) {
    auto session = std::make_unique<Session>();
    auto load = cpu();
    transcribe_session_params options;
    transcribe_session_params_init(&options);
    options.n_threads = 4;
    const char *file = env->GetStringUTFChars(path, nullptr);
    if (!file) return 0;
    const auto status = transcribe_open(file, &load, &options, &session->engine);
    env->ReleaseStringUTFChars(path, file);
    if (!check(env, status)) return 0;
    transcribe_set_abort_callback(session->engine, [](void *p) {
        return static_cast<Session *>(p)->cancelled.load();
    }, session.get());
    return reinterpret_cast<jlong>(session.release());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_computer_bake_well_dictation_Speech_begin(JNIEnv *env, jobject, jlong handle, jstring language) {
    auto &s = *reinterpret_cast<Session *>(handle);
    s.cancelled = false;
    if (s.streaming) transcribe_stream_reset(s.engine);
    const char *code = env->GetStringUTFChars(language, nullptr);
    if (!code) return false;
    s.language = code;
    env->ReleaseStringUTFChars(language, code);
    transcribe_run_params_init(&s.params);
    s.params.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
    s.params.language = s.language.empty() ? nullptr : s.language.c_str();
    const auto *model = transcribe_get_model(s.engine);
    if (transcribe_model_supports(model, TRANSCRIBE_FEATURE_TRANSCRIPT_STYLE))
        s.params.transcript_style = TRANSCRIBE_TRANSCRIPT_STYLE_CLEAN;
    transcribe_capabilities caps;
    transcribe_capabilities_init(&caps);
    if (!check(env, transcribe_model_get_capabilities(model, &caps))) return false;
    s.streaming = caps.supports_streaming;
    if (s.streaming) check(env, transcribe_stream_begin(s.engine, &s.params, nullptr));
    return s.streaming;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_computer_bake_well_dictation_Speech_decode(JNIEnv *env, jobject, jlong handle, jfloatArray audio, jint count) {
    auto &s = *reinterpret_cast<Session *>(handle);
    std::vector<float> samples(count);
    if (count) env->GetFloatArrayRegion(audio, 0, count, samples.data());
    if (env->ExceptionCheck()) return nullptr;
    transcribe_status status;
    if (!s.streaming) status = transcribe_run(s.engine, samples.data(), count, &s.params);
    else if (count) status = transcribe_stream_feed(s.engine, samples.data(), count, nullptr);
    else status = transcribe_stream_finalize(s.engine, nullptr);
    if (!check(env, status)) return nullptr;
    const char *text = transcribe_full_text(s.engine);
    const auto size = text ? static_cast<jsize>(std::strlen(text)) : 0;
    auto bytes = env->NewByteArray(size);
    if (bytes && size) env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte *>(text));
    return bytes;
}

extern "C" JNIEXPORT void JNICALL
Java_computer_bake_well_dictation_Speech_cancel(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<Session *>(handle)->cancelled = true;
}

extern "C" JNIEXPORT void JNICALL
Java_computer_bake_well_dictation_Speech_close(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}
