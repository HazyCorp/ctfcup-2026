#include "store.hpp"

#include <chrono>

namespace {

uint32_t fmix(uint32_t x) {
    x ^= x >> 16;
    x *= 0x7feb352du;
    x ^= x >> 15;
    x *= 0x846ca68bu;
    x ^= x >> 16;
    return x;
}

uint32_t tab(int c) {
    return fmix((uint32_t)c + 0x9e3779b1u);
}

}

uint32_t digest(const std::string &key) {
    uint32_t a = 0;
    uint32_t m = 1;
    for (unsigned char c : key) {
        uint32_t t = tab(c);
        a += t;
        m *= t | 1u;
    }
    uint32_t h = a + fmix(m);
    h ^= (uint32_t)key.size() * 0x27d4eb2du;
    h = fmix(h);
    return h == 0 ? 1u : h;
}

Store::Store(size_t max_entries) : count_(0), max_(max_entries) {}

int64_t Store::now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

Store::Ref Store::find(uint32_t h, const std::string &key) {
    (void)key;
    Ref r{kNone, 0};
    size_t b = h % kBuckets;
    std::vector<Entry> &bucket = table_[b];
    int64_t now = now_ms();
    for (size_t i = 0; i < bucket.size(); ++i) {
        Entry &e = bucket[i];
        if (e.expires_ms > 0 && e.expires_ms <= now) {
            bucket.erase(bucket.begin() + i);
            --count_;
            --i;
            continue;
        }
        if (e.hash == h) {
            r.bucket = b;
            r.index = i;
            return r;
        }
    }
    return r;
}

void Store::insert_locked(uint32_t h, const std::string &key, const std::string &value, int64_t expires_ms) {
    if (count_ >= max_) {
        evict_locked();
    }
    table_[h % kBuckets].push_back(Entry{h, key, value, expires_ms});
    ++count_;
}

void Store::evict_locked() {
    Ref best{kNone, 0};
    int64_t best_exp = 0;
    for (size_t b = 0; b < kBuckets; ++b) {
        std::vector<Entry> &bucket = table_[b];
        for (size_t i = 0; i < bucket.size(); ++i) {
            int64_t e = bucket[i].expires_ms;
            if (e <= 0) {
                continue;
            }
            if (best.bucket == kNone || e < best_exp) {
                best.bucket = b;
                best.index = i;
                best_exp = e;
            }
        }
    }
    if (best.bucket != kNone) {
        table_[best.bucket].erase(table_[best.bucket].begin() + best.index);
        --count_;
    }
}

bool Store::get(const std::string &key, std::string &value) {
    std::lock_guard<std::mutex> lock(mu_);
    uint32_t h = digest(key);
    Ref r = find(h, key);
    if (r.bucket == kNone) {
        return false;
    }
    value = table_[r.bucket][r.index].value;
    return true;
}

void Store::put(const std::string &key, const std::string &value, int64_t ttl_ms) {
    std::lock_guard<std::mutex> lock(mu_);
    uint32_t h = digest(key);
    int64_t exp = ttl_ms > 0 ? now_ms() + ttl_ms : 0;
    Ref r = find(h, key);
    if (r.bucket != kNone) {
        table_[r.bucket][r.index].value = value;
        table_[r.bucket][r.index].expires_ms = exp;
        return;
    }
    insert_locked(h, key, value, exp);
}

bool Store::put_nx(const std::string &key, const std::string &value, int64_t ttl_ms) {
    std::lock_guard<std::mutex> lock(mu_);
    uint32_t h = digest(key);
    Ref r = find(h, key);
    if (r.bucket != kNone) {
        return false;
    }
    int64_t exp = ttl_ms > 0 ? now_ms() + ttl_ms : 0;
    insert_locked(h, key, value, exp);
    return true;
}

bool Store::del(const std::string &key) {
    std::lock_guard<std::mutex> lock(mu_);
    uint32_t h = digest(key);
    Ref r = find(h, key);
    if (r.bucket == kNone) {
        return false;
    }
    table_[r.bucket].erase(table_[r.bucket].begin() + r.index);
    --count_;
    return true;
}

void Store::sweep() {
    std::lock_guard<std::mutex> lock(mu_);
    int64_t now = now_ms();
    for (size_t b = 0; b < kBuckets; ++b) {
        std::vector<Entry> &bucket = table_[b];
        for (size_t i = 0; i < bucket.size();) {
            if (bucket[i].expires_ms > 0 && bucket[i].expires_ms <= now) {
                bucket.erase(bucket.begin() + i);
                --count_;
            } else {
                ++i;
            }
        }
    }
}

size_t Store::count() {
    std::lock_guard<std::mutex> lock(mu_);
    return count_;
}
