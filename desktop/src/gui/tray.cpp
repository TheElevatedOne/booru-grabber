#include "gui/tray.hpp"

#include "core/profile.hpp"
#include "gui/mainwindow.hpp"
#include "gui/widgets.hpp"

#ifdef BG_HAVE_TRAY
#include <gio/gio.h>
#include <unistd.h>

#include <functional>
#include <string>
#include <vector>
#endif

namespace bg::gui {

#ifdef BG_HAVE_TRAY
// Tray icon as a StatusNotifierItem with a com.canonical.dbusmenu menu, spoken
// directly over GDBus. GTK 4 has no tray API and libayatana-appindicator is GTK 3 only.

namespace {

const char* kItemXml = R"XML(<node>
 <interface name="org.kde.StatusNotifierItem">
  <method name="ContextMenu"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
  <method name="Activate"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
  <method name="SecondaryActivate"><arg type="i" direction="in"/><arg type="i" direction="in"/></method>
  <method name="Scroll"><arg type="i" direction="in"/><arg type="s" direction="in"/></method>
  <signal name="NewTitle"/><signal name="NewIcon"/><signal name="NewToolTip"/>
  <signal name="NewStatus"><arg type="s"/></signal>
  <property name="Category" type="s" access="read"/>
  <property name="Id" type="s" access="read"/>
  <property name="Title" type="s" access="read"/>
  <property name="Status" type="s" access="read"/>
  <property name="WindowId" type="i" access="read"/>
  <property name="IconName" type="s" access="read"/>
  <property name="IconThemePath" type="s" access="read"/>
  <property name="IconPixmap" type="a(iiay)" access="read"/>
  <property name="OverlayIconName" type="s" access="read"/>
  <property name="AttentionIconName" type="s" access="read"/>
  <property name="ToolTip" type="(sa(iiay)ss)" access="read"/>
  <property name="ItemIsMenu" type="b" access="read"/>
  <property name="Menu" type="o" access="read"/>
 </interface>
</node>)XML";

const char* kMenuXml = R"XML(<node>
 <interface name="com.canonical.dbusmenu">
  <method name="GetLayout"><arg type="i" direction="in"/><arg type="i" direction="in"/><arg type="as" direction="in"/>
   <arg type="u" direction="out"/><arg type="(ia{sv}av)" direction="out"/></method>
  <method name="GetGroupProperties"><arg type="ai" direction="in"/><arg type="as" direction="in"/>
   <arg type="a(ia{sv})" direction="out"/></method>
  <method name="GetProperty"><arg type="i" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="out"/></method>
  <method name="Event"><arg type="i" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="in"/><arg type="u" direction="in"/></method>
  <method name="EventGroup"><arg type="a(isvu)" direction="in"/><arg type="ai" direction="out"/></method>
  <method name="AboutToShow"><arg type="i" direction="in"/><arg type="b" direction="out"/></method>
  <method name="AboutToShowGroup"><arg type="ai" direction="in"/><arg type="ai" direction="out"/><arg type="ai" direction="out"/></method>
  <signal name="ItemsPropertiesUpdated"><arg type="a(ia{sv})"/><arg type="a(ias)"/></signal>
  <signal name="LayoutUpdated"><arg type="u"/><arg type="i"/></signal>
  <signal name="ItemActivationRequested"><arg type="i"/><arg type="u"/></signal>
  <property name="Version" type="u" access="read"/>
  <property name="TextDirection" type="s" access="read"/>
  <property name="Status" type="s" access="read"/>
  <property name="IconThemePath" type="as" access="read"/>
 </interface>
</node>)XML";

constexpr const char* kItemPath = "/StatusNotifierItem";
constexpr const char* kMenuPath = "/MenuBar";

struct MenuEntry {
    int id;
    std::string label;  // empty = separator
    std::function<void()> action;
};

struct Tray {
    GDBusConnection* bus = nullptr;
    guint owner = 0, watch = 0, itemReg = 0, menuReg = 0;
    std::string busName;
    std::vector<MenuEntry> menu;
};

Tray* g_tray = nullptr;

void showWindow() {
    if(app().window) app().window->present();
}

void toggleWindow() {
    if(!app().window) return;
    GtkWidget* w = GTK_WIDGET(app().window->window());
    if(gtk_widget_get_visible(w) && gtk_window_is_active(GTK_WINDOW(w)))
        gtk_widget_set_visible(w, false);
    else
        showWindow();
}

GVariant* iconPixmaps() {
    GVariantBuilder b;
    g_variant_builder_init(&b, G_VARIANT_TYPE("a(iiay)"));
    for(int size : {22, 32, 48, 64}) {
        GdkPixbuf* raw = appIcon(size);
        if(!raw) break;
        GdkPixbuf* p = gdk_pixbuf_get_has_alpha(raw) ? (GdkPixbuf*)g_object_ref(raw) : gdk_pixbuf_add_alpha(raw, false, 0, 0, 0);
        g_object_unref(raw);
        int w = gdk_pixbuf_get_width(p), h = gdk_pixbuf_get_height(p), stride = gdk_pixbuf_get_rowstride(p);
        const guint8* px = gdk_pixbuf_read_pixels(p);
        // SNI wants ARGB32 in network byte order: A R G B per pixel.
        std::vector<guint8> argb((size_t)w * h * 4);
        for(int y = 0; y < h; ++y)
            for(int x = 0; x < w; ++x) {
                const guint8* s = px + (size_t)y * stride + (size_t)x * 4;
                guint8* d = argb.data() + ((size_t)y * w + x) * 4;
                d[0] = s[3];
                d[1] = s[0];
                d[2] = s[1];
                d[3] = s[2];
            }
        g_object_unref(p);
        GVariant* bytes = g_variant_new_fixed_array(G_VARIANT_TYPE_BYTE, argb.data(), argb.size(), 1);
        g_variant_builder_add(&b, "(ii@ay)", w, h, bytes);
    }
    return g_variant_builder_end(&b);
}

GVariant* itemProperty(GDBusConnection*, const char*, const char*, const char*, const char* name, GError**, gpointer) {
    std::string n = name;
    if(n == "Category") return g_variant_new_string("ApplicationStatus");
    if(n == "Id") return g_variant_new_string("booru-grabber");
    if(n == "Title") return g_variant_new_string("Booru Grabber");
    if(n == "Status") return g_variant_new_string("Active");
    if(n == "WindowId") return g_variant_new_int32(0);
    if(n == "IconName") return g_variant_new_string("booru-grabber");
    if(n == "IconThemePath" || n == "OverlayIconName" || n == "AttentionIconName") return g_variant_new_string("");
    if(n == "IconPixmap") return iconPixmaps();
    if(n == "ToolTip") return g_variant_new_parsed("('booru-grabber', @a(iiay) [], 'Booru Grabber', '')");
    if(n == "ItemIsMenu") return g_variant_new_boolean(false);
    if(n == "Menu") return g_variant_new_object_path(kMenuPath);
    return nullptr;
}

void itemCall(GDBusConnection*, const char*, const char*, const char*, const char* method, GVariant*,
              GDBusMethodInvocation* inv, gpointer) {
    std::string m = method;
    if(m == "Activate" || m == "SecondaryActivate") g_idle_add_once([](gpointer) { toggleWindow(); }, nullptr);
    g_dbus_method_invocation_return_value(inv, nullptr);
}

GVariant* entryProps(const MenuEntry& e) {
    GVariantBuilder b;
    g_variant_builder_init(&b, G_VARIANT_TYPE("a{sv}"));
    if(e.id == 0) {
        g_variant_builder_add(&b, "{sv}", "children-display", g_variant_new_string("submenu"));
    } else if(e.label.empty()) {
        g_variant_builder_add(&b, "{sv}", "type", g_variant_new_string("separator"));
    } else {
        g_variant_builder_add(&b, "{sv}", "label", g_variant_new_string(e.label.c_str()));
        g_variant_builder_add(&b, "{sv}", "enabled", g_variant_new_boolean(true));
        g_variant_builder_add(&b, "{sv}", "visible", g_variant_new_boolean(true));
    }
    return g_variant_builder_end(&b);
}

GVariant* layout(int parent) {
    MenuEntry root{0, "", nullptr};
    GVariantBuilder kids;
    g_variant_builder_init(&kids, G_VARIANT_TYPE("av"));
    if(parent == 0)
        for(const MenuEntry& e : g_tray->menu) {
            GVariant* child = g_variant_new("(i@a{sv}@av)", e.id, entryProps(e), g_variant_new_array(G_VARIANT_TYPE_VARIANT, nullptr, 0));
            g_variant_builder_add(&kids, "v", child);
        }
    const MenuEntry* self = &root;
    for(const MenuEntry& e : g_tray->menu)
        if(e.id == parent) self = &e;
    return g_variant_new("(i@a{sv}@av)", parent, entryProps(*self), g_variant_builder_end(&kids));
}

void activateEntry(int id) {
    for(const MenuEntry& e : g_tray->menu)
        if(e.id == id && e.action) {
            auto* f = new std::function<void()>(e.action);
            g_idle_add_once(
                [](gpointer d) {
                    auto* fn = static_cast<std::function<void()>*>(d);
                    (*fn)();
                    delete fn;
                },
                f);
        }
}

void menuCall(GDBusConnection*, const char*, const char*, const char*, const char* method, GVariant* params,
              GDBusMethodInvocation* inv, gpointer) {
    std::string m = method;
    if(m == "GetLayout") {
        gint32 parent = 0, depth = 0;
        GVariantIter* names = nullptr;
        g_variant_get(params, "(iias)", &parent, &depth, &names);
        g_variant_iter_free(names);
        g_dbus_method_invocation_return_value(inv, g_variant_new("(u@(ia{sv}av))", 1u, layout(parent)));
    } else if(m == "GetGroupProperties") {
        GVariantIter* ids = nullptr;
        GVariantIter* names = nullptr;
        g_variant_get(params, "(aias)", &ids, &names);
        GVariantBuilder b;
        g_variant_builder_init(&b, G_VARIANT_TYPE("a(ia{sv})"));
        gint32 id;
        while(g_variant_iter_next(ids, "i", &id))
            for(const MenuEntry& e : g_tray->menu)
                if(e.id == id) g_variant_builder_add(&b, "(i@a{sv})", id, entryProps(e));
        g_variant_iter_free(ids);
        g_variant_iter_free(names);
        g_dbus_method_invocation_return_value(inv, g_variant_new("(@a(ia{sv}))", g_variant_builder_end(&b)));
    } else if(m == "GetProperty") {
        gint32 id;
        const char* name;
        g_variant_get(params, "(i&s)", &id, &name);
        GVariant* found = nullptr;
        for(const MenuEntry& e : g_tray->menu)
            if(e.id == id) {
                GVariant* props = entryProps(e);
                found = g_variant_lookup_value(props, name, nullptr);
                g_variant_unref(g_variant_ref_sink(props));
            }
        if(!found) found = g_variant_new_string("");
        g_dbus_method_invocation_return_value(inv, g_variant_new("(v)", found));
    } else if(m == "Event") {
        gint32 id;
        const char* type;
        GVariant* data;
        guint32 ts;
        g_variant_get(params, "(i&svu)", &id, &type, &data, &ts);
        g_variant_unref(data);
        if(std::string(type) == "clicked") activateEntry(id);
        g_dbus_method_invocation_return_value(inv, nullptr);
    } else if(m == "EventGroup") {
        GVariantIter* events = nullptr;
        g_variant_get(params, "(a(isvu))", &events);
        gint32 id;
        const char* type;
        GVariant* data;
        guint32 ts;
        while(g_variant_iter_next(events, "(i&svu)", &id, &type, &data, &ts)) {
            if(std::string(type) == "clicked") activateEntry(id);
            g_variant_unref(data);
        }
        g_variant_iter_free(events);
        g_dbus_method_invocation_return_value(inv, g_variant_new("(@ai)", g_variant_new_array(G_VARIANT_TYPE_INT32, nullptr, 0)));
    } else if(m == "AboutToShow") {
        g_dbus_method_invocation_return_value(inv, g_variant_new("(b)", false));
    } else if(m == "AboutToShowGroup") {
        GVariant* empty1 = g_variant_new_array(G_VARIANT_TYPE_INT32, nullptr, 0);
        GVariant* empty2 = g_variant_new_array(G_VARIANT_TYPE_INT32, nullptr, 0);
        g_dbus_method_invocation_return_value(inv, g_variant_new("(@ai@ai)", empty1, empty2));
    } else {
        g_dbus_method_invocation_return_error(inv, G_DBUS_ERROR, G_DBUS_ERROR_UNKNOWN_METHOD, "Unknown method %s", method);
    }
}

GVariant* menuProperty(GDBusConnection*, const char*, const char*, const char*, const char* name, GError**, gpointer) {
    std::string n = name;
    if(n == "Version") return g_variant_new_uint32(3);
    if(n == "TextDirection") return g_variant_new_string("ltr");
    if(n == "Status") return g_variant_new_string("normal");
    if(n == "IconThemePath") return g_variant_new_strv(nullptr, 0);
    return nullptr;
}

void registerWithWatcher() {
    if(!g_tray || !g_tray->bus || g_tray->busName.empty()) return;
    g_dbus_connection_call(g_tray->bus, "org.kde.StatusNotifierWatcher", "/StatusNotifierWatcher", "org.kde.StatusNotifierWatcher",
                           "RegisterStatusNotifierItem", g_variant_new("(s)", g_tray->busName.c_str()), nullptr,
                           G_DBUS_CALL_FLAGS_NONE, -1, nullptr, nullptr, nullptr);
}

}  // namespace

bool trayAvailable() { return g_tray != nullptr && g_tray->itemReg != 0; }

void setupTray() {
    if(g_tray || !app().profile->settings().getBool("Monitoring/enableTray", false)) return;
    GDBusConnection* bus = g_bus_get_sync(G_BUS_TYPE_SESSION, nullptr, nullptr);
    if(!bus) return;
    g_tray = new Tray;
    g_tray->bus = bus;
    g_tray->menu = {
        {1, "_Show", showWindow},
        {2, "_Hide",
         [] {
             if(app().window) gtk_widget_set_visible(GTK_WIDGET(app().window->window()), false);
         }},
        {3, "", nullptr},
        {4, "_Quit",
         [] {
             if(app().window) app().window->requestQuit();
         }},
    };

    static GDBusNodeInfo* itemInfo = g_dbus_node_info_new_for_xml(kItemXml, nullptr);
    static GDBusNodeInfo* menuInfo = g_dbus_node_info_new_for_xml(kMenuXml, nullptr);
    static const GDBusInterfaceVTable itemVt{itemCall, itemProperty, nullptr, {}};
    static const GDBusInterfaceVTable menuVt{menuCall, menuProperty, nullptr, {}};
    g_tray->itemReg = g_dbus_connection_register_object(bus, kItemPath, itemInfo->interfaces[0], &itemVt, nullptr, nullptr, nullptr);
    g_tray->menuReg = g_dbus_connection_register_object(bus, kMenuPath, menuInfo->interfaces[0], &menuVt, nullptr, nullptr, nullptr);

    g_tray->busName = "org.kde.StatusNotifierItem-" + std::to_string(getpid()) + "-1";
    g_tray->owner = g_bus_own_name_on_connection(bus, g_tray->busName.c_str(), G_BUS_NAME_OWNER_FLAGS_NONE,
        [](GDBusConnection*, const char*, gpointer) { registerWithWatcher(); }, nullptr, nullptr, nullptr);
    // (Re-)register whenever a tray host's watcher appears, e.g. after the panel restarts.
    g_tray->watch = g_bus_watch_name_on_connection(
        bus, "org.kde.StatusNotifierWatcher", G_BUS_NAME_WATCHER_FLAGS_NONE,
        [](GDBusConnection*, const char*, const char*, gpointer) { registerWithWatcher(); }, nullptr, nullptr, nullptr);
}

void removeTray() {
    if(!g_tray) return;
    if(g_tray->watch) g_bus_unwatch_name(g_tray->watch);
    if(g_tray->owner) g_bus_unown_name(g_tray->owner);
    if(g_tray->itemReg) g_dbus_connection_unregister_object(g_tray->bus, g_tray->itemReg);
    if(g_tray->menuReg) g_dbus_connection_unregister_object(g_tray->bus, g_tray->menuReg);
    g_object_unref(g_tray->bus);
    delete g_tray;
    g_tray = nullptr;
}
#else
bool trayAvailable() { return false; }
void setupTray() {}
void removeTray() {}
#endif

}  // namespace bg::gui
