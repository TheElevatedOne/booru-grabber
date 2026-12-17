// A site (e.g. danbooru.donmai.us) using a Source, with its own settings, login and throttling.
#pragma once

#include <functional>
#include <memory>
#include <string>

#include "core/browsersession.hpp"
#include "core/net.hpp"
#include "core/settings.hpp"
#include "core/source.hpp"
#include "core/tags.hpp"

namespace bg {

struct BrowserSession;
class Profile;
class Site;
class Page;

enum class QueryType { Unknown = -1, List = 0, Img = 1, Thumbnail = 2, Details = 3, Retry = 4 };
enum class LoginResult { Success, Error, Impossible, Already };

// Sign-in through a website's own login form, for sites whose form carries a captcha and that have no app sign-in
// (FurAffinity: POST /login with name, pass and a Cloudflare Turnstile token)
struct WebForm {
    std::string path, form, userField, passField, captchaField;
    std::string sessionCookie;  // only exists once signed in
    StringList cookieNames;     // the session's cookies
};
struct WebFormResult {
    bool ok = false;
    bool refused = false;  // the site turned the user name or password down
    std::string message;
    BrowserSession session;
};
// Fills in and sends the form in a browser (the GUI's WebKit)
using WebFormLoginHook = std::function<void(const std::string& baseUrl, const WebForm& form, const std::string& user, const std::string& pass,
                                            std::function<void(const WebFormResult&)> done)>;
void setWebFormLoginHook(WebFormLoginHook hook);

struct RequestOptions {
    std::string pageUrl;       // page the request comes from (referer "page")
    std::string ref;           // "", "preview", "image"
    std::string imagePageUrl;  // details page of the image (referer "details")
    StringMap headers;
    std::string saveTo;
    net::Progress progress;
    bool autoLogin = true;
};

class Login {
public:
    virtual ~Login() = default;
    virtual bool isTestable() const = 0;
    virtual void login(std::function<void(bool)> done) = 0;
    virtual void complementHeaders(StringMap&) {}
    virtual std::string complementUrl(const std::string& url) const { return url; }
    virtual void abort() {}
};

class Site : public std::enable_shared_from_this<Site> {
public:
    enum class LoginStatus { Unknown, Pending, LoggedOut, LoggedIn };

    Site(std::string url, Source* source, Profile* profile);
    ~Site();
    void loadConfig();

    const std::string& url() const { return m_url; }
    const std::string& name() const { return m_name; }
    std::string type() const { return m_source->name(); }
    std::string baseUrl() const;
    // Kemono-style archives search post text, not tags
    bool tagless() const;
    // Every API needs a signed-in account (Pixiv, Nijie…)
    bool requiresLogin() const;
    // The site only works with an account and none was given yet: ask for one as soon as it is picked
    bool needsLoginSetup() const;
    // The website sign-in form of this site's source, if it has one
    const WebForm* webForm() const;
    bool usesWebFormLogin() const;
    // How many tags a search may have in all (0: no blacklist exclusions added); the lowest limits for guests
    int searchTagLimit() const;
    // A download limit ("simultaneous", "throttle_page"…): the site's own setting or defaults.ini, else the value
    // recommended for its source (sites that block fast clients), else the global one from Settings → Saving
    double downloadSetting(const std::string& key) const;
    // The value used when the site has none of its own
    double inheritedDownloadSetting(const std::string& key) const;
    void applyThrottling();
    static const std::map<std::string, double>& globalDownloadDefaults();
    std::string host() const;
    const std::string& userAgent() const { return m_userAgent; }
    Source* source() const { return m_source; }
    // The site's own icon (sites/<Source>/<site>/icon.png), else its source's
    std::string iconPath() const;
    Profile* profile() const { return m_profile; }
    Settings& settings() { return *m_settings; }
    const Settings& settings() const { return *m_settings; }
    std::string setting(const std::string& key, const std::string& def = "") const { return m_settings->get(key, def); }
    TagDatabase& tagDatabase() { return *m_tagDatabase; }
    const std::string& configDir() const { return m_configDir; }
    const std::string& dataDir() const { return m_dataDir; }

    // Network
    std::shared_ptr<net::Reply> get(const std::string& url, QueryType type, net::Callback cb, RequestOptions opts = {});
    // Holds back this site's file downloads (rate limit)
    void pauseDownloads(int ms) {
        m_scheduler.pause((int)QueryType::Img, ms);
        m_scheduler.pause((int)QueryType::Retry, ms);
    }
    std::shared_ptr<net::Reply> post(const std::string& url, const std::string& body, const std::string& contentType, QueryType type,
                                     net::Callback cb, RequestOptions opts = {});
    std::string fixUrl(const std::string& url, const std::string& old = "") const;
    std::string fixLoginUrl(const std::string& url) const;
    SiteInfo info() const;
    StringMap requestHeaders() const;  // custom headers + User-Agent
    void clearCookies();
    // Uses the cookies and User-Agent of the user's browser (HAR capture or cookies.txt) for this site.
    // Returns an error message, or "" on success.
    std::string importBrowserSession(const std::string& file, int* cookieCount = nullptr);
    // Cookies (and User-Agent) read from a browser, a file or the built-in browser window; "" or an error
    std::string importSession(const BrowserSession& session, const std::string& from, int* cookieCount = nullptr);

    // APIs
    const std::vector<Api*>& apis() const { return m_apis; }
    std::vector<Api*> loggedInApis() const;
    Api* firstValidApi() const;
    Api* detailsApi() const;
    Api* fullDetailsApi() const;
    Api* tagsApi() const;
    Api* tagTypesApi() const;
    const ApiEndpoint* endpoint(const std::string& name) const;

    // Login
    Auth* auth() const { return m_auth.get(); }
    void login(bool force = false, std::function<void(LoginResult)> done = nullptr);
    bool isLoggedIn(bool unknown = false, bool pending = false) const;
    LoginStatus loginStatus() const { return m_loginStatus; }
    bool canTestLogin() const;
    bool hasCredentials() const;  // the user set a login, key or token for this site
    void setAutoLogin(bool a) { m_autoLogin = a; }
    bool autoLogin() const { return m_autoLogin; }

    // Tag types loading (for sources that need them)
    void loadTagTypes(std::function<void(bool)> done);

    Signal<LoginResult> loggedIn;
    Signal<> configChanged;

private:
    net::Request makeRequest(std::string url, const RequestOptions& opts);
    // Header values "meta:<name>@<path>" (a page's <meta> content) and "token:<key>@<path>" (JSON key of a POST
    // answer, e.g. ArtStation's CSRF token) are fetched first, then send runs; values are kept 15 minutes
    std::shared_ptr<net::Reply> resolvePlaceholders(RequestOptions opts, std::function<std::shared_ptr<net::Reply>(const RequestOptions&)> send,
                                                    net::Callback cb);
    std::map<std::string, std::pair<gint64, std::string>> m_placeholderCache;
    void loginFinished(bool ok);
    void webFormLogin(bool force);

    std::string m_url, m_name, m_userAgent;
    Source* m_source;
    Profile* m_profile;
    std::string m_readDir, m_configDir, m_dataDir;
    std::unique_ptr<Settings> m_settings;
    std::unique_ptr<TagDatabase> m_tagDatabase;
    std::vector<Api*> m_apis;
    std::shared_ptr<Auth> m_auth;
    std::unique_ptr<Login> m_login;
    LoginStatus m_loginStatus = LoginStatus::Unknown;
    bool m_autoLogin = true;
    std::vector<std::function<void(LoginResult)>> m_loginWaiters;
    net::Scheduler m_scheduler;
};

// Handles OAuth2 redirect URLs received through a custom URL scheme (e.g. pixiv://)
bool handleOAuthCallback(const std::string& url);

}  // namespace bg
