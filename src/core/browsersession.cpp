#include "core/browsersession.hpp"

#include <map>

#include <nlohmann/json.hpp>

namespace bg {

std::string baseDomain(const std::string& host) {
    std::string h = toLower(host);
    auto slash = h.find('/');
    if(slash != std::string::npos) h = h.substr(0, slash);
    auto colon = h.find(':');
    if(colon != std::string::npos) h = h.substr(0, colon);
    StringList parts = split(h, '.', true);
    if(parts.size() <= 2) return h;
    // Two-letter second-level labels under a country code (co.uk, com.au) keep three labels
    const std::string& sld = parts[parts.size() - 2];
    bool cc = parts.back().size() == 2 && (sld == "co" || sld == "com" || sld == "net" || sld == "org" || sld == "ne" || sld == "or");
    size_t keep = cc ? 3 : 2;
    StringList tail(parts.end() - (long)keep, parts.end());
    return join(tail, ".");
}

static bool hostMatches(const std::string& requestHost, const std::string& base) {
    std::string h = toLower(requestHost);
    if(!h.empty() && h[0] == '.') h = h.substr(1);
    return h == base || endsWith(h, "." + base);
}

static BrowserSession fromHar(const nlohmann::json& har, const std::string& base) {
    BrowserSession s;
    std::map<std::string, std::string> cookies;  // later requests win
    int matched = 0;
    for(auto& e : har["log"].value("entries", nlohmann::json::array())) {
        auto& req = e["request"];
        if(!req.is_object() || !hostMatches(urlHost(req.value("url", "")), base)) continue;
        matched++;
        for(auto& h : req.value("headers", nlohmann::json::array())) {
            std::string name = toLower(h.value("name", "")), value = h.value("value", "");
            if(name == "user-agent")
                s.userAgent = value;
            else if(name == "cookie")
                for(auto& part : split(value, ';', true)) {
                    std::string p = trim(part);
                    auto eq = p.find('=');
                    if(eq != std::string::npos && eq > 0) cookies[p.substr(0, eq)] = p.substr(eq + 1);
                }
        }
    }
    if(matched == 0) s.error = "The capture has no requests to " + base;
    for(auto& [k, v] : cookies) s.cookies.push_back(k + "=" + v + "; Domain=." + base);
    return s;
}

static BrowserSession fromCookiesTxt(const std::string& data, const std::string& base) {
    BrowserSession s;
    std::map<std::string, std::string> cookies;
    for(auto& raw : split(data, '\n', true)) {
        std::string line = trim(raw);
        if(startsWith(line, "#HttpOnly_")) line = line.substr(10);
        if(line.empty() || line[0] == '#') continue;
        StringList f = split(line, '\t');
        if(f.size() < 7 || !hostMatches(f[0], base)) continue;
        cookies[f[5]] = f[6];
    }
    for(auto& [k, v] : cookies) s.cookies.push_back(k + "=" + v + "; Domain=." + base);
    return s;
}

BrowserSession readBrowserSession(const std::string& file, const std::string& host) {
    BrowserSession s;
    auto data = readFile(file);
    if(!data) {
        s.error = "Cannot read " + file;
        return s;
    }
    std::string base = baseDomain(host);
    std::string head = trim(data->substr(0, 64));
    if(!head.empty() && head[0] == '{') {
        auto har = nlohmann::json::parse(*data, nullptr, false);
        if(har.is_discarded() || !har.contains("log")) {
            s.error = file + " is not a HAR capture";
            return s;
        }
        s = fromHar(har, base);
    } else {
        s = fromCookiesTxt(*data, base);
    }
    if(s.error.empty() && s.cookies.empty()) s.error = "No cookies for " + base + " in " + file;
    return s;
}

}  // namespace bg
