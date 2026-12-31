#pragma once

#include <cstdint>
#include <filesystem>
#include <string>
#include <unordered_map>
#include <vector>

struct OrtApi;
struct OrtEnv;
struct OrtSessionOptions;
struct OrtSession;
struct OrtMemoryInfo;
struct sqlite3;

namespace miqurecitation {

struct ResolvedPaths {
    std::filesystem::path model_onnx;
    std::filesystem::path vocab_txt;
    std::filesystem::path quran_db;
    std::filesystem::path embeddings_bin;
};

struct SearchResult {
    int verse_id = 0;
    int surah = 0;
    int verse = 0;
    float score = 0.0f;
    std::string arabic;
    std::string english;
};

class SemanticSearchEngine {
public:
    SemanticSearchEngine() = default;
    ~SemanticSearchEngine();

    SemanticSearchEngine(const SemanticSearchEngine&) = delete;
    SemanticSearchEngine& operator=(const SemanticSearchEngine&) = delete;

    static ResolvedPaths resolve_default_paths();

    bool init(const ResolvedPaths& paths, std::string* out_error = nullptr);
    bool is_ready() const { return m_ready; }

    std::vector<SearchResult> search(const std::string& query,
                                     int top_k = 10,
                                     float min_score = 0.0f,
                                     std::string* out_error = nullptr);

    const ResolvedPaths& paths() const { return m_paths; }
    int index_count() const { return m_count; }
    int index_dim() const { return m_dim; }

private:
    bool load_vocab(const std::filesystem::path& vocab_path, std::string* out_error);
    bool load_qemb_index(const std::filesystem::path& bin_path, std::string* out_error);
    bool init_onnx(const std::filesystem::path& model_path, std::string* out_error);
    bool init_db(const std::filesystem::path& db_path, std::string* out_error);

    std::vector<int64_t> tokenize(const std::string& text) const;
    bool embed_query(const std::string& query, std::vector<float>& out_vec, std::string* out_error);
    bool lookup_verse(int verse_id, SearchResult& out) const;

    bool m_ready = false;
    ResolvedPaths m_paths;

    // WordPiece vocabulary
    std::unordered_map<std::string, int64_t> m_vocab;

    // Flat int8 QEMB v1 vector index
    int m_count = 0;
    int m_dim = 0;
    std::vector<int32_t> m_ids;
    std::vector<float> m_scales;
    std::vector<int8_t> m_vectors;

    // ONNX Runtime C API handles
    const OrtApi* m_ort = nullptr;
    OrtEnv* m_env = nullptr;
    OrtSessionOptions* m_opts = nullptr;
    OrtSession* m_session = nullptr;
    OrtMemoryInfo* m_mem_info = nullptr;
    std::vector<std::string> m_input_names;
    std::vector<std::string> m_output_names;

    // SQLite handle
    sqlite3* m_db = nullptr;
};

} // namespace miqurecitation
