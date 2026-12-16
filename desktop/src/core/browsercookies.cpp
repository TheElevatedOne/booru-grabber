#include "core/browsercookies.hpp"

#include <glib.h>
#include <glib/gstdio.h>
#include <nettle/aes.h>
#include <nettle/cbc.h>
#include <nettle/gcm.h>
#include <nettle/pbkdf2.h>
#include <sqlite3.h>

#include <algorithm>
#include <cstring>
#include <ctime>
#include <functional>
#include <map>
#include <nlohmann/json.hpp>

#include "core/logger.hpp"
#include "core/settings.hpp"

#ifdef _WIN32
#include <windows.h>
#include <wincrypt.h>
#include <dpapi.h>
#elif defined(BG_HAVE_LIBSECRET)
#include <libsecret/secret.h>
#endif

namespace bg {

namespace {

struct Kind {
    const char* key;
    const char* name;
    bool chromium;
    const char* dir;      // Linux: under ~/.config (Chromium) or ~ (Firefox); Windows: under %LOCALAPPDATA% / %APPDATA%
    const char* keyring;  // Linux libsecret "application" of Chromium-based browsers
};

#ifdef _WIN32
const Kind kKinds[] = {
    {"chrome", "Chrome", true, "Google\\Chrome\\User Data", ""},
    {"chromium", "Chromium", true, "Chromium\\User Data", ""},
    {"brave", "Brave", true, "BraveSoftware\\Brave-Browser\\User Data", ""},
    {"vivaldi", "Vivaldi", true, "Vivaldi\\User Data", ""},
    {"edge", "Edge", true, "Microsoft\\Edge\\User Data", ""},
    {"firefox", "Firefox", false, "Mozilla\\Firefox", ""},
    {"librewolf", "LibreWolf", false, "librewolf", ""},
    {"zen", "Zen", false, "zen", ""},
    {"floorp", "Floorp", false, "Floorp", ""},
    {"waterfox", "Waterfox", false, "Waterfox", ""},
};
#else
const Kind kKinds[] = {
    {"chrome", "Chrome", true, "google-chrome", "chrome"},
    {"chromium", "Chromium", true, "chromium", "chromium"},
    {"brave", "Brave", true, "BraveSoftware/Brave-Browser", "brave"},
    {"vivaldi", "Vivaldi", true, "vivaldi", "vivaldi"},
    {"edge", "Edge", true, "microsoft-edge", "microsoft-edge"},
    {"firefox", "Firefox", false, ".mozilla/firefox", ""},
    {"firefox", "Firefox", false, ".config/mozilla/firefox", ""},
    {"firefox", "Firefox (Flatpak)", false, ".var/app/org.mozilla.firefox/.mozilla/firefox", ""},
    {"librewolf", "LibreWolf", false, ".librewolf", ""},
    {"zen", "Zen", false, ".zen", ""},
    {"floorp", "Floorp", false, ".floorp", ""},
    {"waterfox", "Waterfox", false, ".waterfox", ""},
};
#endif

std::string kindRoot(const Kind& k) {
#ifdef _WIN32
    const char* base = g_getenv(k.chromium ? "LOCALAPPDATA" : "APPDATA");
    return base ? buildPath(base, k.dir) : "";
#else
    return k.chromium ? buildPath(g_get_user_config_dir(), k.dir) : buildPath(g_get_home_dir(), k.dir);
#endif
}

std::string chromiumCookieFile(const std::string& profileDir) {
    for(const char* rel : {"Network/Cookies", "Cookies"}) {
        std::string f = buildPath(profileDir, rel);
        if(fileExists(f)) return f;
    }
    return "";
}

void addChromiumProfiles(const Kind& k, std::vector<BrowserProfile>& out) {
    std::string root = kindRoot(k);
    if(root.empty() || !isDir(root)) return;
    nlohmann::json names;
    if(auto st = readFile(buildPath(root, "Local State"))) {
        auto j = nlohmann::json::parse(*st, nullptr, false);
        if(j.is_object() && j.contains("profile") && j["profile"].contains("info_cache")) names = j["profile"]["info_cache"];
    }
    StringList dirs = listDir(root, true, false);
    std::sort(dirs.begin(), dirs.end(), [](const std::string& a, const std::string& b) {
        return (a == "Default") != (b == "Default") ? a == "Default" : a < b;
    });
    for(auto& d : dirs) {
        if(d != "Default" && !startsWith(d, "Profile ")) continue;
        std::string dir = buildPath(root, d);
        if(chromiumCookieFile(dir).empty()) continue;
        BrowserProfile p;
        p.id = std::string(k.key) + ":" + d;
        p.browser = k.name;
        p.name = names.is_object() && names.contains(d) && names[d].contains("name") && names[d]["name"].is_string()
                     ? names[d]["name"].get<std::string>() + " (" + d + ")"
                     : d;
        p.dir = dir;
        out.push_back(p);
    }
}

void addFirefoxProfiles(const Kind& k, std::vector<BrowserProfile>& out) {
    std::string root = kindRoot(k);
    if(root.empty() || !fileExists(buildPath(root, "profiles.ini"))) return;
    IniFile ini;
    ini.load(buildPath(root, "profiles.ini"));
    std::map<std::string, StringMap> sections;
    for(auto& [key, v] : ini.values) {
        auto slash = key.find('/');
        if(slash == std::string::npos || !startsWith(key, "Profile")) continue;
        sections[key.substr(0, slash)][key.substr(slash + 1)] = v.str();
    }
    for(auto& [sec, s] : sections) {
        std::string path = s["Path"];
        if(path.empty()) continue;
        std::string dir = s["IsRelative"] == "0" ? path : buildPath(root, path);
        if(!fileExists(buildPath(dir, "cookies.sqlite"))) continue;
        BrowserProfile p;
        p.id = std::string(k.key) + ":" + path.substr(path.find_last_of("/\\") + 1);
        p.browser = k.name;
        p.name = s["Name"].empty() ? path : s["Name"];
        p.dir = dir;
        out.push_back(p);
    }
}

const Kind* kindOf(const std::string& id) {
    std::string key = id.substr(0, id.find(':'));
    for(auto& k : kKinds)
        if(key == k.key) return &k;
    return nullptr;
}

// A copy of the database (and its write-ahead log), so a running browser's lock doesn't matter
struct DbCopy {
    std::string dir, path;
    std::string error;
    explicit DbCopy(const std::string& file) {
        dir = buildPath(tempDir(), "bg-cookies-" + uuid());
        mkpath(dir);
        path = buildPath(dir, "cookies.db");
        auto data = readFile(file);
        if(!data) {
            error = "Cannot read " + file + " (close the browser and try again)";
            return;
        }
        writeFile(path, *data);
        if(auto wal = readFile(file + "-wal")) writeFile(path + "-wal", *wal);
    }
    ~DbCopy() {
        removeFile(path + "-wal");
        removeFile(path + "-shm");
        removeFile(path);
        g_rmdir(dir.c_str());
    }
};

struct RawCookie {
    std::string host, name, value, path;
    std::string encrypted;
};

bool domainMatches(std::string host, const std::string& base) {
    if(startsWith(host, ".")) host = host.substr(1);
    return host == base || endsWith(host, "." + base);
}

std::string sha256(const std::string& data) {
    GChecksum* c = g_checksum_new(G_CHECKSUM_SHA256);
    g_checksum_update(c, (const guchar*)data.data(), (gssize)data.size());
    guint8 out[32];
    gsize len = sizeof out;
    g_checksum_get_digest(c, out, &len);
    g_checksum_free(c);
    return std::string((const char*)out, len);
}

#ifndef _WIN32
// Chromium on Linux: PBKDF2-SHA1(password, "saltysalt", 1 iteration) → AES-128-CBC with an IV of spaces
bool decryptCbc(const std::string& password, const std::string& data, std::string& out) {
    uint8_t key[16];
    const std::string salt = "saltysalt";
    pbkdf2_hmac_sha1(password.size(), (const uint8_t*)password.data(), 1, salt.size(), (const uint8_t*)salt.data(), sizeof key, key);
    if(data.empty() || data.size() % 16 != 0) return false;
    struct aes128_ctx ctx;
    aes128_set_decrypt_key(&ctx, key);
    uint8_t iv[16];
    memset(iv, ' ', sizeof iv);
    std::string plain(data.size(), '\0');
    cbc_decrypt(&ctx, (nettle_cipher_func*)aes128_decrypt, 16, iv, data.size(), (uint8_t*)plain.data(), (const uint8_t*)data.data());
    unsigned pad = (unsigned char)plain.back();
    if(pad < 1 || pad > 16 || pad > plain.size()) return false;
    for(size_t i = plain.size() - pad; i < plain.size(); i++)
        if((unsigned char)plain[i] != pad) return false;
    plain.resize(plain.size() - pad);
    out = plain;
    return true;
}

std::string keyringPassword(const Kind& k) {
#ifdef BG_HAVE_LIBSECRET
    for(const char* schemaName : {"chrome_libsecret_os_crypt_password_v2", "chrome_libsecret_os_crypt_password_v1"}) {
        SecretSchema schema = {schemaName, SECRET_SCHEMA_DONT_MATCH_NAME, {{"application", SECRET_SCHEMA_ATTRIBUTE_STRING}, {nullptr, (SecretSchemaAttributeType)0}}};
        GError* err = nullptr;
        gchar* pw = secret_password_lookup_sync(&schema, nullptr, &err, "application", k.keyring, nullptr);
        if(err) g_error_free(err);
        if(pw) {
            std::string s = pw;
            secret_password_free(pw);
            return s;
        }
    }
#else
    (void)k;
#endif
    return "";
}
#else
// Chromium on Windows: the AES-256 key in "Local State", protected with DPAPI for this Windows user
std::string windowsChromiumKey(const std::string& userData, std::string& error) {
    auto st = readFile(buildPath(userData, "Local State"));
    if(!st) {
        error = "No \"Local State\" file";
        return "";
    }
    auto j = nlohmann::json::parse(*st, nullptr, false);
    if(!j.is_object() || !j.contains("os_crypt") || !j["os_crypt"].contains("encrypted_key")) {
        error = "No cookie key in \"Local State\"";
        return "";
    }
    std::string enc = base64Decode(j["os_crypt"]["encrypted_key"].get<std::string>());
    if(!startsWith(enc, "DPAPI")) {
        error = "Unknown cookie key format";
        return "";
    }
    enc = enc.substr(5);
    DATA_BLOB in{(DWORD)enc.size(), (BYTE*)enc.data()}, outBlob{0, nullptr};
    if(!CryptUnprotectData(&in, nullptr, nullptr, nullptr, nullptr, 0, &outBlob)) {
        error = "Windows could not unlock the browser's cookie key";
        return "";
    }
    std::string key((const char*)outBlob.pbData, outBlob.cbData);
    LocalFree(outBlob.pbData);
    return key;
}

bool decryptGcm(const std::string& key, const std::string& data, std::string& out) {
    // nonce (12) + ciphertext + tag (16)
    if(key.size() != 32 || data.size() < 12 + 16) return false;
    struct gcm_aes256_ctx ctx;
    gcm_aes256_set_key(&ctx, (const uint8_t*)key.data());
    gcm_aes256_set_iv(&ctx, 12, (const uint8_t*)data.data());
    size_t len = data.size() - 12 - 16;
    out.assign(len, '\0');
    gcm_aes256_decrypt(&ctx, len, (uint8_t*)out.data(), (const uint8_t*)data.data() + 12);
    return true;
}
#endif

std::string chromiumUserAgent(const std::string& userData, const Kind& k) {
    auto v = readFile(buildPath(userData, "Last Version"));
    std::string major = v ? trim(*v).substr(0, trim(*v).find('.')) : "";
    if(major.empty() || toInt(major, 0) < 80) return "";
#ifdef _WIN32
    std::string platform = "Windows NT 10.0; Win64; x64";
#else
    std::string platform = "X11; Linux x86_64";
#endif
    std::string ua = "Mozilla/5.0 (" + platform + ") AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + major + ".0.0.0 Safari/537.36";
    if(std::string(k.key) == "edge") ua += " Edg/" + major + ".0.0.0";
    return ua;
}

std::string firefoxUserAgent(const std::string& profileDir) {
    IniFile ini;
    if(!ini.load(buildPath(profileDir, "compatibility.ini"))) return "";
    auto it = ini.values.find("Compatibility/LastVersion");
    if(it == ini.values.end()) return "";
    std::string v = it->second.str();  // "140.0.4_20250101000000/20250101000000"
    StringList parts = split(v.substr(0, v.find('_')), '.');
    if(parts.empty() || toInt(parts[0], 0) < 60) return "";  // a fork's own version (Zen 1.x): unknown Firefox version
    std::string rv = parts[0] + ".0";
#ifdef _WIN32
    std::string platform = "Windows NT 10.0; Win64; x64";
#else
    std::string platform = "X11; Linux x86_64";
#endif
    return "Mozilla/5.0 (" + platform + "; rv:" + rv + ") Gecko/20100101 Firefox/" + rv;
}

bool query(sqlite3* db, const std::string& sql, const std::function<void(sqlite3_stmt*)>& row) {
    sqlite3_stmt* st = nullptr;
    if(sqlite3_prepare_v2(db, sql.c_str(), -1, &st, nullptr) != SQLITE_OK) return false;
    while(sqlite3_step(st) == SQLITE_ROW) row(st);
    sqlite3_finalize(st);
    return true;
}

std::string column(sqlite3_stmt* st, int i) {
    const void* b = sqlite3_column_blob(st, i);
    int n = sqlite3_column_bytes(st, i);
    return b ? std::string((const char*)b, (size_t)n) : "";
}

}  // namespace

std::vector<BrowserProfile> findBrowserProfiles() {
    std::vector<BrowserProfile> out;
    for(auto& k : kKinds) {
        if(k.chromium)
            addChromiumProfiles(k, out);
        else
            addFirefoxProfiles(k, out);
    }
    return out;
}

BrowserSession readBrowserCookies(const std::string& id, const std::string& host) {
    BrowserSession s;
    const Kind* kind = kindOf(id);
    if(!kind) {
        s.error = "Unknown browser: " + id;
        return s;
    }
    BrowserProfile profile;
    bool found = false;
    for(auto& p : findBrowserProfiles()) {
        if(p.id == id || (id.find(':') == std::string::npos && startsWith(p.id, id + ":"))) {
            profile = p;
            found = true;
            break;
        }
    }
    if(!found) {
        s.error = std::string("No ") + kind->name + " profile found" + (id.find(':') == std::string::npos ? "" : ": " + id);
        return s;
    }
    std::string base = baseDomain(host);
    std::string file = kind->chromium ? chromiumCookieFile(profile.dir) : buildPath(profile.dir, "cookies.sqlite");
    DbCopy copy(file);
    if(!copy.error.empty()) {
        s.error = copy.error;
        return s;
    }
    sqlite3* db = nullptr;
    if(sqlite3_open_v2(copy.path.c_str(), &db, SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK) {
        s.error = "Cannot open the cookie database of " + profile.label();
        if(db) sqlite3_close(db);
        return s;
    }
    std::vector<RawCookie> raw;
    int64_t now = (int64_t)time(nullptr);
    if(kind->chromium) {
        int version = 0;
        query(db, "SELECT value FROM meta WHERE key='version'", [&](sqlite3_stmt* st) { version = (int)toInt(column(st, 0), 0); });
        // expires_utc: microseconds since 1601, 0 for session cookies
        query(db, "SELECT host_key, name, value, path, encrypted_value, expires_utc FROM cookies", [&](sqlite3_stmt* st) {
            RawCookie c{column(st, 0), column(st, 1), column(st, 2), column(st, 3), column(st, 4)};
            int64_t exp = sqlite3_column_int64(st, 5);
            if(exp != 0 && exp / 1000000 - 11644473600LL < now) return;
            if(domainMatches(c.host, base)) raw.push_back(c);
        });
        sqlite3_close(db);
        int failed = 0, appBound = 0;
#ifdef _WIN32
        std::string key;
        std::string root = dirName(profile.dir);
        bool needKey = std::any_of(raw.begin(), raw.end(), [](const RawCookie& c) { return startsWith(c.encrypted, "v10"); });
        if(needKey) {
            key = windowsChromiumKey(root, s.error);
            if(key.empty()) return s;
        }
#else
        std::string keyring;
        bool keyringRead = false;
#endif
        for(auto& c : raw) {
            if(c.encrypted.empty()) continue;
            std::string prefix = c.encrypted.substr(0, 3), plain;
            bool ok = false;
#ifdef _WIN32
            if(prefix == "v20") {
                appBound++;
                c.value.clear();
                continue;
            }
            ok = prefix == "v10" && decryptGcm(key, c.encrypted.substr(3), plain);
#else
            if(prefix == "v11" && !keyringRead) {
                keyring = keyringPassword(*kind);
                keyringRead = true;
            }
            if(prefix == "v10") ok = decryptCbc("peanuts", c.encrypted.substr(3), plain);
            if(prefix == "v11") ok = (!keyring.empty() && decryptCbc(keyring, c.encrypted.substr(3), plain)) || decryptCbc("", c.encrypted.substr(3), plain);
#endif
            // Newer databases start the value with SHA-256 of the cookie's domain
            if(ok && version >= 24) {
                if(plain.size() >= 32 && plain.compare(0, 32, sha256(c.host)) == 0)
                    plain = plain.substr(32);
                else
                    ok = false;
            }
            if(ok) {
                c.value = plain;
            } else {
                failed++;
                c.value.clear();
            }
        }
        if(appBound > 0 && appBound == (int)raw.size()) {
            s.error = profile.browser + " protects its cookies so other programs can't read them (app-bound encryption). "
                      "Use Firefox, the built-in browser window, or export a HAR file instead.";
            return s;
        }
        if(failed > 0 && failed == (int)raw.size()) {
            s.error = "Could not decrypt the cookies of " + profile.label() +
#ifdef _WIN32
                      "";
#else
                      " (its key wasn't found in the system keyring; KWallet isn't supported).";
#endif
            return s;
        }
        if(failed + appBound > 0) log("Could not decrypt " + std::to_string(failed + appBound) + " cookies of " + profile.label(), LogLevel::Warning);
        s.userAgent = chromiumUserAgent(dirName(profile.dir), *kind);
    } else {
        query(db, "SELECT host, name, value, path, expiry FROM moz_cookies", [&](sqlite3_stmt* st) {
            RawCookie c{column(st, 0), column(st, 1), column(st, 2), column(st, 3), ""};
            int64_t exp = sqlite3_column_int64(st, 4);
            if(exp > 100000000000LL) exp /= 1000;  // milliseconds in newer versions
            if(exp != 0 && exp < now) return;
            if(domainMatches(c.host, base)) raw.push_back(c);
        });
        sqlite3_close(db);
        s.userAgent = firefoxUserAgent(profile.dir);
    }
    // Cookies of the site's own domain win over same-named ones of its subdomains
    std::sort(raw.begin(), raw.end(), [&](const RawCookie& a, const RawCookie& b) { return a.host.size() > b.host.size(); });
    std::map<std::string, std::string> byName;
    for(auto& c : raw)
        if(!c.value.empty()) byName[c.name] = c.name + "=" + c.value + "; Domain=." + base + "; Path=" + (c.path.empty() ? "/" : c.path);
    for(auto& [n, c] : byName) s.cookies.push_back(c);
    if(s.cookies.empty()) s.error = "No cookies for " + base + " in " + profile.label() + ". Open the site in that browser first.";
    return s;
}

}  // namespace bg
