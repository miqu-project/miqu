#include "semantic_search.hpp"

#include <onnxruntime_c_api.h>
#include <sqlite3.h>

#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <queue>
#include <sstream>

namespace fs = std::filesystem;

namespace miqurecitation {

namespace {

constexpr int kMaxSeqLen = 128;
constexpr int64_t kClsId = 101;
constexpr int64_t kSepId = 102;
constexpr int64_t kUnkId = 100;

fs::path find_first_existing(const std::vector<fs::path>& candidates) {
    std::error_code ec;
    for (const auto& p : candidates) {
        if (!p.empty() && fs::is_regular_file(p, ec)) {
            return p;
        }
    }
    return {};
}

std::string to_lower_ascii(const std::string& s) {
    std::string out = s;
    for (char& c : out) {
        c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    }
    return out;
}

bool is_ascii_punct(unsigned char c) {
    return (c >= 33 && c <= 47) || (c >= 58 && c <= 64) ||
           (c >= 91 && c <= 96) || (c >= 123 && c <= 126);
}

std::vector<std::string> basic_split(const std::string& text) {
    std::vector<std::string> out;
    std::string cur;
    for (unsigned char c : text) {
        if (std::isspace(c)) {
            if (!cur.empty()) {
                out.push_back(std::move(cur));
                cur.clear();
            }
        } else if (is_ascii_punct(c)) {
            if (!cur.empty()) {
                out.push_back(std::move(cur));
                cur.clear();
            }
            out.emplace_back(1, static_cast<char>(c));
        } else {
            cur.push_back(static_cast<char>(c));
        }
    }
    if (!cur.empty()) {
        out.push_back(std::move(cur));
    }
    return out;
}

uint32_t read_u32_le(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

int32_t read_i32_le(const uint8_t* p) {
    return static_cast<int32_t>(read_u32_le(p));
}

float read_f32_le(const uint8_t* p) {
    uint32_t bits = read_u32_le(p);
    float val = 0.0f;
    std::memcpy(&val, &bits, sizeof(float));
    return val;
}

bool check_ort_status(const OrtApi* ort, OrtStatus* status, std::string* out_error, const char* context) {
    if (!status) return true;
    if (out_error) {
        *out_error = std::string(context) + ": " + ort->GetErrorMessage(status);
    }
    ort->ReleaseStatus(status);
    return false;
}

} // namespace

SemanticSearchEngine::~SemanticSearchEngine() {
    if (m_ort) {
        if (m_mem_info) { m_ort->ReleaseMemoryInfo(m_mem_info); m_mem_info = nullptr; }
        if (m_session) { m_ort->ReleaseSession(m_session); m_session = nullptr; }
        if (m_opts) { m_ort->ReleaseSessionOptions(m_opts); m_opts = nullptr; }
        if (m_env) { m_ort->ReleaseEnv(m_env); m_env = nullptr; }
    }
    if (m_db) {
        sqlite3_close(m_db);
        m_db = nullptr;
    }
}

ResolvedPaths SemanticSearchEngine::resolve_default_paths() {
    fs::path data_home;
    if (const char* xdg = std::getenv("XDG_DATA_HOME"); xdg && *xdg) {
        data_home = fs::path(xdg);
    } else if (const char* home = std::getenv("HOME"); home && *home) {
        data_home = fs::path(home) / ".local" / "share";
    }

    fs::path repo_assets;
#ifdef MIQURECITATION_REPO_ROOT
    repo_assets = fs::path(MIQURECITATION_REPO_ROOT) / "mobile" / "recitation" / "app" / "src" / "main" / "assets";
#endif

    ResolvedPaths p;
    p.model_onnx = find_first_existing({
        data_home / "miqu" / "models" / "recitation" / "model_int8.onnx",
        fs::path("/usr/share/miqu/models/recitation/model_int8.onnx"),
        repo_assets / "model" / "model_int8.onnx",
    });
    p.vocab_txt = find_first_existing({
        data_home / "miqu" / "models" / "recitation" / "vocab.txt",
        fs::path("/usr/share/miqu/models/recitation/vocab.txt"),
        repo_assets / "model" / "vocab.txt",
    });
    p.quran_db = find_first_existing({
        data_home / "miqurecitation" / "quran.db",
        fs::path("/usr/share/miqurecitation/quran.db"),
        repo_assets / "databases" / "quran.db",
    });
    p.embeddings_bin = find_first_existing({
        data_home / "miqurecitation" / "verses_english.bin",
        fs::path("/usr/share/miqurecitation/verses_english.bin"),
        repo_assets / "embeddings" / "verses_english.bin",
    });
    return p;
}

bool SemanticSearchEngine::load_vocab(const fs::path& vocab_path, std::string* out_error) {
    std::ifstream ifs(vocab_path);
    if (!ifs.is_open()) {
        if (out_error) *out_error = "Unable to open vocab file: " + vocab_path.string();
        return false;
    }
    m_vocab.clear();
    m_vocab.reserve(32768);
    std::string line;
    int64_t id = 0;
    while (std::getline(ifs, line)) {
        if (!line.empty() && line.back() == '\r') {
            line.pop_back();
        }
        m_vocab.emplace(std::move(line), id++);
    }
    return !m_vocab.empty();
}

bool SemanticSearchEngine::load_qemb_index(const fs::path& bin_path, std::string* out_error) {
    std::ifstream ifs(bin_path, std::ios::binary);
    if (!ifs.is_open()) {
        if (out_error) *out_error = "Unable to open embeddings index: " + bin_path.string();
        return false;
    }

    uint8_t header[16];
    if (!ifs.read(reinterpret_cast<char*>(header), sizeof(header))) {
        if (out_error) *out_error = "Failed reading QEMB header.";
        return false;
    }
    if (std::memcmp(header, "QEMB", 4) != 0) {
        if (out_error) *out_error = "Invalid QEMB magic in " + bin_path.string();
        return false;
    }
    int32_t version = read_i32_le(header + 4);
    if (version != 1) {
        if (out_error) *out_error = "Unsupported QEMB version: " + std::to_string(version);
        return false;
    }
    m_count = read_i32_le(header + 8);
    m_dim = read_i32_le(header + 12);
    if (m_count <= 0 || m_dim <= 0) {
        if (out_error) *out_error = "Invalid QEMB dimensions.";
        return false;
    }

    std::vector<uint8_t> buf(static_cast<size_t>(m_count) * 4);
    if (!ifs.read(reinterpret_cast<char*>(buf.data()), static_cast<std::streamsize>(buf.size()))) {
        if (out_error) *out_error = "Unexpected EOF reading QEMB ids.";
        return false;
    }
    m_ids.resize(static_cast<size_t>(m_count));
    for (int i = 0; i < m_count; ++i) {
        m_ids[i] = read_i32_le(buf.data() + i * 4);
    }

    if (!ifs.read(reinterpret_cast<char*>(buf.data()), static_cast<std::streamsize>(buf.size()))) {
        if (out_error) *out_error = "Unexpected EOF reading QEMB scales.";
        return false;
    }
    m_scales.resize(static_cast<size_t>(m_count));
    for (int i = 0; i < m_count; ++i) {
        m_scales[i] = read_f32_le(buf.data() + i * 4);
    }

    m_vectors.resize(static_cast<size_t>(m_count) * static_cast<size_t>(m_dim));
    if (!ifs.read(reinterpret_cast<char*>(m_vectors.data()), static_cast<std::streamsize>(m_vectors.size()))) {
        if (out_error) *out_error = "Unexpected EOF reading QEMB vectors.";
        return false;
    }
    return true;
}

bool SemanticSearchEngine::init_onnx(const fs::path& model_path, std::string* out_error) {
    m_ort = OrtGetApiBase()->GetApi(ORT_API_VERSION);
    if (!m_ort) {
        if (out_error) *out_error = "Failed to acquire ONNX Runtime C API (version mismatch).";
        return false;
    }
    if (!check_ort_status(m_ort, m_ort->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "miqurecitation", &m_env), out_error, "CreateEnv")) {
        return false;
    }
    if (!check_ort_status(m_ort, m_ort->CreateSessionOptions(&m_opts), out_error, "CreateSessionOptions")) {
        return false;
    }
    if (!check_ort_status(m_ort, m_ort->SetIntraOpNumThreads(m_opts, 4), out_error, "SetIntraOpNumThreads")) {
        return false;
    }
    if (!check_ort_status(m_ort, m_ort->SetSessionGraphOptimizationLevel(m_opts, ORT_ENABLE_ALL), out_error, "SetSessionGraphOptimizationLevel")) {
        return false;
    }

    if (!check_ort_status(m_ort, m_ort->CreateSession(m_env, model_path.c_str(), m_opts, &m_session), out_error, "CreateSession")) {
        return false;
    }
    if (!check_ort_status(m_ort, m_ort->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &m_mem_info), out_error, "CreateCpuMemoryInfo")) {
        return false;
    }

    OrtAllocator* alloc = nullptr;
    if (!check_ort_status(m_ort, m_ort->GetAllocatorWithDefaultOptions(&alloc), out_error, "GetAllocator")) {
        return false;
    }

    size_t num_in = 0, num_out = 0;
    if (!check_ort_status(m_ort, m_ort->SessionGetInputCount(m_session, &num_in), out_error, "InputCount")) return false;
    if (!check_ort_status(m_ort, m_ort->SessionGetOutputCount(m_session, &num_out), out_error, "OutputCount")) return false;

    m_input_names.clear();
    for (size_t i = 0; i < num_in; ++i) {
        char* name = nullptr;
        if (!check_ort_status(m_ort, m_ort->SessionGetInputName(m_session, i, alloc, &name), out_error, "InputName")) return false;
        m_input_names.emplace_back(name);
        alloc->Free(alloc, name);
    }
    m_output_names.clear();
    for (size_t i = 0; i < num_out; ++i) {
        char* name = nullptr;
        if (!check_ort_status(m_ort, m_ort->SessionGetOutputName(m_session, i, alloc, &name), out_error, "OutputName")) return false;
        m_output_names.emplace_back(name);
        alloc->Free(alloc, name);
    }
    return !m_input_names.empty() && !m_output_names.empty();
}

bool SemanticSearchEngine::init_db(const fs::path& db_path, std::string* out_error) {
    int rc = sqlite3_open_v2(db_path.c_str(), &m_db, SQLITE_OPEN_READONLY, nullptr);
    if (rc != SQLITE_OK) {
        if (out_error) *out_error = "Failed to open quran.db: " + std::string(m_db ? sqlite3_errmsg(m_db) : "unknown");
        if (m_db) {
            sqlite3_close(m_db);
            m_db = nullptr;
        }
        return false;
    }
    return true;
}

bool SemanticSearchEngine::init(const ResolvedPaths& paths, std::string* out_error) {
    m_ready = false;
    m_paths = paths;
    if (paths.model_onnx.empty() || paths.vocab_txt.empty() ||
        paths.quran_db.empty() || paths.embeddings_bin.empty()) {
        if (out_error) {
            std::ostringstream oss;
            oss << "Missing required recitation assets:\n"
                << "  model_int8.onnx: " << (paths.model_onnx.empty() ? "MISSING" : paths.model_onnx.string()) << "\n"
                << "  vocab.txt:       " << (paths.vocab_txt.empty() ? "MISSING" : paths.vocab_txt.string()) << "\n"
                << "  quran.db:        " << (paths.quran_db.empty() ? "MISSING" : paths.quran_db.string()) << "\n"
                << "  verses_english:  " << (paths.embeddings_bin.empty() ? "MISSING" : paths.embeddings_bin.string());
            *out_error = oss.str();
        }
        return false;
    }
    if (!load_vocab(paths.vocab_txt, out_error)) return false;
    if (!load_qemb_index(paths.embeddings_bin, out_error)) return false;
    if (!init_onnx(paths.model_onnx, out_error)) return false;
    if (!init_db(paths.quran_db, out_error)) return false;
    m_ready = true;
    return true;
}

std::vector<int64_t> SemanticSearchEngine::tokenize(const std::string& text) const {
    std::vector<int64_t> tokens;
    tokens.push_back(kClsId);

    std::string lower = to_lower_ascii(text);
    for (const auto& word : basic_split(lower)) {
        if (static_cast<int>(tokens.size()) >= kMaxSeqLen - 1) break;
        if (word.empty()) continue;

        auto exact = m_vocab.find(word);
        if (exact != m_vocab.end()) {
            tokens.push_back(exact->second);
            continue;
        }

        size_t start = 0;
        size_t len = word.size();
        bool bad = false;
        std::vector<int64_t> subs;
        while (start < len) {
            size_t end = len;
            bool found = false;
            int64_t found_id = kUnkId;
            while (start < end) {
                std::string piece = word.substr(start, end - start);
                if (start > 0) piece = "##" + piece;
                auto it = m_vocab.find(piece);
                if (it != m_vocab.end()) {
                    found = true;
                    found_id = it->second;
                    break;
                }
                --end;
            }
            if (!found) {
                bad = true;
                break;
            }
            subs.push_back(found_id);
            start = end;
        }
        if (bad) {
            tokens.push_back(kUnkId);
        } else {
            for (int64_t id : subs) {
                if (static_cast<int>(tokens.size()) >= kMaxSeqLen - 1) break;
                tokens.push_back(id);
            }
        }
    }

    tokens.push_back(kSepId);
    return tokens;
}

bool SemanticSearchEngine::embed_query(const std::string& query, std::vector<float>& out_vec, std::string* out_error) {
    if (!m_ready) {
        if (out_error) *out_error = "Engine not initialized.";
        return false;
    }

    std::vector<int64_t> input_ids = tokenize(query);
    std::vector<int64_t> attention_mask(input_ids.size(), 1);
    std::vector<int64_t> token_type_ids(input_ids.size(), 0);
    int64_t shape[2] = {1, static_cast<int64_t>(input_ids.size())};

    OrtValue* in_ids = nullptr;
    OrtValue* in_mask = nullptr;
    OrtValue* in_types = nullptr;
    auto cleanup = [&]() {
        if (in_ids) m_ort->ReleaseValue(in_ids);
        if (in_mask) m_ort->ReleaseValue(in_mask);
        if (in_types) m_ort->ReleaseValue(in_types);
    };

    if (!check_ort_status(m_ort, m_ort->CreateTensorWithDataAsOrtValue(
            m_mem_info, input_ids.data(), input_ids.size() * sizeof(int64_t),
            shape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &in_ids), out_error, "CreateTensor(input_ids)")) {
        cleanup();
        return false;
    }
    if (!check_ort_status(m_ort, m_ort->CreateTensorWithDataAsOrtValue(
            m_mem_info, attention_mask.data(), attention_mask.size() * sizeof(int64_t),
            shape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &in_mask), out_error, "CreateTensor(attention_mask)")) {
        cleanup();
        return false;
    }

    std::vector<const char*> in_names;
    std::vector<const OrtValue*> in_vals;
    for (const auto& n : m_input_names) {
        if (n == "input_ids") {
            in_names.push_back(n.c_str());
            in_vals.push_back(in_ids);
        } else if (n == "attention_mask") {
            in_names.push_back(n.c_str());
            in_vals.push_back(in_mask);
        } else if (n == "token_type_ids") {
            if (!in_types) {
                if (!check_ort_status(m_ort, m_ort->CreateTensorWithDataAsOrtValue(
                        m_mem_info, token_type_ids.data(), token_type_ids.size() * sizeof(int64_t),
                        shape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &in_types), out_error, "CreateTensor(token_type_ids)")) {
                    cleanup();
                    return false;
                }
            }
            in_names.push_back(n.c_str());
            in_vals.push_back(in_types);
        }
    }

    const char* out_name = m_output_names[0].c_str();
    OrtValue* out_val = nullptr;
    if (!check_ort_status(m_ort, m_ort->Run(
            m_session, nullptr, in_names.data(), in_vals.data(), in_vals.size(),
            &out_name, 1, &out_val), out_error, "Run")) {
        cleanup();
        return false;
    }

    OrtTensorTypeAndShapeInfo* info = nullptr;
    size_t elem_count = 0;
    float* raw = nullptr;
    bool ok = check_ort_status(m_ort, m_ort->GetTensorTypeAndShape(out_val, &info), out_error, "GetTensorTypeAndShape") &&
              check_ort_status(m_ort, m_ort->GetTensorShapeElementCount(info, &elem_count), out_error, "GetTensorShapeElementCount") &&
              check_ort_status(m_ort, m_ort->GetTensorMutableData(out_val, reinterpret_cast<void**>(&raw)), out_error, "GetTensorMutableData");
    if (ok && raw && elem_count > 0) {
        out_vec.assign(raw, raw + elem_count);
    }
    if (info) m_ort->ReleaseTensorTypeAndShapeInfo(info);
    m_ort->ReleaseValue(out_val);
    cleanup();
    return ok && !out_vec.empty();
}

bool SemanticSearchEngine::lookup_verse(int verse_id, SearchResult& out) const {
    if (!m_db) return false;
    sqlite3_stmt* stmt = nullptr;
    const char* sql = "SELECT surah_number, verse_number, arabic, english FROM Verses WHERE id = ?1 LIMIT 1;";
    if (sqlite3_prepare_v2(m_db, sql, -1, &stmt, nullptr) != SQLITE_OK) return false;
    sqlite3_bind_int(stmt, 1, verse_id);
    bool found = false;
    if (sqlite3_step(stmt) == SQLITE_ROW) {
        out.verse_id = verse_id;
        out.surah = sqlite3_column_int(stmt, 0);
        out.verse = sqlite3_column_int(stmt, 1);
        const unsigned char* ar = sqlite3_column_text(stmt, 2);
        const unsigned char* en = sqlite3_column_text(stmt, 3);
        out.arabic = ar ? reinterpret_cast<const char*>(ar) : "";
        out.english = en ? reinterpret_cast<const char*>(en) : "";
        found = true;
    }
    sqlite3_finalize(stmt);
    return found;
}

std::vector<SearchResult> SemanticSearchEngine::search(const std::string& query,
                                                       int top_k,
                                                       float min_score,
                                                       std::string* out_error) {
    std::vector<SearchResult> results;
    if (query.empty() || top_k <= 0) return results;

    std::vector<float> qvec;
    if (!embed_query(query, qvec, out_error)) {
        return results;
    }
    if (static_cast<int>(qvec.size()) < m_dim) {
        if (out_error) *out_error = "Embedding dim mismatch (got " + std::to_string(qvec.size()) + ", index dim " + std::to_string(m_dim) + ").";
        return results;
    }

    using Item = std::pair<float, int32_t>;
    auto cmp = [](const Item& a, const Item& b) { return a.first > b.first; };
    std::priority_queue<Item, std::vector<Item>, decltype(cmp)> heap(cmp);

    for (int i = 0; i < m_count; ++i) {
        const int8_t* v = m_vectors.data() + static_cast<size_t>(i) * static_cast<size_t>(m_dim);
        float dot = 0.0f;
        for (int d = 0; d < m_dim; ++d) {
            dot += qvec[d] * static_cast<float>(v[d]);
        }
        float sim = dot * m_scales[i];
        if (sim < min_score) continue;
        if (static_cast<int>(heap.size()) < top_k) {
            heap.emplace(sim, m_ids[i]);
        } else if (sim > heap.top().first) {
            heap.pop();
            heap.emplace(sim, m_ids[i]);
        }
    }

    std::vector<Item> ranked;
    ranked.reserve(heap.size());
    while (!heap.empty()) {
        ranked.push_back(heap.top());
        heap.pop();
    }
    std::sort(ranked.begin(), ranked.end(), [](const Item& a, const Item& b) { return a.first > b.first; });

    results.reserve(ranked.size());
    for (const auto& [score, id] : ranked) {
        SearchResult r;
        if (lookup_verse(id, r)) {
            r.score = score;
            results.push_back(std::move(r));
        }
    }
    return results;
}

} // namespace miqurecitation
