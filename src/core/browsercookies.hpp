#pragma once
// Reads a site's cookies straight from a browser installed on this computer, so signing in or passing a
// Cloudflare check in the browser is enough (no HAR or cookies.txt export):
// - Firefox and its forks (LibreWolf, Zen, Floorp, Waterfox): cookies.sqlite, not encrypted
// - Chromium-based browsers (Chromium, Chrome, Brave, Vivaldi, Edge, Opera):
//   Linux: "v10"/"v11" AES-128-CBC with the key from the system keyring (libsecret), or the built-in one
//   Windows: "v10" AES-256-GCM with the key in "Local State" protected by DPAPI. Chrome, Brave and Edge 127+
//   use app-bound encryption ("v20") that other programs cannot read: those report an error.
// The browser's User-Agent is rebuilt from its version, because Cloudflare ties clearance cookies to it.

#include <string>
#include <vector>

#include "core/browsersession.hpp"

namespace bg {

struct BrowserProfile {
    std::string id;       // "chromium:Default", "firefox:abcd.default-release" (stable, for settings and the CLI)
    std::string browser;  // "Chromium", "Firefox"...
    std::string name;     // the profile's name in the browser
    std::string dir;      // profile directory
    std::string label() const { return browser + " – " + name; }
};

// Browser profiles found on this computer, with cookies
std::vector<BrowserProfile> findBrowserProfiles();
// Cookies for the site's domain and its subdomains, and the browser's User-Agent.
// id: a profile id, or only a browser key ("chromium", "firefox") for its first profile.
BrowserSession readBrowserCookies(const std::string& id, const std::string& host);

}  // namespace bg
