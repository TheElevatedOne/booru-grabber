#pragma once
// Reads a browser session (cookies and User-Agent) for one site from a file the user exported
// from their own browser, so sites behind sign-ins or Cloudflare challenges work with that session:
// - a HAR capture (Firefox/Chromium devtools → Network → "Save all as HAR"): the Cookie and
//   User-Agent headers of the latest requests to the site's domain
// - a Netscape cookies.txt (browser extensions, yt-dlp/gallery-dl exports): no User-Agent

#include <string>

#include "core/util.hpp"

namespace bg {

struct BrowserSession {
    StringList cookies;     // "name=value; Domain=.example.com", ready for the site's "cookies" setting
    std::string userAgent;  // empty for cookies.txt files
    std::string error;
};

// Base domain shared by the site and its subdomains ("api.rule34.xxx" → "rule34.xxx")
std::string baseDomain(const std::string& host);
BrowserSession readBrowserSession(const std::string& file, const std::string& host);

}  // namespace bg
