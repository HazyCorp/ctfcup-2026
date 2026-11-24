#include "http.hpp"
#include "store.hpp"

#include <csignal>
#include <cstdlib>
#include <string>
#include <thread>
#include <chrono>

static int64_t ttl_ms(const Request &req) {
    auto it = req.query.find("ttl");
    if (it == req.query.end()) {
        return 0;
    }
    long secs = std::atol(it->second.c_str());
    if (secs < 0) {
        secs = 0;
    }
    return (int64_t)secs * 1000;
}

static Response text_response(int status, const std::string &text) {
    Response r;
    r.status = status;
    r.content_type = "text/plain";
    r.body = text;
    return r;
}

static bool valid_key(const std::string &key) {
    return !key.empty() && key.size() <= 512;
}

int main() {
    std::signal(SIGPIPE, SIG_IGN);
    const char *port_env = std::getenv("PORT");
    int port = port_env ? std::atoi(port_env) : 8080;
    if (port <= 0 || port > 65535) {
        port = 8080;
    }
    const char *max_env = std::getenv("WS_KV_MAX");
    size_t max_entries = max_env ? (size_t)std::atol(max_env) : 20000;
    if (max_entries == 0) {
        max_entries = 20000;
    }

    Store store(max_entries);
    std::thread([&store]() {
        for (;;) {
            std::this_thread::sleep_for(std::chrono::seconds(1));
            store.sweep();
        }
    }).detach();

    serve_http(port, [&store](const Request &req) -> Response {
        if (req.method == "GET" && req.path == "/health") {
            return text_response(200, "ok");
        }
        if (req.path == "/kv" || req.path == "/kv/nx") {
            auto kit = req.query.find("key");
            if (kit == req.query.end() || !valid_key(kit->second)) {
                return text_response(400, "bad key");
            }
            const std::string &key = kit->second;
            if (req.path == "/kv/nx") {
                if (req.method != "POST") {
                    return text_response(405, "method not allowed");
                }
                bool created = store.put_nx(key, req.body, ttl_ms(req));
                return text_response(200, created ? "1" : "0");
            }
            if (req.method == "GET") {
                std::string value;
                if (!store.get(key, value)) {
                    return text_response(404, "not found");
                }
                Response r;
                r.status = 200;
                r.content_type = "application/octet-stream";
                r.body = value;
                return r;
            }
            if (req.method == "PUT") {
                store.put(key, req.body, ttl_ms(req));
                return text_response(200, "ok");
            }
            if (req.method == "DELETE") {
                if (!store.del(key)) {
                    return text_response(404, "not found");
                }
                Response r;
                r.status = 204;
                r.body = "";
                return r;
            }
            return text_response(405, "method not allowed");
        }
        return text_response(404, "not found");
    });
    return 0;
}
