// Browser session import: base domains, HAR captures and cookies.txt files
#include <catch2/catch_test_macros.hpp>

#include <glib.h>
#include <glib/gstdio.h>

#include "core/browsersession.hpp"
#include "core/util.hpp"

using namespace bg;

static std::string tempFile(const std::string& name, const std::string& data) {
    std::string path = std::string(g_get_tmp_dir()) + "/booru-grabber-test-" + name;
    REQUIRE(g_file_set_contents(path.c_str(), data.c_str(), (gssize)data.size(), nullptr));
    return path;
}

TEST_CASE("Base domains") {
    CHECK(baseDomain("api.rule34.xxx") == "rule34.xxx");
    CHECK(baseDomain("www.furaffinity.net") == "furaffinity.net");
    CHECK(baseDomain("pawchive.pw") == "pawchive.pw");
    CHECK(baseDomain("www.example.co.uk") == "example.co.uk");
    CHECK(baseDomain("www.newgrounds.com/art") == "newgrounds.com");
}

TEST_CASE("Sessions from HAR captures") {
    std::string har = R"({"log":{"entries":[
        {"request":{"url":"https://rule34.xxx/index.php","headers":[
            {"name":"User-Agent","value":"Old/1.0"},{"name":"Cookie","value":"cf_clearance=old; gdpr=1"}]}},
        {"request":{"url":"https://other.example/","headers":[{"name":"Cookie","value":"secret=1"}]}},
        {"request":{"url":"https://ac.rule34.xxx/autocomplete","headers":[
            {"name":"user-agent","value":"Firefox/161.0"},{"name":"cookie","value":"cf_clearance=new"}]}}]}})";
    std::string path = tempFile("session.har", har);
    BrowserSession s = readBrowserSession(path, "api.rule34.xxx");
    CHECK(s.error.empty());
    CHECK(s.userAgent == "Firefox/161.0");
    CHECK(s.cookies == StringList{"cf_clearance=new; Domain=.rule34.xxx", "gdpr=1; Domain=.rule34.xxx"});

    BrowserSession none = readBrowserSession(path, "www.furaffinity.net");
    CHECK(!none.error.empty());
    g_remove(path.c_str());
}

TEST_CASE("Sessions from cookies.txt") {
    std::string txt = "# Netscape HTTP Cookie File\n"
                      ".furaffinity.net\tTRUE\t/\tTRUE\t0\ta\t123\n"
                      "#HttpOnly_www.furaffinity.net\tFALSE\t/\tTRUE\t0\tb\t456\n"
                      ".example.com\tTRUE\t/\tFALSE\t0\tc\t789\n";
    std::string path = tempFile("cookies.txt", txt);
    BrowserSession s = readBrowserSession(path, "www.furaffinity.net");
    CHECK(s.error.empty());
    CHECK(s.userAgent.empty());
    CHECK(s.cookies == StringList{"a=123; Domain=.furaffinity.net", "b=456; Domain=.furaffinity.net"});
    g_remove(path.c_str());
}
