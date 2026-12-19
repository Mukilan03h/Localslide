#include "tts.hpp"

#include <onnxruntime_cxx_api.h>

#include <algorithm>
#include <cmath>
#include <numeric>
#include <random>
#include <stdexcept>
#include <unordered_set>

namespace ls {

static constexpr int64_t START = 6561, STOP = 6562, SILENCE = 4299;
static constexpr int SR = 24000;

struct Tensor {  // a float or int64 tensor we own, copied out of an Ort::Value
    std::vector<int64_t> shape;
    std::vector<float> f;
    std::vector<int64_t> i;
};

static Tensor copy_out(Ort::Value& v) {
    Tensor t;
    auto info = v.GetTensorTypeAndShapeInfo();
    t.shape = info.GetShape();
    size_t n = info.GetElementCount();
    if (info.GetElementType() == ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64) {
        const int64_t* d = v.GetTensorData<int64_t>();
        t.i.assign(d, d + n);
    } else if (info.GetElementType() == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) {
        const float* d = v.GetTensorData<float>();
        t.f.assign(d, d + n);
    } else {
        throw std::runtime_error("Unsupported tensor type in the voice model.");
    }
    return t;
}

struct Tts::Impl {
    Ort::Env env{ORT_LOGGING_LEVEL_WARNING, "localslide"};
    Ort::MemoryInfo mem = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    std::unique_ptr<Ort::Session> enc, emb, lm, dec;
    std::vector<std::string> lm_in, lm_out, kv_in;
    bool kv_fp16 = false;
    bool voice = false;
    Tensor cond, prompt, spk, feat;

    static Ort::SessionOptions opts(int threads) {
        Ort::SessionOptions o;
        o.SetIntraOpNumThreads(threads);
        o.SetInterOpNumThreads(1);
        o.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
        return o;
    }

    Ort::Value f32(Tensor& t) {
        return Ort::Value::CreateTensor<float>(mem, t.f.data(), t.f.size(), t.shape.data(), t.shape.size());
    }
    // Ort copies the shape; the data must outlive the run.
    Ort::Value i64(std::vector<int64_t>& d, std::vector<int64_t> shape) {
        return Ort::Value::CreateTensor<int64_t>(mem, d.data(), d.size(), shape.data(), shape.size());
    }
};

static std::vector<std::string> names(Ort::Session& s, bool in) {
    Ort::AllocatorWithDefaultOptions a;
    std::vector<std::string> out;
    size_t n = in ? s.GetInputCount() : s.GetOutputCount();
    for (size_t k = 0; k < n; k++) out.push_back((in ? s.GetInputNameAllocated(k, a) : s.GetOutputNameAllocated(k, a)).get());
    return out;
}

static std::vector<const char*> cstr(const std::vector<std::string>& v) {
    std::vector<const char*> o;
    for (auto& s : v) o.push_back(s.c_str());
    return o;
}

Tts::Tts(const std::string& encoder, const std::string& embed, const std::string& lm, const std::string& decoder, int threads)
    : p(new Impl) {
    auto o = Impl::opts(std::max(1, threads));
    p->enc = std::make_unique<Ort::Session>(p->env, encoder.c_str(), o);
    p->emb = std::make_unique<Ort::Session>(p->env, embed.c_str(), o);
    p->lm = std::make_unique<Ort::Session>(p->env, lm.c_str(), o);
    p->dec = std::make_unique<Ort::Session>(p->env, decoder.c_str(), o);
    p->lm_in = names(*p->lm, true);
    p->lm_out = names(*p->lm, false);
    for (size_t k = 0; k < p->lm_in.size(); k++) {
        if (p->lm_in[k].find("past_key_values") != std::string::npos) {
            p->kv_in.push_back(p->lm_in[k]);
            auto t = p->lm->GetInputTypeInfo(k).GetTensorTypeAndShapeInfo().GetElementType();
            if (t == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT16) p->kv_fp16 = true;
        }
    }
    if (p->kv_fp16) throw std::runtime_error("This voice model variant uses float16 caches, which this build does not support. Choose the standard variant.");
}

Tts::~Tts() = default;

bool Tts::has_voice() const { return p->voice; }

void Tts::set_voice(const float* audio, size_t n) {
    std::vector<float> a(audio, audio + std::min<size_t>(n, 15 * SR));
    if (a.size() < SR) throw std::runtime_error("The voice sample is too short.");
    std::vector<int64_t> shape{1, (int64_t)a.size()};
    auto in = Ort::Value::CreateTensor<float>(p->mem, a.data(), a.size(), shape.data(), shape.size());
    const char* in_names[] = {"audio_values"};
    auto out_names_s = names(*p->enc, false);
    auto out_names = cstr(out_names_s);
    auto out = p->enc->Run(Ort::RunOptions{nullptr}, in_names, &in, 1, out_names.data(), out_names.size());
    // outputs: cond_emb, prompt_token, speaker_embeddings, speaker_features (in this order in the export)
    p->cond = copy_out(out[0]);
    p->prompt = copy_out(out[1]);
    p->spk = copy_out(out[2]);
    p->feat = copy_out(out[3]);
    p->voice = true;
}

std::vector<float> Tts::say(const std::vector<int64_t>& ids_in, const TtsOptions& o, const std::atomic<bool>* cancel) {
    if (!p->voice) throw std::runtime_error("No voice is loaded.");
    Ort::RunOptions ro{nullptr};
    Ort::AllocatorWithDefaultOptions alloc;

    // text embeddings
    std::vector<int64_t> ids = ids_in;
    const char* emb_in[] = {"input_ids"};
    auto emb_out_s = names(*p->emb, false);
    auto emb_out = cstr(emb_out_s);
    auto embed = [&](std::vector<int64_t>& tok) {
        auto v = p->i64(tok, {1, (int64_t)tok.size()});
        auto r = p->emb->Run(ro, emb_in, &v, 1, emb_out.data(), 1);
        return copy_out(r[0]);
    };
    Tensor text = embed(ids);
    int64_t hidden = text.shape[2];
    if (p->cond.shape.size() != 3 || p->cond.shape[2] != hidden) throw std::runtime_error("Voice model parts do not match.");

    Tensor x;  // inputs_embeds = [cond, text]
    x.shape = {1, p->cond.shape[1] + text.shape[1], hidden};
    x.f = p->cond.f;
    x.f.insert(x.f.end(), text.f.begin(), text.f.end());
    int64_t seq = x.shape[1];

    std::vector<int64_t> mask(seq, 1), pos(seq);
    std::iota(pos.begin(), pos.end(), 0);

    // empty caches
    std::vector<Ort::Value> past;
    const int64_t empty_shape[4] = {1, 16, 0, 64};
    for (size_t k = 0; k < p->kv_in.size(); k++)
        past.push_back(Ort::Value::CreateTensor<float>(alloc, empty_shape, 4));

    std::vector<int64_t> gen{START};
    std::mt19937 rng(o.seed);
    auto in_names = cstr(p->lm_in);
    auto out_names = cstr(p->lm_out);

    for (int step = 0; step < o.max_tokens; step++) {
        if (cancel && cancel->load()) throw std::runtime_error("Cancelled.");
        std::vector<Ort::Value> in;
        for (auto& n : p->lm_in) {
            if (n == "inputs_embeds") in.push_back(p->f32(x));
            else if (n == "attention_mask") in.push_back(p->i64(mask, {1, (int64_t)mask.size()}));
            else if (n == "position_ids") in.push_back(p->i64(pos, {1, (int64_t)pos.size()}));
            else {
                auto it = std::find(p->kv_in.begin(), p->kv_in.end(), n);
                if (it == p->kv_in.end()) throw std::runtime_error("Unknown voice model input: " + n);
                in.push_back(std::move(past[it - p->kv_in.begin()]));
            }
        }
        auto out = p->lm->Run(ro, in_names.data(), in.data(), in.size(), out_names.data(), out_names.size());

        // logits for the last position
        auto shape = out[0].GetTensorTypeAndShapeInfo().GetShape();
        int64_t vocab = shape[2], last = shape[1] - 1;
        const float* lg = out[0].GetTensorData<float>() + last * vocab;
        std::vector<double> l(lg, lg + vocab);
        std::unordered_set<int64_t> seen(gen.begin(), gen.end());
        for (int64_t t : seen) {
            if (t < 0 || t >= vocab) continue;
            l[t] = l[t] < 0 ? l[t] * o.repetition_penalty : l[t] / o.repetition_penalty;
        }
        int64_t next;
        if (o.temperature <= 0.f) {
            next = std::max_element(l.begin(), l.end()) - l.begin();
        } else {
            double mx = *std::max_element(l.begin(), l.end());
            std::vector<double> pr(vocab);
            double sum = 0;
            for (int64_t k = 0; k < vocab; k++) { pr[k] = std::exp((l[k] - mx) / o.temperature); sum += pr[k]; }
            std::vector<int64_t> order(vocab);
            std::iota(order.begin(), order.end(), 0);
            std::sort(order.begin(), order.end(), [&](int64_t a, int64_t b) { return pr[a] > pr[b]; });
            double c = 0;
            size_t cut = 0;
            while (cut < order.size()) { c += pr[order[cut]] / sum; cut++; if (c >= o.top_p) break; }
            std::vector<double> w(cut);
            for (size_t k = 0; k < cut; k++) w[k] = pr[order[k]];
            std::discrete_distribution<size_t> pick(w.begin(), w.end());
            next = order[pick(rng)];
        }
        gen.push_back(next);
        if (next == STOP) break;

        // next step: one new token, caches from this step
        std::vector<int64_t> one{next};
        x = embed(one);
        mask.push_back(1);
        pos = {pos.back() + 1};
        past.clear();
        for (size_t k = 0; k < p->kv_in.size(); k++) {
            // present.N.key/value come after logits in the same order as past_key_values.N.key/value
            std::string want = p->kv_in[k];
            want.replace(want.find("past_key_values"), 15, "present");
            size_t j = std::find(p->lm_out.begin(), p->lm_out.end(), want) - p->lm_out.begin();
            if (j >= out.size()) throw std::runtime_error("Voice model output missing: " + want);
            past.push_back(std::move(out[j]));
        }
    }

    // speech tokens -> audio
    std::vector<int64_t> sp(p->prompt.i);
    size_t end = gen.size() - (gen.back() == STOP ? 1 : 0);
    for (size_t k = 1; k < end; k++) if (gen[k] < START) sp.push_back(gen[k]);  // speech codes only, as upstream
    for (int k = 0; k < 3; k++) sp.push_back(SILENCE);
    if (sp.size() <= p->prompt.i.size() + 3) throw std::runtime_error("The voice model produced no speech.");

    std::vector<std::string> dn = names(*p->dec, true);
    std::vector<Ort::Value> din;
    for (auto& n : dn) {
        if (n == "speech_tokens") din.push_back(p->i64(sp, {1, (int64_t)sp.size()}));
        else if (n == "speaker_embeddings") din.push_back(p->f32(p->spk));
        else if (n == "speaker_features") din.push_back(p->f32(p->feat));
        else throw std::runtime_error("Unknown decoder input: " + n);
    }
    auto din_names = cstr(dn);
    auto dout_s = names(*p->dec, false);
    auto dout = cstr(dout_s);
    auto r = p->dec->Run(ro, din_names.data(), din.data(), din.size(), dout.data(), 1);
    size_t n = r[0].GetTensorTypeAndShapeInfo().GetElementCount();
    const float* w = r[0].GetTensorData<float>();
    return std::vector<float>(w, w + n);
}

}  // namespace ls
