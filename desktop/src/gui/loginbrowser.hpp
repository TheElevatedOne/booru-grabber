// A small browser window (WebKitGTK) to sign in to a site or pass its Cloudflare check; its cookies and
// User-Agent are then used by the site. Only in builds with WebKitGTK (BG_HAVE_WEBKIT, Linux).
#pragma once

#include <gtk/gtk.h>

#include <functional>
#include <string>

#include "core/browsersession.hpp"

namespace bg::gui {

bool loginBrowserAvailable();
// Opens url in the window; done gets the cookies of host's domain when the user clicks "Use this session"
// (not called when the window is closed)
// Same as clicking "Use this session" (screenshot tests)
void useLoginBrowserSession(GtkWindow* window);
GtkWindow* openLoginBrowser(GtkWindow* parent, const std::string& url, const std::string& host, std::function<void(BrowserSession)> done);
// Lets requests that hit a Cloudflare / DDoS-Guard check pass it: a hidden browser loads the site, and only when the
// check wants a click a small window shows that page and closes by itself (Settings → Proxy → Browser checks)
void installBrowserCheckSolver(std::function<GtkWindow*()> parent);
// Website sign-in forms (FurAffinity) filled in and sent in a hidden browser
void installWebFormLogin();

}  // namespace bg::gui
