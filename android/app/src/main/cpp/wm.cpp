// PerTh watermark encoder (Resemble AI, MIT) on ONNX Runtime; the STFT around it is in core's Watermark.kt.
#include <jni.h>

#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "onnxruntime_cxx_api.h"

namespace {

struct Wm {
    Ort::Env env{ORT_LOGGING_LEVEL_WARNING, "localslide-wm"};
    std::unique_ptr<Ort::Session> s;
    Wm(const void* data, size_t n, int threads) {
        Ort::SessionOptions o;
        o.SetIntraOpNumThreads(threads);
        o.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
        s = std::make_unique<Ort::Session>(env, data, n, o);
    }
    std::vector<float> run(const float* mag, int64_t bins, int64_t frames) {
        auto mem = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
        const int64_t shape[3] = {1, bins, frames};
        auto in = Ort::Value::CreateTensor<float>(mem, const_cast<float*>(mag), (size_t)(bins * frames), shape, 3);
        const char* iname[] = {"magspec"};
        const char* oname[] = {"watermarked"};
        auto r = s->Run(Ort::RunOptions{nullptr}, iname, &in, 1, oname, 1);
        const float* p = r[0].GetTensorData<float>();
        return std::vector<float>(p, p + r[0].GetTensorTypeAndShapeInfo().GetElementCount());
    }
};

void raise(JNIEnv* e, const char* msg) { e->ThrowNew(e->FindClass("java/lang/RuntimeException"), msg); }

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_app_localslide_engine_Native_wmOpen(JNIEnv* e, jclass, jbyteArray model, jint threads) {
    try {
        jsize n = e->GetArrayLength(model);
        std::vector<jbyte> b(n);
        e->GetByteArrayRegion(model, 0, n, b.data());
        return (jlong) new Wm(b.data(), b.size(), threads);
    } catch (const std::exception& x) { raise(e, x.what()); return 0; }
}

JNIEXPORT jfloatArray JNICALL Java_app_localslide_engine_Native_wmRun(JNIEnv* e, jclass, jlong h, jfloatArray mag, jint bins, jint frames) {
    try {
        jsize n = e->GetArrayLength(mag);
        if ((int64_t)bins * frames != n) throw std::runtime_error("Watermark input has the wrong size.");
        std::vector<float> m(n);
        e->GetFloatArrayRegion(mag, 0, n, m.data());
        auto out = ((Wm*)h)->run(m.data(), bins, frames);
        jfloatArray r = e->NewFloatArray((jsize)out.size());
        e->SetFloatArrayRegion(r, 0, (jsize)out.size(), out.data());
        return r;
    } catch (const std::exception& x) { raise(e, x.what()); return nullptr; }
}

JNIEXPORT void JNICALL Java_app_localslide_engine_Native_wmClose(JNIEnv*, jclass, jlong h) { delete (Wm*)h; }

}
