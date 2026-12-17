#include "gui/loginbrowser.hpp"

#ifdef BG_HAVE_WEBKIT
#include <webkit/webkit.h>

#include <map>
#include <nlohmann/json.hpp>
#include "core/site.hpp"
#include <vector>
#include "core/net.hpp"
#include "core/profile.hpp"
#include "core/settings.hpp"

#include "core/logger.hpp"
#include "core/paths.hpp"
#include "gui/widgets.hpp"
#endif

namespace bg::gui {

#ifndef BG_HAVE_WEBKIT

void installBrowserCheckSolver(std::function<GtkWindow*()>) {}
void installWebFormLogin() {}
bool loginBrowserAvailable() { return false; }
void useLoginBrowserSession(GtkWindow*) {}
GtkWindow* openLoginBrowser(GtkWindow*, const std::string&, const std::string&, std::function<void(BrowserSession)>) { return nullptr; }

#else

bool loginBrowserAvailable() { return true; }

namespace {

// One browser profile for all sites, kept in the data folder: sign-ins survive restarts
WebKitNetworkSession* session() {
    static WebKitNetworkSession* ses = nullptr;
    if(ses) return ses;
    std::string data = buildPath(paths::dataDir(), "webkit"), cache = buildPath(paths::cacheDir(), "webkit");
    mkpath(data);
    ses = webkit_network_session_new(data.c_str(), cache.c_str());
    WebKitCookieManager* cookies = webkit_network_session_get_cookie_manager(ses);
    webkit_cookie_manager_set_persistent_storage(cookies, buildPath(data, "cookies.sqlite").c_str(), WEBKIT_COOKIE_PERSISTENT_STORAGE_SQLITE);
    webkit_cookie_manager_set_accept_policy(cookies, WEBKIT_COOKIE_POLICY_ACCEPT_NO_THIRD_PARTY);
    return ses;
}

struct LoginWindow {
    GtkWidget *window, *view, *address, *status;
    std::string host;
    std::function<void(BrowserSession)> done;
};

void collectCookies(LoginWindow* w) {
    WebKitCookieManager* cm = webkit_network_session_get_cookie_manager(session());
    std::string uri = "https://" + w->host + "/";
    gtk_label_set_text(GTK_LABEL(w->status), "Reading the cookies…");
    webkit_cookie_manager_get_cookies(cm, uri.c_str(), nullptr, [](GObject* src, GAsyncResult* res, gpointer p) {
        auto* w = static_cast<LoginWindow*>(p);
        GError* err = nullptr;
        GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, &err);
        BrowserSession s;
        if(err) {
            s.error = err->message;
            g_error_free(err);
        }
        std::string base = baseDomain(w->host);
        std::map<std::string, std::string> byName;
        for(GList* l = list; l; l = l->next) {
            auto* c = static_cast<SoupCookie*>(l->data);
            std::string name = soup_cookie_get_name(c), value = soup_cookie_get_value(c);
            const char* path = soup_cookie_get_path(c);
            byName[name] = name + "=" + value + "; Domain=." + base + "; Path=" + (path && *path ? path : "/");
        }
        g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
        for(auto& [n, c] : byName) s.cookies.push_back(c);
        s.userAgent = webkit_settings_get_user_agent(webkit_web_view_get_settings(WEBKIT_WEB_VIEW(w->view)));
        if(s.error.empty() && s.cookies.empty()) {
            gtk_label_set_text(GTK_LABEL(w->status), ("No cookies for " + base + " yet: sign in or wait for the site to load.").c_str());
            return;
        }
        auto done = w->done;
        gtk_widget_destroy(w->window);  // frees w
        if(done) done(s);
    }, w);
}

}  // namespace

void useLoginBrowserSession(GtkWindow* window) {
    if(auto* w = static_cast<LoginWindow*>(g_object_get_data(G_OBJECT(window), "bg-login"))) collectCookies(w);
}

GtkWindow* openLoginBrowser(GtkWindow* parent, const std::string& url, const std::string& host, std::function<void(BrowserSession)> done) {
    auto* w = new LoginWindow{};
    w->host = host;
    w->done = std::move(done);
    w->window = gtk_window_new();
    setWindowClass(w->window, "login");
    gtk_window_set_title(GTK_WINDOW(w->window), ("Sign in – " + host).c_str());
    gtk_window_set_transient_for(GTK_WINDOW(w->window), parent);
    gtk_window_set_modal(GTK_WINDOW(w->window), TRUE);
    gtk_window_set_default_size(GTK_WINDOW(w->window), 1000, 760);
    g_signal_connect_swapped(w->window, "destroy", G_CALLBACK(+[](LoginWindow* w) { delete w; }), w);

    GtkWidget* box = vbox(0);
    GtkWidget* bar = hbox(6);
    gtk_container_set_border_width(GTK_CONTAINER(bar), 6);
    GtkWidget* back = button("", "go-previous-symbolic");
    GtkWidget* reload = button("", "view-refresh-symbolic");
    w->address = gtk_entry_new();
    gtk_entry_set_text((w->address), url.c_str());
    GtkWidget* use = button("Use this session", "emblem-ok-symbolic");
    gtk_widget_set_tooltip_text(use, "Take this window's cookies and User-Agent for the site and close it");
    gtk_box_pack_start(GTK_BOX(bar), back, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(bar), reload, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(bar), w->address, TRUE, TRUE, 0);
    gtk_box_pack_start(GTK_BOX(bar), use, FALSE, FALSE, 0);

    w->view = GTK_WIDGET(g_object_new(WEBKIT_TYPE_WEB_VIEW, "network-session", session(), nullptr));
    w->status = label("Sign in or pass the site's check, then click \"Use this session\".");
    gtk_widget_set_halign(w->status, GTK_ALIGN_START);
    gtk_widget_set_margin_start(w->status, 6);
    gtk_widget_set_margin_top(w->status, 3);
    gtk_widget_set_margin_bottom(w->status, 3);

    gtk_box_pack_start(GTK_BOX(box), bar, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(box), w->view, TRUE, TRUE, 0);
    gtk_box_pack_start(GTK_BOX(box), w->status, FALSE, FALSE, 0);
    gtk_container_add(GTK_CONTAINER(w->window), box);

    onClicked(back, [w] { webkit_web_view_go_back(WEBKIT_WEB_VIEW(w->view)); });
    onClicked(reload, [w] { webkit_web_view_reload(WEBKIT_WEB_VIEW(w->view)); });
    onClicked(use, [w] { collectCookies(w); });
    g_signal_connect(w->address, "activate", G_CALLBACK(+[](GtkEntry* e, LoginWindow* w) {
        std::string u = trim(gtk_entry_get_text(e));
        if(u.find("://") == std::string::npos) u = "https://" + u;
        webkit_web_view_load_uri(WEBKIT_WEB_VIEW(w->view), u.c_str());
    }), w);
    g_signal_connect(w->view, "load-changed", G_CALLBACK(+[](WebKitWebView* v, WebKitLoadEvent, LoginWindow* w) {
        if(const char* u = webkit_web_view_get_uri(v)) gtk_entry_set_text((w->address), u);
    }), w);
    webkit_web_view_load_uri(WEBKIT_WEB_VIEW(w->view), url.c_str());
    g_object_set_data(G_OBJECT(w->window), "bg-login", w);
    gtk_widget_show_all(w->window);
    return GTK_WINDOW(w->window);
}

// ---- Browser checks ----------------------------------------------------------------------

namespace {
const char* kCheckJs = R"JS((function(){
    if (document.readyState !== 'complete') return 'loading';
    var t = (document.title || '').toLowerCase();
    if (t.indexOf('just a moment') >= 0 || t.indexOf('attention required') >= 0 || t.indexOf('ddos-guard') >= 0 || t.indexOf('checking') >= 0 || t === '') return 'check';
    if (window._cf_chl_opt || /cf_chl_opt|challenge-error-text|cf-turnstile-response|security verification|verifying you are human/i.test(document.documentElement.innerHTML)) return 'check';
    if (document.querySelector('#challenge-form, #challenge-running, #challenge-stage, #cf-challenge-running, .cf-turnstile, #turnstile-wrapper, .ddg-captcha, #ddg-captcha')) return 'check';
    return 'ok';
})())JS";

struct CheckJob {
    std::string host, url, before;
    WebKitWebView* view = nullptr;
    GtkWidget* window = nullptr;
    std::vector<std::function<void(const std::string&)>> waiting;
    guint timer = 0;
    gint64 started = 0, popupAt = 0, clearedAt = 0;
    bool busy = false, done = false;
};

std::function<GtkWindow*()> g_checkParent;
std::map<std::string, CheckJob*> g_checks;
std::map<std::string, gint64> g_solvedAt, g_failedAt;

std::string clearanceOf(GList* cookies) {
    std::map<std::string, std::string> by;
    for(GList* l = cookies; l; l = l->next) {
        auto* c = static_cast<SoupCookie*>(l->data);
        by[soup_cookie_get_name(c)] = soup_cookie_get_value(c);
    }
    for(const char* n : {"cf_clearance", "__ddg2_", "__ddg1_", "__ddgid_"})
        if(by.count(n)) return by[n];
    return "";
}

std::string browserUserAgent(WebKitWebView* view) { return webkit_settings_get_user_agent(webkit_web_view_get_settings(view)); }

void takeCookies(GObject* src, GAsyncResult* res, gpointer p);

void finishCheck(CheckJob* j, bool ok) {
    if(j->done) return;
    j->done = true;
    if(j->timer) g_source_remove(j->timer);
    j->timer = 0;
    std::string ua = ok ? browserUserAgent(j->view) : "";
    (ok ? g_solvedAt : g_failedAt)[j->host] = g_get_monotonic_time();
    log("[" + j->host + "] Browser check " + (ok ? "passed" : "not passed; try again, or sign in through the site's settings"),
        ok ? LogLevel::Info : LogLevel::Warning);
    auto finish = [j, ua]() {
        g_checks.erase(j->host);
        auto waiting = std::move(j->waiting);
        GtkWidget* window = j->window;
        j->window = nullptr;
        webkit_web_view_stop_loading(j->view);
        if(window) gtk_window_destroy(GTK_WINDOW(window));
        g_object_unref(j->view);
        delete j;
        for(auto& w : waiting) w(ua);
    };
    if(!ok) {
        finish();
        return;
    }
    // The clearance (and the site's other cookies) go to the program's own cookie jar, a moment later: the page may
    // still be storing them when it stops looking like a check
    auto* data = new std::pair<std::function<void()>, std::string>(finish, j->url);
    g_timeout_add_once(1000, [](gpointer p) {
        auto* d = static_cast<std::pair<std::function<void()>, std::string>*>(p);
        auto* f = new std::function<void()>(std::move(d->first));
        std::string url = d->second;
        delete d;
        WebKitCookieManager* cm = webkit_network_session_get_cookie_manager(session());
        webkit_cookie_manager_get_cookies(cm, url.c_str(), nullptr, takeCookies, f);
    }, data);
}

void takeCookies(GObject* src, GAsyncResult* res, gpointer p) {
    auto* f = static_cast<std::function<void()>*>(p);
    GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, nullptr);
    std::string names;
    for(GList* l = list; l; l = l->next) {
        names += std::string(names.empty() ? "" : ", ") + soup_cookie_get_name(static_cast<SoupCookie*>(l->data));
        soup_cookie_jar_add_cookie(net::Session::instance().cookieJar(), soup_cookie_copy(static_cast<SoupCookie*>(l->data)));
    }
    log("Browser check cookies taken: " + (names.empty() ? std::string("none") : names), LogLevel::Debug);
    g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
    (*f)();
    delete f;
}

// A small window showing a hidden browser's page when it wants a click; onClose when the user closes or cancels it
GtkWidget* browserPopup(WebKitWebView* view, const std::string& title, const std::string& message, std::function<void()> onClose) {
    GtkWindow* parent = g_checkParent ? g_checkParent() : nullptr;
    GtkWidget* window = gtk_window_new();
    setWindowClass(window, "check");
    gtk_window_set_title(GTK_WINDOW(window), title.c_str());
    if(parent) gtk_window_set_transient_for(GTK_WINDOW(window), parent);
    gtk_window_set_default_size(GTK_WINDOW(window), 520, 640);
    GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 6);
    GtkWidget* text = gtk_label_new(message.c_str());
    gtk_label_set_wrap(GTK_LABEL(text), TRUE);
    gtk_label_set_xalign(GTK_LABEL(text), 0);
    gtk_widget_set_margin_start(text, 8);
    gtk_widget_set_margin_end(text, 8);
    gtk_widget_set_margin_top(text, 8);
    gtk_widget_set_vexpand(GTK_WIDGET(view), TRUE);
    GtkWidget* cancel = gtk_button_new_with_mnemonic("_Cancel");
    gtk_widget_set_halign(cancel, GTK_ALIGN_END);
    gtk_widget_set_margin_end(cancel, 8);
    gtk_widget_set_margin_bottom(cancel, 8);
    gtk_box_append(GTK_BOX(box), text);
    gtk_box_append(GTK_BOX(box), GTK_WIDGET(view));
    gtk_box_append(GTK_BOX(box), cancel);
    gtk_window_set_child(GTK_WINDOW(window), box);
    // Closing by itself (destroyed by the owner) must not report a cancel: the owner clears its pointer first
    auto* cb = new std::function<void()>(std::move(onClose));
    g_object_set_data_full(G_OBJECT(window), "bg-close", cb, [](gpointer p) { delete static_cast<std::function<void()>*>(p); });
    onClicked(cancel, [window] { gtk_window_close(GTK_WINDOW(window)); });
    g_signal_connect(window, "close-request", G_CALLBACK(+[](GtkWindow* w, gpointer) -> gboolean {
        auto* f = static_cast<std::function<void()>*>(g_object_get_data(G_OBJECT(w), "bg-close"));
        if(f && *f) (*f)();
        return FALSE;
    }), nullptr);
    gtk_window_present(GTK_WINDOW(window));
    return window;
}

void showCheckWindow(CheckJob* j) {
    std::string host = j->host;
    j->window = browserPopup(j->view, "Checking " + j->host,
                             "The site wants to make sure you are not a bot. Click the checkbox if there is one; this window closes by itself.",
                             [host] {
                                 auto it = g_checks.find(host);
                                 if(it != g_checks.end()) {
                                     it->second->window = nullptr;  // closing already
                                     finishCheck(it->second, false);
                                 }
                             });
}

void onCheckState(GObject* src, GAsyncResult* res, gpointer p) {
    auto* j = static_cast<CheckJob*>(p);
    JSCValue* v = webkit_web_view_evaluate_javascript_finish(WEBKIT_WEB_VIEW(src), res, nullptr);
    std::string state;
    if(v) {
        char* str = jsc_value_to_string(v);
        state = str ? str : "";
        g_free(str);
        g_object_unref(v);
    }
    j->busy = false;
    if(state == "ok" && !j->done) {
        log("[" + j->host + "] The page is no longer a check page", LogLevel::Debug);
        finishCheck(j, true);
    }
}

void onCheckCookies(GObject* src, GAsyncResult* res, gpointer p) {
    auto* j = static_cast<CheckJob*>(p);
    GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, nullptr);
    std::string clearance = clearanceOf(list);
    g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
    if(j->done) {
        j->busy = false;
        return;
    }
    // A new clearance cookie: passed once the page has moved on to the site (the cookie can arrive before the
    // check is done with it), or a few seconds later
    if(!clearance.empty() && clearance != j->before) {
        if(!j->clearedAt) j->clearedAt = g_get_monotonic_time();
        if(g_get_monotonic_time() - j->clearedAt > 5 * G_USEC_PER_SEC) {
            j->busy = false;
            finishCheck(j, true);
            return;
        }
    }
    // Some checks set no new cookie: the page simply stops being a check page
    if(webkit_web_view_is_loading(j->view)) {
        j->busy = false;
        return;
    }
    webkit_web_view_evaluate_javascript(j->view, kCheckJs, -1, nullptr, nullptr, nullptr, onCheckState, j);
}

gboolean pollCheck(gpointer p) {
    auto* j = static_cast<CheckJob*>(p);
    if(j->done) return G_SOURCE_REMOVE;
    if(j->busy) return G_SOURCE_CONTINUE;
    gint64 now = g_get_monotonic_time();
    Settings& s = app().profile->settings();
    gint64 background = std::clamp(s.getInt("Network/challengeBackgroundSeconds", 15), 1LL, 600LL) * G_USEC_PER_SEC;
    if(!j->window && now - j->started > background) {
        log("[" + j->host + "] The browser check needs you; showing it", LogLevel::Info);
        j->popupAt = now;
        showCheckWindow(j);
    }
    if(j->window && now - j->popupAt > 180 * G_USEC_PER_SEC) {
        j->timer = 0;
        finishCheck(j, false);
        return G_SOURCE_REMOVE;
    }
    j->busy = true;
    webkit_cookie_manager_get_cookies(webkit_network_session_get_cookie_manager(session()), j->url.c_str(), nullptr, onCheckCookies, j);
    return G_SOURCE_CONTINUE;
}

void onBeforeCookies(GObject* src, GAsyncResult* res, gpointer p) {
    auto* j = static_cast<CheckJob*>(p);
    GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, nullptr);
    j->before = clearanceOf(list);
    g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
    j->busy = false;
    webkit_web_view_load_uri(j->view, j->url.c_str());
    j->timer = g_timeout_add(700, pollCheck, j);
}

void startCheck(const std::string& url, const std::string& host, std::function<void(const std::string&)> done) {
    auto* j = new CheckJob;
    j->host = host;
    j->url = (url.rfind("http://", 0) == 0 ? "http://" : "https://") + host + "/";
    j->waiting.push_back(std::move(done));
    j->started = g_get_monotonic_time();
    g_checks[host] = j;
    log("[" + host + "] Passing the browser check in the background…", LogLevel::Info);
    j->view = WEBKIT_WEB_VIEW(g_object_new(WEBKIT_TYPE_WEB_VIEW, "network-session", session(), nullptr));
    g_object_ref_sink(j->view);
    // The clearance there before, so an old one isn't taken for a pass
    j->busy = true;
    webkit_cookie_manager_get_cookies(webkit_network_session_get_cookie_manager(session()), j->url.c_str(), nullptr, onBeforeCookies, j);
}
}  // namespace

void installBrowserCheckSolver(std::function<GtkWindow*()> parent) {
    g_checkParent = std::move(parent);
    net::setChallengeSolver([](const std::string& url, std::function<void(const std::string&)> done) {
        if(!app().profile->settings().getBool("Network/solveChallenges", true)) {
            done("");
            return;
        }
        std::string host = urlHost(url);
        gint64 now = g_get_monotonic_time();
        auto failed = g_failedAt.find(host);
        if(failed != g_failedAt.end() && now - failed->second < 60 * G_USEC_PER_SEC) {
            done("");
            return;
        }
        auto running = g_checks.find(host);
        if(running != g_checks.end()) {
            running->second->waiting.push_back(std::move(done));
            return;
        }
        startCheck(url, host, std::move(done));
    });
}

// ---- Website sign-in forms ---------------------------------------------------------------

namespace {
std::string jsString(const std::string& s) { return nlohmann::json(s).dump(); }

std::string formStep(const WebForm& f, const std::string& user, const std::string& pass, bool submit) {
    std::string captcha = f.captchaField.empty() ? ""
                                                 : "var c = form.querySelector('[name=\"" + f.captchaField +
                                                       "\"]'); if (!c || !c.value) return err ? 'error:' + err.slice(0, 300) : 'captcha';";
    return R"JS((function(){
        if (document.readyState !== 'complete') return 'loading';
        var form = document.querySelector()JS" +
           jsString(f.form) + R"JS();
        var text = document.body ? document.body.innerText : '';
        var err = '';
        var box = document.querySelector('.notice-message, .redirect-message, .error, .errorbox, .alert, #login-error');
        if (box && box.innerText.trim()) err = box.innerText.trim();
        if (!err) { var m = text.match(/[^.\n]*(erroneous|incorrect|invalid|wrong|failed|not found)[^.\n]*/i); if (m) err = m[0].trim(); }
        if (!form) {
            if (window._cf_chl_opt || /just a moment|verifying you are human|security verification/i.test(document.title + ' ' + text.slice(0, 2000))) return 'check';
            return err ? 'error:' + err.slice(0, 300) : 'other';
        }
        function put(n, v) {
            var e = form.querySelector('[name="' + n + '"]');
            if (!e || e.value === v) return;
            e.value = v;
            e.dispatchEvent(new Event('input', {bubbles: true}));
            e.dispatchEvent(new Event('change', {bubbles: true}));
        }
        put()JS" +
           jsString(f.userField) + ", " + jsString(user) + R"JS();
        put()JS" +
           jsString(f.passField) + ", " + jsString(pass) + R"JS();
        )JS" + captcha +
           R"JS(
        if (!)JS" +
           (submit ? "true" : "false") + R"JS() return err ? 'error:' + err.slice(0, 300) : 'ready';
        if (window.__bgSubmitted) return 'submitted';
        window.__bgSubmitted = true;
        if (form.requestSubmit) form.requestSubmit(); else form.submit();
        return 'submitted';
    })())JS";
}

struct FormJob {
    std::string base, host, user, pass, before, lastError;
    WebForm form;
    WebKitWebView* view = nullptr;
    GtkWidget* window = nullptr;
    std::function<void(const WebFormResult&)> done;
    guint timer = 0;
    gint64 started = 0, popupAt = 0, lastSubmitAt = 0;
    int submits = 0;
    bool busy = false, finished = false;
};

void endForm(FormJob* j, WebFormResult r) {
    if(j->finished) return;
    j->finished = true;
    if(j->timer) g_source_remove(j->timer);
    j->timer = 0;
    auto finish = [j](WebFormResult r) {
        GtkWidget* window = j->window;
        j->window = nullptr;
        webkit_web_view_stop_loading(j->view);
        if(window) gtk_window_destroy(GTK_WINDOW(window));
        g_object_unref(j->view);
        auto done = std::move(j->done);
        delete j;
        if(done) done(r);
    };
    if(!r.ok) {
        finish(r);
        return;
    }
    // The session cookies and the browser's User-Agent go to the site
    r.session.userAgent = browserUserAgent(j->view);
    auto* data = new std::pair<FormJob*, std::function<void(WebFormResult)>>(j, finish);
    webkit_cookie_manager_get_cookies(webkit_network_session_get_cookie_manager(session()), (j->base + "/").c_str(), nullptr,
                                      [](GObject* src, GAsyncResult* res, gpointer p) {
                                          auto* d = static_cast<std::pair<FormJob*, std::function<void(WebFormResult)>>*>(p);
                                          FormJob* j = d->first;
                                          GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, nullptr);
                                          WebFormResult r;
                                          r.ok = true;
                                          r.session.userAgent = browserUserAgent(j->view);
                                          std::string base = baseDomain(j->host);
                                          for(GList* l = list; l; l = l->next) {
                                              auto* c = static_cast<SoupCookie*>(l->data);
                                              std::string name = soup_cookie_get_name(c);
                                              if(!contains(j->form.cookieNames, name) && name != "cf_clearance") continue;
                                              r.session.cookies.push_back(name + "=" + soup_cookie_get_value(c) + "; Domain=." + base + "; Path=/");
                                          }
                                          g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
                                          auto finish = std::move(d->second);
                                          delete d;
                                          finish(r);
                                      },
                                      data);
}

void onFormState(GObject* src, GAsyncResult* res, gpointer p) {
    auto* j = static_cast<FormJob*>(p);
    JSCValue* v = webkit_web_view_evaluate_javascript_finish(WEBKIT_WEB_VIEW(src), res, nullptr);
    std::string state;
    if(v) {
        char* str = jsc_value_to_string(v);
        state = str ? str : "";
        g_free(str);
        g_object_unref(v);
    }
    j->busy = false;
    if(j->finished) return;
    gint64 now = g_get_monotonic_time();
    if(state == "submitted" && now - j->lastSubmitAt > 4 * G_USEC_PER_SEC) {
        j->submits++;
        j->lastSubmitAt = now;
    } else if(state.rfind("error:", 0) == 0 && j->submits > 0 && now - j->lastSubmitAt > 2 * G_USEC_PER_SEC) {
        WebFormResult r;
        r.refused = true;
        r.message = state.substr(6);
        log("[" + j->host + "] Sign-in refused: " + r.message, LogLevel::Warning);
        endForm(j, r);
    }
}

void onFormCookies(GObject* src, GAsyncResult* res, gpointer p) {
    auto* j = static_cast<FormJob*>(p);
    GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, nullptr);
    std::string value;
    for(GList* l = list; l; l = l->next) {
        auto* c = static_cast<SoupCookie*>(l->data);
        if(j->form.sessionCookie == soup_cookie_get_name(c)) value = soup_cookie_get_value(c);
    }
    g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
    if(j->finished) {
        j->busy = false;
        return;
    }
    if(!value.empty() && value != j->before) {
        j->busy = false;
        log("[" + j->host + "] Signed in", LogLevel::Info);
        WebFormResult r;
        r.ok = true;
        endForm(j, r);
        return;
    }
    if(webkit_web_view_is_loading(j->view)) {
        j->busy = false;
        return;
    }
    // The page reloads after each submit: a new one only after it came back without signing in
    gint64 now = g_get_monotonic_time();
    bool canSubmit = j->submits < 3 && now - j->lastSubmitAt > 4 * G_USEC_PER_SEC;
    webkit_web_view_evaluate_javascript(j->view, formStep(j->form, j->user, j->pass, canSubmit).c_str(), -1, nullptr, nullptr, nullptr, onFormState, j);
}

gboolean pollForm(gpointer p) {
    auto* j = static_cast<FormJob*>(p);
    if(j->finished) return G_SOURCE_REMOVE;
    if(j->busy) return G_SOURCE_CONTINUE;
    gint64 now = g_get_monotonic_time();
    if(j->submits >= 3 && now - j->lastSubmitAt > 8 * G_USEC_PER_SEC) {
        j->timer = 0;
        WebFormResult r;
        r.message = j->lastError.empty() ? "The site did not accept the sign-in" : j->lastError;
        endForm(j, r);
        return G_SOURCE_REMOVE;
    }
    gint64 hidden = (std::clamp(app().profile->settings().getInt("Network/challengeBackgroundSeconds", 15), 1LL, 600LL) + 15) * G_USEC_PER_SEC;
    if(!j->window && now - j->started > hidden) {
        log("[" + j->host + "] The sign-in captcha needs you; showing it", LogLevel::Info);
        j->popupAt = now;
        std::string base = j->base;
        j->window = browserPopup(j->view, "Signing in to " + j->host,
                                 "Click the checkbox if there is one. Your user name and password are already filled in; this window closes by itself.",
                                 [j] {
                                     j->window = nullptr;
                                     WebFormResult r;
                                     r.message = "Cancelled";
                                     endForm(j, r);
                                 });
    }
    if(j->window && now - j->popupAt > 180 * G_USEC_PER_SEC) {
        j->timer = 0;
        WebFormResult r;
        r.message = "Timed out";
        endForm(j, r);
        return G_SOURCE_REMOVE;
    }
    j->busy = true;
    webkit_cookie_manager_get_cookies(webkit_network_session_get_cookie_manager(session()), (j->base + "/").c_str(), nullptr, onFormCookies, j);
    return G_SOURCE_CONTINUE;
}

void onFormBefore(GObject* src, GAsyncResult* res, gpointer p) {
    auto* j = static_cast<FormJob*>(p);
    GList* list = webkit_cookie_manager_get_cookies_finish(WEBKIT_COOKIE_MANAGER(src), res, nullptr);
    for(GList* l = list; l; l = l->next) {
        auto* c = static_cast<SoupCookie*>(l->data);
        if(j->form.sessionCookie == soup_cookie_get_name(c)) j->before = soup_cookie_get_value(c);
    }
    g_list_free_full(list, (GDestroyNotify)soup_cookie_free);
    j->busy = false;
    webkit_web_view_load_uri(j->view, (j->base + j->form.path).c_str());
    j->timer = g_timeout_add(700, pollForm, j);
}
}  // namespace

void installWebFormLogin() {
    setWebFormLoginHook([](const std::string& baseUrl, const WebForm& form, const std::string& user, const std::string& pass,
                           std::function<void(const WebFormResult&)> done) {
        auto* j = new FormJob;
        j->base = baseUrl;
        while(!j->base.empty() && j->base.back() == '/') j->base.pop_back();
        j->host = urlHost(j->base);
        j->form = form;
        j->user = user;
        j->pass = pass;
        j->done = std::move(done);
        j->started = g_get_monotonic_time();
        j->view = WEBKIT_WEB_VIEW(g_object_new(WEBKIT_TYPE_WEB_VIEW, "network-session", session(), nullptr));
        g_object_ref_sink(j->view);
        j->busy = true;
        webkit_cookie_manager_get_cookies(webkit_network_session_get_cookie_manager(session()), (j->base + "/").c_str(), nullptr, onFormBefore, j);
    });
}

#endif

}  // namespace bg::gui
