#include "llm.hpp"

#include "chat.h"
#include "common.h"
#include "json-schema-to-grammar.h"
#include "llama.h"

#include <mutex>
#include <stdexcept>
#include <vector>

namespace ls {

static std::once_flag backend_once;

struct Llm::Impl {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    common_chat_templates_ptr tmpl;
    int n_ctx = 4096;
    ~Impl() {
        if (ctx) llama_free(ctx);
        if (model) llama_model_free(model);
    }
};

Llm::Llm(const std::string& gguf, int n_ctx, int threads) : p(new Impl) {
    std::call_once(backend_once, [] { llama_backend_init(); });
    auto mp = llama_model_default_params();
    p->model = llama_model_load_from_file(gguf.c_str(), mp);
    if (!p->model) throw std::runtime_error("Could not open the writing model. Download it again from Models.");
    auto cp = llama_context_default_params();
    cp.n_ctx = n_ctx;
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    p->ctx = llama_init_from_model(p->model, cp);
    if (!p->ctx) throw std::runtime_error("Not enough memory for the writing model.");
    p->n_ctx = llama_n_ctx(p->ctx);
    p->tmpl = common_chat_templates_init(p->model, "");
}

Llm::~Llm() = default;

std::string Llm::ask(const std::string& system, const std::string& user, const std::string& schema, int max_tokens,
                     float temperature, uint32_t seed, const std::atomic<bool>* cancel,
                     const std::function<bool(const std::string&)>& on_piece) {
    common_chat_templates_inputs in;
    if (!system.empty()) {
        common_chat_msg m; m.role = "system"; m.content = system; in.messages.push_back(m);
    }
    common_chat_msg u; u.role = "user"; u.content = user; in.messages.push_back(u);
    in.add_generation_prompt = true;
    in.use_jinja = true;
    in.enable_thinking = false;
    auto params = common_chat_templates_apply(p->tmpl.get(), in);
    std::string prompt = params.prompt.str();

    const llama_vocab* vocab = llama_model_get_vocab(p->model);
    std::vector<llama_token> toks = common_tokenize(vocab, prompt, true, true);
    if ((int)toks.size() + 64 >= p->n_ctx) throw std::runtime_error("The deck is too long for the on-device writer. Use fewer slides or a cloud writer.");
    max_tokens = std::min(max_tokens, p->n_ctx - (int)toks.size() - 1);

    llama_memory_clear(llama_get_memory(p->ctx), true);

    auto sp = llama_sampler_chain_default_params();
    llama_sampler* chain = llama_sampler_chain_init(sp);
    if (!schema.empty()) {
        std::string g = json_schema_to_grammar(common_json::parse(schema));
        llama_sampler* gs = llama_sampler_init_grammar(vocab, g.c_str(), "root");
        if (!gs) { llama_sampler_free(chain); throw std::runtime_error("Could not build the output grammar."); }
        llama_sampler_chain_add(chain, gs);
    }
    if (temperature <= 0) {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(chain, llama_sampler_init_top_k(64));
        llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(chain, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(chain, llama_sampler_init_dist(seed));
    }

    std::string out;
    try {
        // prompt in batches
        const int B = 512;
        for (size_t i = 0; i < toks.size(); i += B) {
            if (cancel && cancel->load()) throw std::runtime_error("Cancelled.");
            int n = (int)std::min<size_t>(B, toks.size() - i);
            if (llama_decode(p->ctx, llama_batch_get_one(toks.data() + i, n)))
                throw std::runtime_error("The writing model failed to read the prompt.");
        }
        for (int k = 0; k < max_tokens; k++) {
            if (cancel && cancel->load()) throw std::runtime_error("Cancelled.");
            llama_token t = llama_sampler_sample(chain, p->ctx, -1);
            if (llama_vocab_is_eog(vocab, t)) break;
            std::string piece = common_token_to_piece(vocab, t, false);
            out += piece;
            if (on_piece && !on_piece(piece)) break;
            if (llama_decode(p->ctx, llama_batch_get_one(&t, 1)))
                throw std::runtime_error("The writing model stopped unexpectedly.");
        }
    } catch (...) {
        llama_sampler_free(chain);
        throw;
    }
    llama_sampler_free(chain);
    return out;
}

}  // namespace ls
