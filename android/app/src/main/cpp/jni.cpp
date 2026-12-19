// JNI entry points for app.localslide.engine.Native
#include <jni.h>

#include <atomic>
#include <memory>
#include <string>

#include "ggml-backend.h"
#include "llm.hpp"
#include "tts.hpp"

namespace {

struct TtsH { std::unique_ptr<ls::Tts> t; std::atomic<bool> cancel{false}; };
struct LlmH { std::unique_ptr<ls::Llm> m; std::atomic<bool> cancel{false}; };

std::string str(JNIEnv* e, jstring s) {
    if (!s) return {};
    const char* c = e->GetStringUTFChars(s, nullptr);
    std::string r(c);
    e->ReleaseStringUTFChars(s, c);
    return r;
}

void raise(JNIEnv* e, const char* msg) {
    jclass c = e->FindClass("java/lang/RuntimeException");
    e->ThrowNew(c, msg);
}

// Modified UTF-8 can't carry 4-byte sequences; build Java strings from UTF-8 bytes instead.
jstring jstr(JNIEnv* e, const std::string& s) {
    jbyteArray b = e->NewByteArray((jsize)s.size());
    e->SetByteArrayRegion(b, 0, (jsize)s.size(), (const jbyte*)s.data());
    jclass sc = e->FindClass("java/lang/String");
    jmethodID ctor = e->GetMethodID(sc, "<init>", "([BLjava/lang/String;)V");
    jstring cs = e->NewStringUTF("UTF-8");
    return (jstring)e->NewObject(sc, ctor, b, cs);
}

}  // namespace

#define FN(name) Java_app_localslide_engine_Native_##name

extern "C" {

JNIEXPORT jlong JNICALL FN(ttsOpen)(JNIEnv* e, jclass, jstring enc, jstring emb, jstring lm, jstring dec, jint threads) {
    try {
        auto h = new TtsH;
        h->t = std::make_unique<ls::Tts>(str(e, enc), str(e, emb), str(e, lm), str(e, dec), threads);
        return (jlong)h;
    } catch (const std::exception& x) { raise(e, x.what()); return 0; }
}

JNIEXPORT void JNICALL FN(ttsVoice)(JNIEnv* e, jclass, jlong h, jfloatArray audio) {
    try {
        jsize n = e->GetArrayLength(audio);
        jfloat* a = e->GetFloatArrayElements(audio, nullptr);
        try { ((TtsH*)h)->t->set_voice(a, n); } catch (...) { e->ReleaseFloatArrayElements(audio, a, JNI_ABORT); throw; }
        e->ReleaseFloatArrayElements(audio, a, JNI_ABORT);
    } catch (const std::exception& x) { raise(e, x.what()); }
}

JNIEXPORT jfloatArray JNICALL FN(ttsSay)(JNIEnv* e, jclass, jlong h, jlongArray ids, jfloat temp, jfloat topP,
                                         jfloat penalty, jint maxTokens, jint seed) {
    auto* t = (TtsH*)h;
    try {
        jsize n = e->GetArrayLength(ids);
        std::vector<int64_t> v(n);
        e->GetLongArrayRegion(ids, 0, n, (jlong*)v.data());
        ls::TtsOptions o;
        o.temperature = temp; o.top_p = topP; o.repetition_penalty = penalty; o.max_tokens = maxTokens; o.seed = (uint32_t)seed;
        t->cancel = false;
        auto w = t->t->say(v, o, &t->cancel);
        jfloatArray r = e->NewFloatArray((jsize)w.size());
        e->SetFloatArrayRegion(r, 0, (jsize)w.size(), w.data());
        return r;
    } catch (const std::exception& x) { raise(e, x.what()); return nullptr; }
}

JNIEXPORT void JNICALL FN(ttsCancel)(JNIEnv*, jclass, jlong h) { if (h) ((TtsH*)h)->cancel = true; }
JNIEXPORT void JNICALL FN(ttsClose)(JNIEnv*, jclass, jlong h) { delete (TtsH*)h; }

// Load the CPU back-end variants (one per instruction set) from the app's native library folder.
JNIEXPORT void JNICALL FN(llmInit)(JNIEnv* e, jclass, jstring dir) {
    static bool done = false;
    if (done) return;
    ggml_backend_load_all_from_path(str(e, dir).c_str());
    done = true;
}

JNIEXPORT jlong JNICALL FN(llmOpen)(JNIEnv* e, jclass, jstring path, jint ctx, jint threads) {
    try {
        auto h = new LlmH;
        h->m = std::make_unique<ls::Llm>(str(e, path), ctx, threads);
        return (jlong)h;
    } catch (const std::exception& x) { raise(e, x.what()); return 0; }
}

// progress: object with method boolean piece(String)
JNIEXPORT jstring JNICALL FN(llmAsk)(JNIEnv* e, jclass, jlong h, jstring system, jstring user, jstring schema,
                                     jint maxTokens, jfloat temp, jint seed, jobject progress) {
    auto* m = (LlmH*)h;
    try {
        jmethodID mid = nullptr;
        if (progress) mid = e->GetMethodID(e->GetObjectClass(progress), "piece", "(Ljava/lang/String;)Z");
        m->cancel = false;
        auto r = m->m->ask(str(e, system), str(e, user), str(e, schema), maxTokens, temp, (uint32_t)seed, &m->cancel,
            [&](const std::string& p) {
                if (!mid) return true;
                jstring s = jstr(e, p);
                jboolean keep = e->CallBooleanMethod(progress, mid, s);
                e->DeleteLocalRef(s);
                if (e->ExceptionCheck()) { e->ExceptionClear(); return false; }
                return (bool)keep;
            });
        return jstr(e, r);
    } catch (const std::exception& x) { raise(e, x.what()); return nullptr; }
}

JNIEXPORT void JNICALL FN(llmCancel)(JNIEnv*, jclass, jlong h) { if (h) ((LlmH*)h)->cancel = true; }
JNIEXPORT void JNICALL FN(llmClose)(JNIEnv*, jclass, jlong h) { delete (LlmH*)h; }

}  // extern "C"
