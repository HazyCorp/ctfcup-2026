#include "http.hpp"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>

#include <cctype>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <thread>

static const size_t kMaxHeaders = 65536;
static const size_t kMaxBody = 8388608;
static const int kBacklog = 256;

std::string pct_decode(const std::string &in) {
    std::string out;
    out.reserve(in.size());
    for (size_t i = 0; i < in.size(); ++i) {
        if (in[i] == '%' && i + 2 < in.size()) {
            int hi = in[i + 1];
            int lo = in[i + 2];
            if (std::isxdigit(hi) && std::isxdigit(lo)) {
                out.push_back((char)std::strtol(std::string(&in[i + 1], 2).c_str(), nullptr, 16));
                i += 2;
                continue;
            }
        }
        if (in[i] == '+') {
            out.push_back(' ');
        } else {
            out.push_back(in[i]);
        }
    }
    return out;
}

static std::string lower(const std::string &s) {
    std::string r = s;
    for (char &c : r) {
        c = (char)std::tolower((unsigned char)c);
    }
    return r;
}

static void parse_query(const std::string &qs, std::map<std::string, std::string> &out) {
    size_t pos = 0;
    while (pos < qs.size()) {
        size_t amp = qs.find('&', pos);
        if (amp == std::string::npos) {
            amp = qs.size();
        }
        std::string pair = qs.substr(pos, amp - pos);
        size_t eq = pair.find('=');
        if (eq == std::string::npos) {
            out[pct_decode(pair)] = "";
        } else {
            out[pct_decode(pair.substr(0, eq))] = pct_decode(pair.substr(eq + 1));
        }
        pos = amp + 1;
    }
}

static const char *status_text(int code) {
    switch (code) {
        case 200: return "OK";
        case 201: return "Created";
        case 204: return "No Content";
        case 400: return "Bad Request";
        case 401: return "Unauthorized";
        case 403: return "Forbidden";
        case 404: return "Not Found";
        case 405: return "Method Not Allowed";
        case 409: return "Conflict";
        case 413: return "Payload Too Large";
        case 500: return "Internal Server Error";
        default: return "Unknown";
    }
}

static bool read_until_headers(int fd, std::string &buf) {
    char tmp[4096];
    while (buf.find("\r\n\r\n") == std::string::npos) {
        ssize_t n = recv(fd, tmp, sizeof(tmp), 0);
        if (n <= 0) {
            return false;
        }
        buf.append(tmp, (size_t)n);
        if (buf.size() > kMaxHeaders) {
            return false;
        }
    }
    return true;
}

static void handle_conn(int fd, Handler &handler) {
    std::string buf;
    if (!read_until_headers(fd, buf)) {
        close(fd);
        return;
    }
    size_t hdr_end = buf.find("\r\n\r\n");
    std::string head = buf.substr(0, hdr_end);
    std::string rest = buf.substr(hdr_end + 4);

    Request req;
    size_t line_end = head.find("\r\n");
    std::string request_line = head.substr(0, line_end == std::string::npos ? head.size() : line_end);
    {
        char m[16], p[4096], v[16];
        if (std::sscanf(request_line.c_str(), "%15s %4095s %15s", m, p, v) < 2) {
            close(fd);
            return;
        }
        req.method = m;
        std::string target = p;
        size_t q = target.find('?');
        if (q == std::string::npos) {
            req.path = target;
        } else {
            req.path = target.substr(0, q);
            parse_query(target.substr(q + 1), req.query);
        }
    }
    size_t pos = (line_end == std::string::npos) ? head.size() : line_end + 2;
    long content_length = 0;
    while (pos < head.size()) {
        size_t e = head.find("\r\n", pos);
        if (e == std::string::npos) {
            e = head.size();
        }
        std::string line = head.substr(pos, e - pos);
        size_t colon = line.find(':');
        if (colon != std::string::npos) {
            std::string name = lower(line.substr(0, colon));
            size_t vs = colon + 1;
            while (vs < line.size() && line[vs] == ' ') {
                ++vs;
            }
            req.headers[name] = line.substr(vs);
            if (name == "content-length") {
                content_length = std::atol(req.headers[name].c_str());
            }
        }
        pos = e + 2;
    }
    if (content_length > (long)kMaxBody) {
        Response r;
        r.status = 413;
        r.content_type = "text/plain";
        r.body = "too large";
        std::string out = "HTTP/1.1 413 Payload Too Large\r\nContent-Length: 9\r\nConnection: close\r\n\r\ntoo large";
        (void)!write(fd, out.data(), out.size());
        close(fd);
        return;
    }
    while ((long)rest.size() < content_length) {
        char tmp[4096];
        ssize_t n = recv(fd, tmp, sizeof(tmp), 0);
        if (n <= 0) {
            close(fd);
            return;
        }
        rest.append(tmp, (size_t)n);
    }
    req.body = rest.substr(0, (size_t)content_length);

    Response res;
    try {
        res = handler(req);
    } catch (...) {
        res.status = 500;
        res.content_type = "text/plain";
        res.body = "error";
    }
    char prefix[256];
    int plen = std::snprintf(prefix, sizeof(prefix),
                             "HTTP/1.1 %d %s\r\nContent-Type: %s\r\nContent-Length: %zu\r\nConnection: close\r\n\r\n",
                             res.status, status_text(res.status), res.content_type.c_str(), res.body.size());
    std::string out(prefix, (size_t)plen);
    out.append(res.body);
    size_t off = 0;
    while (off < out.size()) {
        ssize_t n = write(fd, out.data() + off, out.size() - off);
        if (n <= 0) {
            break;
        }
        off += (size_t)n;
    }
    close(fd);
}

void serve_http(int port, Handler handler) {
    int srv = socket(AF_INET, SOCK_STREAM, 0);
    int one = 1;
    setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    sockaddr_in addr;
    std::memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = INADDR_ANY;
    addr.sin_port = htons((uint16_t)port);
    if (bind(srv, (sockaddr *)&addr, sizeof(addr)) != 0) {
        std::fprintf(stderr, "kviator: bind failed: %s\n", std::strerror(errno));
        std::exit(1);
    }
    listen(srv, kBacklog);
    for (;;) {
        int fd = accept(srv, nullptr, nullptr);
        if (fd < 0) {
            continue;
        }
        std::thread(handle_conn, fd, std::ref(handler)).detach();
    }
}
