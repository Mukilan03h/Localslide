// Chatterbox Turbo (ONNX) voice cloning: speech encoder -> GPT-2 speech-token LM -> flow decoder.
#pragma once
#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace ls {

struct TtsOptions {
    float temperature = 0.8f;
    float top_p = 0.95f;
    float repetition_penalty = 1.2f;
    int max_tokens = 1000;
    uint32_t seed = 1;
};

class Tts {
public:
    // dir holds speech_encoder_<v>.onnx, embed_tokens_<v>.onnx, language_model_<v>.onnx, conditional_decoder_<v>.onnx
    Tts(const std::string& encoder, const std::string& embed, const std::string& lm, const std::string& decoder, int threads);
    ~Tts();
    // 24 kHz mono reference. Only the first 15 s is used, like the reference implementation.
    void set_voice(const float* audio, size_t n);
    bool has_voice() const;
    // Token ids from the GPT-2 tokenizer (with its two end-of-text tokens). Returns 24 kHz audio.
    std::vector<float> say(const std::vector<int64_t>& ids, const TtsOptions& o, const std::atomic<bool>* cancel = nullptr);
private:
    struct Impl;
    std::unique_ptr<Impl> p;
};

}  // namespace ls
