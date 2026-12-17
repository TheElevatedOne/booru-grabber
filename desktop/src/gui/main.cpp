// booru-grabber: GTK 3 interface.
#include <gtk/gtk.h>
#ifdef _WIN32
#include <windows.h>
#endif

#include <algorithm>
#include <cstdio>
#include <functional>

#include "config.hpp"
#include "core/download.hpp"
#include "core/logger.hpp"
#include "core/monitoring.hpp"
#include "core/paths.hpp"
#include "core/profile.hpp"
#include "core/site.hpp"
#include "gui/mainwindow.hpp"
#include "gui/batchwindow.hpp"
#include "gui/loginbrowser.hpp"
#include "gui/sitesdialog.hpp"
#include "gui/style.hpp"
#include "gui/thumbnails.hpp"
#include "gui/searchtab.hpp"
#include "gui/settingsdialog.hpp"
#include "gui/tray.hpp"
#include "gui/viewer.hpp"

using namespace bg;
using namespace bg::gui;

namespace {

struct GuiOptions {
    gchar* profile = nullptr;
    gchar* importProfile = nullptr;
    gchar* screenshot = nullptr;
    gchar* screenshotPage = nullptr;
    gint screenshotDelay = 3;
    gboolean portable = FALSE, version = FALSE, minimize = FALSE, debug = FALSE, screenshotViewer = FALSE;
};
GuiOptions g_opts;

std::unique_ptr<Profile> g_profile;
std::unique_ptr<DownloadQueue> g_queue;
std::unique_ptr<MonitoringCenter> g_monitoring;
std::unique_ptr<ThumbnailCache> g_thumbnails;
std::unique_ptr<MainWindow> g_window;

// ---- Screenshots (docs and testing) --------------------------------------------
// The window contents move into offscreen windows, so nothing is shown on screen and the result
// doesn't depend on the compositor mapping the window (it doesn't on hidden workspaces).

GtkWidget* g_offscreen = nullptr;  // what the screenshot captures

GtkWidget* moveOffscreen(GtkWindow* win, int fallbackWidth, int fallbackHeight) {
    // GTK 4 has no offscreen windows: tests run on a Broadway display, so the window itself is shown there and rendered
    int width = 0, height = 0;
    gtk_window_get_default_size(win, &width, &height);
    if(width <= 0) width = fallbackWidth;
    if(height <= 0) height = fallbackHeight;
    gtk_window_set_default_size(win, width, height);
    gtk_window_present(win);
    return GTK_WIDGET(win);
}

// Lets the window lay out and draw
void settle(int ms) {
    gint64 end = g_get_monotonic_time() + (gint64)ms * 1000;
    while(g_get_monotonic_time() < end) {
        while(g_main_context_pending(nullptr)) g_main_context_iteration(nullptr, FALSE);
        g_usleep(10000);
    }
}

// First widget under root (depth first, popovers included) that matches
GtkWidget* findWidget(GtkWidget* root, const std::function<bool(GtkWidget*)>& match) {
    if(!root) return nullptr;
    if(match(root)) return root;
    for(GtkWidget* c = gtk_widget_get_first_child(root); c; c = gtk_widget_get_next_sibling(c))
        if(GtkWidget* f = findWidget(c, match)) return f;
    return nullptr;
}

// The menu item button in a menu whose label reads text (without mnemonic underscores)
GtkWidget* findMenuItem(GtkWidget* menu, const std::string& text) {
    return findWidget(menu, [&](GtkWidget* w) {
        if(!GTK_IS_BUTTON(w) || !gtk_widget_has_css_class(w, "bg-menuitem")) return false;
        // The start of the label is enough ("Choose sites" for "Choose sites…")
        return findWidget(w, [&](GtkWidget* l) { return GTK_IS_LABEL(l) && std::string(gtk_label_get_text(GTK_LABEL(l))).rfind(text, 0) == 0; }) != nullptr;
    });
}

void writeScreenshot(GtkWidget* w, const std::string& file) {
    int width = w ? gtk_widget_get_width(w) : 0, height = w ? gtk_widget_get_height(w) : 0;
    // A cairo renderer of our own: the display's (Broadway) can't give the pixels back
    GskRenderer* renderer = gsk_cairo_renderer_new();
    if(!gsk_renderer_realize_for_display(renderer, gdk_display_get_default(), nullptr) || width <= 0 || height <= 0) {
        g_object_unref(renderer);
        log("Screenshot failed: nothing to capture", LogLevel::Error);
        return;
    }
    // Draw the widget now (a widget paintable only repeats the last frame, which windows that never got one lack)
    // A widget waiting for a new layout (a video's position label changes 4 times a second) draws nothing: let the
    // frame clock lay it out and try again
    GdkPaintable* paintable = nullptr;
    GskRenderNode* node = nullptr;
    for(int attempt = 0; attempt < 100 && !node; ++attempt) {
        if(attempt) {
            g_usleep(2000);
            while(g_main_context_iteration(nullptr, FALSE)) {}
        }
        GtkSnapshot* snap = gtk_snapshot_new();
        GTK_WIDGET_GET_CLASS(w)->snapshot(w, snap);
        node = gtk_snapshot_free_to_node(snap);
    }
    if(!node) {
        paintable = gtk_widget_paintable_new(w);
        GtkSnapshot* snap = gtk_snapshot_new();
        gdk_paintable_snapshot(paintable, GDK_SNAPSHOT(snap), width, height);
        node = gtk_snapshot_free_to_node(snap);
    }
    if(!node) {
        if(paintable) g_object_unref(paintable);
        gsk_renderer_unrealize(renderer);
        g_object_unref(renderer);
        log("Screenshot failed: nothing drawn", LogLevel::Error);
        return;
    }
    graphene_rect_t r = GRAPHENE_RECT_INIT(0, 0, (float)width, (float)height);
    GdkTexture* tex = gsk_renderer_render_texture(renderer, node, &r);
    if(gdk_texture_save_to_png(tex, file.c_str()))
        log("Screenshot written to " + file, LogLevel::Info);
    else
        log("Screenshot failed: cannot write " + file, LogLevel::Error);
    g_object_unref(tex);
    gsk_render_node_unref(node);
    if(paintable) g_object_unref(paintable);
    gsk_renderer_unrealize(renderer);
    g_object_unref(renderer);
}

#ifdef _WIN32
// Light or dark like Windows' "Choose your app mode" (HKCU\...\Themes\Personalize\AppsUseLightTheme)
static bool windowsAppsUseDark() {
    DWORD value = 1, size = sizeof value;
    if(RegGetValueW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", L"AppsUseLightTheme",
                    RRF_RT_REG_DWORD, nullptr, &value, &size) != ERROR_SUCCESS)
        return false;
    return value == 0;
}

static void followWindowsTheme() {
    static int current = -1;
    int dark = windowsAppsUseDark() ? 1 : 0;
    if(dark == current) return;
    current = dark;
    g_object_set(gtk_settings_get_default(), "gtk-application-prefer-dark-theme", (gboolean)dark, nullptr);
}
#endif

void onStartup(GtkApplication* gtkApp) {
    installWindowClasses();
#ifdef _WIN32
    // Adwaita in Windows' app mode, checked again every 2 s so switching the mode applies right away
    g_object_set(gtk_settings_get_default(), "gtk-theme-name", "Adwaita", "gtk-font-name", "Segoe UI 9", nullptr);
    followWindowsTheme();
    g_timeout_add_seconds(2, [](gpointer) -> gboolean {
        followWindowsTheme();
        return G_SOURCE_CONTINUE;
    }, nullptr);
#endif
    installStyle();
    gtk_window_set_default_icon_name("booru-grabber");
    g_profile = std::make_unique<Profile>();
    importLegacyCookies();
    g_queue = std::make_unique<DownloadQueue>(g_profile.get());
    g_monitoring = std::make_unique<MonitoringCenter>(g_profile.get(), g_queue.get());
    g_thumbnails = std::make_unique<ThumbnailCache>();
    App& a = app();
    a.gtk = gtkApp;
    a.profile = g_profile.get();
    a.queue = g_queue.get();
    a.monitoring = g_monitoring.get();
    a.thumbnails = g_thumbnails.get();
    updateDynamicStyle();
    g_profile->purgeTemp(24 * 3600);
    if(paths::primaryInstance()) g_queue->load();
    g_window = std::make_unique<MainWindow>(gtkApp);
    installBrowserCheckSolver([]() -> GtkWindow* { return g_window ? g_window->window() : nullptr; });
    installWebFormLogin();
    a.window = g_window.get();
    // Extra instances get their own window, tabs and download list; the first one keeps the tray and the monitors
    if(paths::primaryInstance()) {
        setupTray();
        g_monitoring->start();
    }
    if(g_opts.minimize) gtk_window_minimize(g_window->window());
    if(g_opts.screenshot) {
        g_offscreen = moveOffscreen(g_window->window(), 1280, 820);
        // Dialogs are rendered offscreen and captured instead of being run
        a.dialogRunner = [](GtkDialog* d) -> int {
            g_offscreen = moveOffscreen(GTK_WINDOW(d), 800, 600);
            settle(1500);
            writeScreenshot(g_offscreen, g_opts.screenshot);
            g_offscreen = nullptr;
            g_window->requestQuit();
            return GTK_RESPONSE_CANCEL;
        };
    }
    if(g_opts.screenshot && g_opts.screenshotPage) {
        g_timeout_add_seconds((guint)std::max(1, g_opts.screenshotDelay / 2), [](gpointer) -> gboolean {
            std::string page = g_opts.screenshotPage;
            if(page == "batch" || page == "batch-all") {
                // Download the current search's first page into the profile's folder and show the batch window
                if(SearchTab* tab = g_window->currentSearchTab()) g_window->addSearchToDownloads(tab, page == "batch-all");
                BatchWindow::open(g_window->window());
                app().queue->start();
                g_offscreen = moveOffscreen(BatchWindow::window(), 900, 540);
            } else if(page.rfind("site:", 0) == 0) {  // "site:<url>[:<tab>]", e.g. site:pawchive.pw:network
                std::string rest = page.substr(5), tab;
                auto colon = rest.find(':');
                if(colon != std::string::npos) {
                    tab = rest.substr(colon + 1);
                    rest = rest.substr(0, colon);
                }
                if(auto site = app().profile->site(rest)) siteSettingsDialog(g_window->window(), site.get(), tab);
            } else if(page == "choose-folder") {  // the folder picker, started in the download folder (portal test)
                std::string f = chooseFolder(g_window->window(), "Choose a folder", app().profile->savePath());
                log("Chosen folder: " + (f.empty() ? std::string("(none)") : f), LogLevel::Info);
            } else if(page.rfind("login:", 0) == 0) {  // the sign-in browser window for a site
                if(auto site = app().profile->site(page.substr(6)))
                    if(GtkWindow* w = openLoginBrowser(g_window->window(), site->baseUrl(), site->host(), [site](BrowserSession b) {
                            log("Login window session: " + std::to_string(b.cookies.size()) + " cookies (" + join(b.cookies, " | ") + "), UA " + b.userAgent +
                                    (b.error.empty() ? "" : ", error " + b.error),
                                LogLevel::Warning);
                        })) {
                        g_offscreen = moveOffscreen(w, 1000, 760);
                        // Take the session a little before the screenshot
                        g_timeout_add_seconds((guint)std::max(2, g_opts.screenshotDelay / 2 - 2), [](gpointer p) -> gboolean {
                            // Screenshot first: taking the session closes the window
                            writeScreenshot(GTK_WIDGET(p), g_opts.screenshot);
                            g_offscreen = nullptr;
                            useLoginBrowserSession(GTK_WINDOW(p));
                            return G_SOURCE_REMOVE;
                        }, w);
                    }
            } else if(page.rfind("menu:", 0) == 0) {  // "menu:<Top>[:<Item>]": open a menu bar menu, click an item in it
                std::string rest = page.substr(5), item;
                auto colon = rest.find(':');
                if(colon != std::string::npos) {
                    item = rest.substr(colon + 1);
                    rest = rest.substr(0, colon);
                }
                GtkWidget* button = findWidget(GTK_WIDGET(g_window->window()), [&](GtkWidget* w) {
                    if(!GTK_IS_MENU_BUTTON(w)) return false;
                    std::string l = gtk_menu_button_get_label(GTK_MENU_BUTTON(w)) ? gtk_menu_button_get_label(GTK_MENU_BUTTON(w)) : "";
                    l.erase(std::remove(l.begin(), l.end(), '_'), l.end());
                    return l == rest;
                });
                if(!button) {
                    log("No menu " + rest, LogLevel::Warning);
                    return G_SOURCE_REMOVE;
                }
                gtk_menu_button_popup(GTK_MENU_BUTTON(button));
                GtkWidget* pop = GTK_WIDGET(gtk_menu_button_get_popover(GTK_MENU_BUTTON(button)));
                if(item.empty()) {
                    g_offscreen = pop;
                } else if(GtkWidget* b = findMenuItem(pop, item)) {
                    log("Clicking menu item " + item, LogLevel::Info);
                    g_signal_emit_by_name(b, "clicked");
                } else {
                    log("No menu item " + item, LogLevel::Warning);
                }
            } else if(page.rfind("context:", 0) == 0) {  // "context:<tag>": the tag context menu, as a right click opens it
                GtkWidget* at = gtk_window_get_child(g_window->window());
                g_window->tagMenu(page.substr(8), at, 120, 80, g_window->currentSearchTab());
                g_offscreen = findWidget(at, [](GtkWidget* w) { return GTK_IS_POPOVER(w) && gtk_widget_get_visible(w); });
            } else if(page.rfind("settings", 0) == 0)  // "settings" or "settings:<page id>"
                settingsDialog(g_window->window(), page.size() > 9 ? page.substr(9) : "");  // runs its own loop until the screenshot closes it
            else if(!g_window->showPage(page))
                log("Unknown page for --screenshot-page: " + page, LogLevel::Warning);
            return G_SOURCE_REMOVE;
        }, nullptr);
    }
    if(g_opts.screenshot && g_opts.screenshotViewer) {
        g_timeout_add_seconds((guint)std::max(1, g_opts.screenshotDelay / 2), [](gpointer) -> gboolean {
            SearchTab* tab = g_window->currentSearchTab();
            if(tab && !tab->images().empty()) g_window->openViewer(tab->images(), 0, tab);
            if(ViewerWindow::last()) g_offscreen = moveOffscreen(ViewerWindow::last()->window(), 1100, 700);
            return G_SOURCE_REMOVE;
        }, nullptr);
    }
    if(g_opts.screenshot) {
        std::string file = g_opts.screenshot;
        g_timeout_add_seconds((guint)std::max(1, g_opts.screenshotDelay), [](gpointer data) -> gboolean {
            auto* f = static_cast<std::string*>(data);
            if(g_offscreen) {  // still null after a dialog took the screenshot
                writeScreenshot(g_offscreen, *f);
                g_window->requestQuit();
            }
            delete f;
            return G_SOURCE_REMOVE;
        }, new std::string(file));
    }
}

int onCommandLine(GApplication*, GApplicationCommandLine* cmd) {
    int argc = 0;
    gchar** argv = g_application_command_line_get_arguments(cmd, &argc);
    for(int i = 1; i < argc; i++) {
        std::string arg = argv[i];
        if(contains(arg, "://") && !startsWith(arg, "http")) {
            if(!handleOAuthCallback(arg)) log("Unhandled link: " + arg, LogLevel::Warning);
        } else if(startsWith(arg, "http")) {
            // A link to a page: search it in a new tab (sources parse direct URLs)
            if(g_window) g_window->addSearchTab({arg}, {}, true);
        }
    }
    g_strfreev(argv);
    if(g_window && !g_opts.screenshot) g_window->present();
    return 0;
}

void shutdownAll() {
    if(g_monitoring) g_monitoring->stop();
    removeTray();
    BatchWindow::destroy();
    g_window.reset();
    app().window = nullptr;
    if(g_queue && paths::primaryInstance()) g_queue->save();
    g_monitoring.reset();
    g_queue.reset();
    g_thumbnails.reset();
    g_profile.reset();
}

}  // namespace

int main(int argc, char** argv) {
    g_set_prgname("booru-grabber");
    g_set_application_name(BG_APP_NAME);

    GOptionEntry entries[] = {
        {"profile", 0, 0, G_OPTION_ARG_FILENAME, &g_opts.profile, "Keep all settings and data in this directory", "DIR"},
        {"portable", 0, 0, G_OPTION_ARG_NONE, &g_opts.portable, "Keep settings and data next to the program", nullptr},
        {"import-profile", 0, 0, G_OPTION_ARG_FILENAME, &g_opts.importProfile, "Import a profile of the original Qt program first", "DIR"},
        {"minimize", 0, 0, G_OPTION_ARG_NONE, &g_opts.minimize, "Start minimized", nullptr},
        {"debug", 'd', 0, G_OPTION_ARG_NONE, &g_opts.debug, "Print debug messages", nullptr},
        {"screenshot", 0, G_OPTION_FLAG_HIDDEN, G_OPTION_ARG_FILENAME, &g_opts.screenshot, "Save a screenshot of the window and quit", "FILE"},
        {"screenshot-viewer", 0, G_OPTION_FLAG_HIDDEN, G_OPTION_ARG_NONE, &g_opts.screenshotViewer, "Open the first result in the viewer for the screenshot", nullptr},
        {"screenshot-page", 0, G_OPTION_FLAG_HIDDEN, G_OPTION_ARG_STRING, &g_opts.screenshotPage, "Show this tab (favorites, downloads, monitors, log) or the settings for the screenshot", "PAGE"},
        {"screenshot-delay", 0, G_OPTION_FLAG_HIDDEN, G_OPTION_ARG_INT, &g_opts.screenshotDelay, "Seconds before the screenshot", "N"},
        {"version", 'v', 0, G_OPTION_ARG_NONE, &g_opts.version, "Show the version", nullptr},
        {nullptr, 0, 0, G_OPTION_ARG_NONE, nullptr, nullptr, nullptr}};
    GOptionContext* ctx = g_option_context_new("[LINK…]");
    g_option_context_add_main_entries(ctx, entries, nullptr);
    g_option_context_set_summary(ctx, "Search and download images from boorus and imageboards.");
    GError* err = nullptr;
    if(!g_option_context_parse(ctx, &argc, &argv, &err)) {
        fprintf(stderr, "booru-grabber: %s\n", err->message);
        g_error_free(err);
        return 2;
    }
    g_option_context_free(ctx);
    if(g_opts.version) {
        printf("booru-grabber %s\n", BG_VERSION);
        return 0;
    }

    paths::init(g_opts.profile ? g_opts.profile : "", g_opts.portable);
    Logger& logger = Logger::instance();
    logger.setConsoleLevel(g_opts.debug ? LogLevel::Debug : LogLevel::Warning);
    logger.setLogFile(buildPath(paths::stateDir(), "logs/main.log"));
    log("Booru Grabber " BG_VERSION " starting; config in " + paths::configDir() + ", data in " + paths::dataDir(), LogLevel::Info);

    if(g_opts.importProfile) {
        int n = importOldProfile(g_opts.importProfile);
        if(n < 0) fprintf(stderr, "booru-grabber: no profile (settings.ini) in %s\n", g_opts.importProfile);
    }

#ifndef _WIN32
    // File dialogs through the desktop's file chooser portal (GTK 3 does it only inside Flatpak by default)
    g_setenv("GTK_USE_PORTAL", "1", FALSE);
#endif
    // Every launch is its own process with its own window
    paths::lockPrimaryInstance();
    GApplicationFlags flags = (GApplicationFlags)(G_APPLICATION_HANDLES_COMMAND_LINE | G_APPLICATION_NON_UNIQUE);
    GtkApplication* gtkApp = gtk_application_new(BG_APP_ID, flags);
    g_signal_connect(gtkApp, "startup", G_CALLBACK(+[](GtkApplication* a, gpointer) { onStartup(a); }), nullptr);
    g_signal_connect(gtkApp, "command-line", G_CALLBACK(onCommandLine), nullptr);
    int status = g_application_run(G_APPLICATION(gtkApp), argc, argv);
    std::string pendingImport = app().pendingImport;
    shutdownAll();
    g_object_unref(gtkApp);

    if(!pendingImport.empty()) {
        int n = importOldProfile(pendingImport);
        log("Imported " + std::to_string(n) + " files, restarting", LogLevel::Info);
        std::string exe = paths::executable();
        std::vector<char*> args{exe.data()};
        std::string profileArg, portableArg = "--portable";
        if(g_opts.profile) {
            profileArg = std::string("--profile=") + g_opts.profile;
            args.push_back(profileArg.data());
        }
        if(g_opts.portable) args.push_back(portableArg.data());
        args.push_back(nullptr);
        execv(exe.c_str(), args.data());
    }
    return status;
}
