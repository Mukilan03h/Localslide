// On-device slide writer: a GGUF model through llama.cpp, with output held to a JSON schema by a grammar.
#pragma once
#include <atomic>
#include <functional>
#include <memory>
#include <string>

namespace ls {

class Llm {
public:
    Llm(const std::string& gguf, int n_ctx, int threads);
    ~Llm();
    // system + user messages are rendered with the model's own chat template, thinking off.
    // Empty schema means free text. on_piece gets each new piece of text (for progress); return false to stop.
    std::string ask(const std::string& system, const std::string& user, const std::string& schema, int max_tokens,
                    float temperature, uint32_t seed, const std::atomic<bool>* cancel,
                    const std::function<bool(const std::string&)>& on_piece = nullptr);
private:
    struct Impl;
    std::unique_ptr<Impl> p;
};

}  // namespace ls
