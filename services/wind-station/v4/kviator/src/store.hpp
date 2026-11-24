#pragma once

#include <cstddef>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

struct Entry {
    uint32_t hash;
    std::string key;
    std::string value;
    int64_t expires_ms;
};

uint32_t digest(const std::string &key);

class Store {
public:
    explicit Store(size_t max_entries);

    bool get(const std::string &key, std::string &value);
    void put(const std::string &key, const std::string &value, int64_t ttl_ms);
    bool put_nx(const std::string &key, const std::string &value, int64_t ttl_ms);
    bool del(const std::string &key);
    void sweep();
    size_t count();

private:
    struct Ref {
        size_t bucket;
        size_t index;
    };

    static const size_t kBuckets = 65536;
    static const size_t kNone = (size_t)-1;

    static int64_t now_ms();
    Ref find(uint32_t h, const std::string &key);
    void evict_locked();
    void insert_locked(uint32_t h, const std::string &key, const std::string &value, int64_t expires_ms);

    std::vector<Entry> table_[kBuckets];
    size_t count_;
    size_t max_;
    std::mutex mu_;
};
