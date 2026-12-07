#include "gui/loginbrowser.hpp"

#ifdef BG_HAVE_WEBKIT
#include <webkit2/webkit2.h>

#include <map>

#include "core/logger.hpp"
#include "core/paths.hpp"
#include "gui/widgets.hpp"
#endif

namespace bg::gui {

#ifndef BG_HAVE_WEBKIT

bool loginBrowserAvailable() { return false; }
void useLoginBrowserSession(GtkWindow*) {}
GtkWindow* openLoginBrowser(GtkWindow*, const std::string&, const std::string&, std::function<void(BrowserSession)>) { return nullptr; }

#else

bool loginBrowserAvailable() { return true; }

namespace {

// One browser profile for all sites, kept in the data folder: sign-ins survive restarts
WebKitWebContext* context() {
    static WebKitWebContext* ctx = nullptr;
    if(ctx) return ctx;
    std::string data = buildPath(paths::dataDir(), "webkit"), cache = buildPath(paths::cacheDir(), "webkit");
    mkpath(data);
    WebKitWebsiteDataManager* manager =
        webkit_website_data_manager_new("base-data-directory", data.c_str(), "base-cache-directory", cache.c_str(), nullptr);
    ctx = webkit_web_context_new_with_website_data_manager(manager);
    g_object_unref(manager);
    WebKitCookieManager* cookies = webkit_web_context_get_cookie_manager(ctx);
    webkit_cookie_manager_set_persistent_storage(cookies, buildPath(data, "cookies.sqlite").c_str(), WEBKIT_COOKIE_PERSISTENT_STORAGE_SQLITE);
    webkit_cookie_manager_set_accept_policy(cookies, WEBKIT_COOKIE_POLICY_ACCEPT_NO_THIRD_PARTY);
    return ctx;
}

struct LoginWindow {
    GtkWidget *window, *view, *address, *status;
    std::string host;
    std::function<void(BrowserSession)> done;
};

void collectCookies(LoginWindow* w) {
    WebKitCookieManager* cm = webkit_web_context_get_cookie_manager(context());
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
    w->window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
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
    gtk_entry_set_text(GTK_ENTRY(w->address), url.c_str());
    GtkWidget* use = button("Use this session", "emblem-ok-symbolic");
    gtk_widget_set_tooltip_text(use, "Take this window's cookies and User-Agent for the site and close it");
    gtk_box_pack_start(GTK_BOX(bar), back, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(bar), reload, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(bar), w->address, TRUE, TRUE, 0);
    gtk_box_pack_start(GTK_BOX(bar), use, FALSE, FALSE, 0);

    w->view = webkit_web_view_new_with_context(context());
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
        if(const char* u = webkit_web_view_get_uri(v)) gtk_entry_set_text(GTK_ENTRY(w->address), u);
    }), w);
    webkit_web_view_load_uri(WEBKIT_WEB_VIEW(w->view), url.c_str());
    g_object_set_data(G_OBJECT(w->window), "bg-login", w);
    gtk_widget_show_all(w->window);
    return GTK_WINDOW(w->window);
}

#endif

}  // namespace bg::gui
