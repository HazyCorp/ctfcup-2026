#pragma once

#include <functional>
#include <map>
#include <string>

struct Request {
    std::string method;
    std::string path;
    std::map<std::string, std::string> query;
    std::map<std::string, std::string> headers;
    std::string body;
};

struct Response {
    int status = 200;
    std::string content_type = "application/octet-stream";
    std::string body;
};

typedef std::function<Response(const Request &)> Handler;

std::string pct_decode(const std::string &in);
void serve_http(int port, Handler handler);
