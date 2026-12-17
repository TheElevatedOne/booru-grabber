#include "gui/widgets.hpp"

#ifdef GDK_WINDOWING_WAYLAND
#include <gdk/wayland/gdkwayland.h>
#endif

#include "core/profile.hpp"
#include "core/paths.hpp"

namespace bg::gui {

// gtk_dialog_run() for GTK 4: a nested main loop until the dialog answers
static int dialogRun(GtkDialog* d) {
    struct State {
        GMainLoop* loop = g_main_loop_new(nullptr, FALSE);
        int response = GTK_RESPONSE_NONE;
    } st;
    gulong r = g_signal_connect(d, "response", G_CALLBACK(+[](GtkDialog*, int id, State* st) {
        st->response = id;
        g_main_loop_quit(st->loop);
    }), &st);
    gulong c = g_signal_connect(d, "close-request", G_CALLBACK(+[](GtkWindow*, State* st) -> gboolean {
        st->response = GTK_RESPONSE_DELETE_EVENT;
        g_main_loop_quit(st->loop);
        return TRUE;
    }), &st);
    gtk_window_set_modal(GTK_WINDOW(d), TRUE);
    gtk_window_present(GTK_WINDOW(d));
    g_main_loop_run(st.loop);
    g_signal_handler_disconnect(d, r);
    g_signal_handler_disconnect(d, c);
    g_main_loop_unref(st.loop);
    return st.response;
}

int runDialog(GtkDialog* dialog) { return app().dialogRunner ? app().dialogRunner(dialog) : dialogRun(dialog); }

App& app() {
    static App a;
    return a;
}

// ---- signals ---------------------------------------------------------------

gulong onClicked(GtkWidget* w, std::function<void()> f) {
    return on<void, GtkWidget*>(w, "clicked", [f](GtkWidget*) { f(); });
}
gulong onActivate(GtkWidget* w, std::function<void()> f) {
    return on<void, GtkWidget*>(w, "activate", [f](GtkWidget*) { f(); });
}
gulong onChanged(GtkWidget* w, std::function<void()> f) {
    return on<void, GtkWidget*>(w, "changed", [f](GtkWidget*) { f(); });
}
gulong onToggled(GtkWidget* w, std::function<void()> f) {
    return on<void, GtkWidget*>(w, "toggled", [f](GtkWidget*) { f(); });
}
gulong onDestroy(GtkWidget* w, std::function<void()> f) {
    return on<void, GtkWidget*>(w, "destroy", [f](GtkWidget*) { f(); });
}
void onButtonPress(GtkWidget* w, std::function<bool(const Click&)> f) {
    GtkGesture* g = gtk_gesture_click_new();
    gtk_gesture_single_set_button(GTK_GESTURE_SINGLE(g), 0);
    auto* fn = new std::function<bool(const Click&)>(std::move(f));
    g_signal_connect_data(g, "pressed", G_CALLBACK(+[](GtkGestureClick* g, int n, double x, double y, gpointer d) {
        Click c;
        c.button = (int)gtk_gesture_single_get_current_button(GTK_GESTURE_SINGLE(g));
        c.n = n;
        c.x = x;
        c.y = y;
        c.state = gtk_event_controller_get_current_event_state(GTK_EVENT_CONTROLLER(g));
        if((*static_cast<std::function<bool(const Click&)>*>(d))(c)) gtk_gesture_set_state(GTK_GESTURE(g), GTK_EVENT_SEQUENCE_CLAIMED);
    }), fn, [](gpointer d, GClosure*) { delete static_cast<std::function<bool(const Click&)>*>(d); }, (GConnectFlags)0);
    gtk_widget_add_controller(w, GTK_EVENT_CONTROLLER(g));
}
void onKeyPress(GtkWidget* w, std::function<bool(const Key&)> f, bool capture) {
    GtkEventController* k = gtk_event_controller_key_new();
    if(capture) gtk_event_controller_set_propagation_phase(k, GTK_PHASE_CAPTURE);
    auto* fn = new std::function<bool(const Key&)>(std::move(f));
    g_signal_connect_data(k, "key-pressed", G_CALLBACK(+[](GtkEventControllerKey*, guint keyval, guint, GdkModifierType state, gpointer d) -> gboolean {
        return (*static_cast<std::function<bool(const Key&)>*>(d))(Key{keyval, state});
    }), fn, [](gpointer d, GClosure*) { delete static_cast<std::function<bool(const Key&)>*>(d); }, (GConnectFlags)0);
    gtk_widget_add_controller(w, k);
}
void onDraw(GtkWidget* area, std::function<void(cairo_t*, int, int)> f) {
    auto* fn = new std::function<void(cairo_t*, int, int)>(std::move(f));
    gtk_drawing_area_set_draw_func(GTK_DRAWING_AREA(area), [](GtkDrawingArea*, cairo_t* cr, int w, int h, gpointer d) {
        (*static_cast<std::function<void(cairo_t*, int, int)>*>(d))(cr, w, h);
    }, fn, [](gpointer d) { delete static_cast<std::function<void(cairo_t*, int, int)>*>(d); });
}

void onCloseRequest(GtkWidget* window, std::function<bool()> f) {
    on<gboolean, GtkWindow*>(window, "close-request", [f](GtkWindow*) -> gboolean { return f(); });
}

// ---- builders --------------------------------------------------------------

void addClass(GtkWidget* w, const char* cls) { gtk_widget_add_css_class(w, cls); }
void removeClass(GtkWidget* w, const char* cls) { gtk_widget_remove_css_class(w, cls); }

GtkWidget* label(const std::string& text, float xalign, bool markup) {
    GtkWidget* l = gtk_label_new(nullptr);
    if(markup)
        gtk_label_set_markup(GTK_LABEL(l), text.c_str());
    else
        gtk_label_set_text(GTK_LABEL(l), text.c_str());
    gtk_label_set_xalign(GTK_LABEL(l), xalign);
    return l;
}

void setButtonText(GtkWidget* b, const std::string& text) {
    // An icon + label button keeps its icon (gtk_button_set_label would replace both)
    GtkWidget* child = gtk_button_get_child(GTK_BUTTON(b));
    if(child && GTK_IS_BOX(child)) {
        for(GtkWidget* c = gtk_widget_get_first_child(child); c; c = gtk_widget_get_next_sibling(c))
            if(GTK_IS_LABEL(c)) {
                gtk_label_set_text_with_mnemonic(GTK_LABEL(c), text.c_str());
                return;
            }
    }
    gtk_button_set_label(GTK_BUTTON(b), text.c_str());
}

GtkWidget* button(const std::string& text, const char* icon, const std::string& tooltip) {
    GtkWidget* b = gtk_button_new();
    if(icon && !text.empty()) {
        GtkWidget* box = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 4);
        gtk_box_append(GTK_BOX(box), gtk_image_new_from_icon_name(icon));
        GtkWidget* l = gtk_label_new_with_mnemonic(text.c_str());
        gtk_label_set_mnemonic_widget(GTK_LABEL(l), b);
        gtk_box_append(GTK_BOX(box), l);
        gtk_button_set_child(GTK_BUTTON(b), box);
    } else if(icon) {
        gtk_button_set_icon_name(GTK_BUTTON(b), icon);
    } else {
        gtk_button_set_label(GTK_BUTTON(b), text.c_str());
        gtk_button_set_use_underline(GTK_BUTTON(b), TRUE);
    }
    if(!tooltip.empty()) gtk_widget_set_tooltip_text(b, tooltip.c_str());
    return b;
}

GtkWidget* iconButton(const char* icon, const std::string& tooltip) {
    GtkWidget* b = gtk_button_new_from_icon_name(icon);
    gtk_widget_set_tooltip_text(b, tooltip.c_str());
    return b;
}

GtkWidget* hbox(int spacing) { return gtk_box_new(GTK_ORIENTATION_HORIZONTAL, spacing); }
GtkWidget* vbox(int spacing) { return gtk_box_new(GTK_ORIENTATION_VERTICAL, spacing); }

GtkWidget* scrolled(GtkWidget* child, bool hscroll) {
    GtkWidget* sw = gtk_scrolled_window_new();
    // Classic scrollbars that stay visible, not GTK 4's thin ones that only show while scrolling
    gtk_scrolled_window_set_overlay_scrolling(GTK_SCROLLED_WINDOW(sw), FALSE);
    gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(sw), hscroll ? GTK_POLICY_AUTOMATIC : GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
    if(child) gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(sw), child);
    return sw;
}

GtkWidget* section(const std::string& title) {
    GtkWidget* l = label("<b>" + htmlEscape(title) + "</b>", 0, true);
    addClass(l, "bg-section");
    return l;
}

GtkWidget* newMenu() {
    GtkWidget* m = gtk_box_new(GTK_ORIENTATION_VERTICAL, 0);
    addClass(m, "bg-menu");
    return m;
}

// Closes the popover a menu item is in
static void popdownFrom(GtkWidget* w) {
    if(GtkWidget* p = gtk_widget_get_ancestor(w, GTK_TYPE_POPOVER)) gtk_popover_popdown(GTK_POPOVER(p));
}

GtkWidget* menuItem(GtkWidget* menu, const std::string& text, std::function<void()> f) {
    // "Text\tCtrl+T": the shortcut is shown on the right
    size_t tab = text.find('\t');
    GtkWidget* item = gtk_button_new();
    gtk_button_set_has_frame(GTK_BUTTON(item), FALSE);
    GtkWidget* row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 24);
    GtkWidget* l = gtk_label_new_with_mnemonic(text.substr(0, tab).c_str());
    gtk_label_set_mnemonic_widget(GTK_LABEL(l), item);
    gtk_label_set_xalign(GTK_LABEL(l), 0);
    gtk_widget_set_hexpand(l, TRUE);
    gtk_box_append(GTK_BOX(row), l);
    if(tab != std::string::npos) {
        GtkWidget* accel = gtk_label_new(text.substr(tab + 1).c_str());
        addClass(accel, "dim-label");
        gtk_box_append(GTK_BOX(row), accel);
    }
    gtk_button_set_child(GTK_BUTTON(item), row);
    addClass(item, "bg-menuitem");
    onClicked(item, [item, f] {
        popdownFrom(item);
        // After the popover is gone: the action may open a dialog
        auto* fn = new std::function<void()>(f);
        g_idle_add_full(G_PRIORITY_DEFAULT_IDLE, [](gpointer d) -> gboolean {
            (*static_cast<std::function<void()>*>(d))();
            return G_SOURCE_REMOVE;
        }, fn, [](gpointer d) { delete static_cast<std::function<void()>*>(d); });
    });
    gtk_box_append(GTK_BOX(menu), item);
    return item;
}

GtkWidget* checkMenuItem(GtkWidget* menu, const std::string& text, bool active, std::function<void(bool)> f) {
    GtkWidget* item = gtk_check_button_new_with_mnemonic(text.c_str());
    gtk_check_button_set_active(GTK_CHECK_BUTTON(item), active);
    addClass(item, "bg-menuitem");
    on<void, GtkCheckButton*>(item, "toggled", [item, f](GtkCheckButton* b) {
        bool on = gtk_check_button_get_active(b);
        popdownFrom(item);
        f(on);
    });
    gtk_box_append(GTK_BOX(menu), item);
    return item;
}

GtkWidget* subMenu(GtkWidget* menu, const std::string& text) {
    GtkWidget* ex = gtk_expander_new_with_mnemonic(text.c_str());
    addClass(ex, "bg-menuitem");
    GtkWidget* inner = newMenu();
    gtk_widget_set_margin_start(inner, 12);
    gtk_expander_set_child(GTK_EXPANDER(ex), inner);
    gtk_box_append(GTK_BOX(menu), ex);
    return inner;
}

void menuSeparator(GtkWidget* menu) { gtk_box_append(GTK_BOX(menu), gtk_separator_new(GTK_ORIENTATION_HORIZONTAL)); }

void popupMenu(GtkWidget* menu, GtkWidget* parent, double x, double y) {
    GtkWidget* pop = gtk_popover_new();
    gtk_popover_set_has_arrow(GTK_POPOVER(pop), FALSE);
    gtk_widget_set_halign(pop, GTK_ALIGN_START);
    addClass(pop, "bg-menu");
    gtk_popover_set_child(GTK_POPOVER(pop), menu);
    gtk_widget_set_parent(pop, parent);
    if(x >= 0 && y >= 0) {
        GdkRectangle r{(int)x, (int)y, 1, 1};
        gtk_popover_set_pointing_to(GTK_POPOVER(pop), &r);
        gtk_popover_set_position(GTK_POPOVER(pop), GTK_POS_BOTTOM);
    }
    // Freed once closed
    g_signal_connect(pop, "closed", G_CALLBACK(+[](GtkWidget* p, gpointer) {
        g_idle_add([](gpointer p) -> gboolean {
            gtk_widget_unparent(GTK_WIDGET(p));
            return G_SOURCE_REMOVE;
        }, p);
    }), nullptr);
    gtk_popover_popup(GTK_POPOVER(pop));
}

void setWindowClass(GtkWidget* window, const std::string& suffix) {
    g_object_set_data_full(G_OBJECT(window), "bg-window-class", g_strdup(suffix.c_str()), g_free);
}

void installWindowClasses() {
#ifdef GDK_WINDOWING_WAYLAND
    // GTK sends the application ID as the app_id when the toplevel is created (on map); this replaces it before
    // the first frame (GtkWidget::map is run-first, so the hook runs after GtkWindow's handler)
    g_type_class_unref(g_type_class_ref(GTK_TYPE_WINDOW));
    g_signal_add_emission_hook(g_signal_lookup("map", GTK_TYPE_WIDGET), 0, [](GSignalInvocationHint*, guint, const GValue* params, gpointer) -> gboolean {
        GObject* obj = G_OBJECT(g_value_get_object(&params[0]));
        if(!GTK_IS_WINDOW(obj)) return TRUE;
        GdkSurface* s = gtk_native_get_surface(GTK_NATIVE(obj));
        if(!s || !GDK_IS_WAYLAND_TOPLEVEL(s)) return TRUE;
        auto* suffix = static_cast<const char*>(g_object_get_data(obj, "bg-window-class"));
        std::string id = "booru-grabber";
        if(!suffix)
            id += "-dialog";
        else if(*suffix)
            id += std::string("-") + suffix;
        gdk_wayland_toplevel_set_application_id(GDK_TOPLEVEL(s), id.c_str());
        return TRUE;
    }, nullptr, nullptr);
#endif
}

void treeViewMenu(GtkWidget* view, std::function<void(GtkWidget* menu)> build) {
    auto show = [view, build](double x, double y) {
        GtkWidget* menu = newMenu();
        build(menu);
        if(!gtk_widget_get_first_child(menu)) {
            g_object_ref_sink(menu);
            g_object_unref(menu);
            return;
        }
        popupMenu(menu, view, x, y);
    };
    onButtonPress(view, [view, show](const Click& c) {
        if(c.button != GDK_BUTTON_SECONDARY) return false;
        int bx = 0, by = 0;
        gtk_tree_view_convert_widget_to_bin_window_coords(GTK_TREE_VIEW(view), (int)c.x, (int)c.y, &bx, &by);
        GtkTreePath* path = nullptr;
        if(gtk_tree_view_get_path_at_pos(GTK_TREE_VIEW(view), bx, by, &path, nullptr, nullptr, nullptr)) {
            GtkTreeSelection* sel = gtk_tree_view_get_selection(GTK_TREE_VIEW(view));
            if(!gtk_tree_selection_path_is_selected(sel, path)) {
                gtk_tree_selection_unselect_all(sel);
                gtk_tree_selection_select_path(sel, path);
                gtk_tree_view_set_cursor(GTK_TREE_VIEW(view), path, nullptr, FALSE);
            }
            gtk_tree_path_free(path);
        }
        show(c.x, c.y);
        return true;
    });
    onKeyPress(view, [show](const Key& k) {
        if(k.keyval == GDK_KEY_Menu || (k.keyval == GDK_KEY_F10 && (k.state & GDK_SHIFT_MASK))) {
            show(-1, -1);
            return true;
        }
        return false;
    });
}

GtkWidget* buttonMenuItem(GtkWidget* menu, const std::string& text, GtkWidget* button) {
    GtkWidget* item = menuItem(menu, text, [button] { gtk_button_clicked(GTK_BUTTON(button)); });
    gtk_widget_set_sensitive(item, gtk_widget_is_sensitive(button));
    return item;
}

std::vector<std::string> selectedColumnText(GtkWidget* view, int column) {
    std::vector<std::string> out;
    GtkTreeModel* model = nullptr;
    GList* rows = gtk_tree_selection_get_selected_rows(gtk_tree_view_get_selection(GTK_TREE_VIEW(view)), &model);
    for(GList* l = rows; l; l = l->next) {
        GtkTreeIter it;
        if(!gtk_tree_model_get_iter(model, &it, (GtkTreePath*)l->data)) continue;
        gchar* v = nullptr;
        gtk_tree_model_get(model, &it, column, &v, -1);
        if(v) out.push_back(v);
        g_free(v);
    }
    g_list_free_full(rows, (GDestroyNotify)gtk_tree_path_free);
    return out;
}

void compactSpin(GtkWidget* s) {
    // Desktop style: a number field without GTK 4's large -/+ buttons; the mouse wheel and the arrow keys still step it
    for(GtkWidget* c = gtk_widget_get_first_child(s); c; c = gtk_widget_get_next_sibling(c))
        if(GTK_IS_BUTTON(c)) gtk_widget_set_visible(c, FALSE);
}

GtkWidget* spin(double min, double max, double value, double step) {
    GtkWidget* s = gtk_spin_button_new_with_range(min, max, step);
    gtk_spin_button_set_value(GTK_SPIN_BUTTON(s), value);
    compactSpin(s);
    return s;
}

GtkWidget* entry(const std::string& text, const std::string& placeholder) {
    GtkWidget* e = gtk_entry_new();
    gtk_entry_set_text((e), text.c_str());
    if(!placeholder.empty()) gtk_entry_set_placeholder_text(GTK_ENTRY(e), placeholder.c_str());
    return e;
}

std::string entryText(GtkWidget* e) { return gtk_entry_get_text((e)); }

GtkWidget* combo(const StringList& ids, const StringList& labels, const std::string& active) {
    GtkWidget* c = gtk_combo_box_text_new();
    for(size_t i = 0; i < ids.size(); i++) gtk_combo_box_text_append(GTK_COMBO_BOX_TEXT(c), ids[i].c_str(), (i < labels.size() ? labels[i] : ids[i]).c_str());
    if(!gtk_combo_box_set_active_id(GTK_COMBO_BOX(c), active.c_str()) && !ids.empty()) gtk_combo_box_set_active(GTK_COMBO_BOX(c), 0);
    return c;
}

std::string comboId(GtkWidget* c) {
    const char* id = gtk_combo_box_get_active_id(GTK_COMBO_BOX(c));
    return id ? id : "";
}

GtkWidget* grid() {
    GtkWidget* g = gtk_grid_new();
    gtk_grid_set_row_spacing(GTK_GRID(g), 6);
    gtk_grid_set_column_spacing(GTK_GRID(g), 12);
    return g;
}

void gridRow(GtkWidget* g, int row, const std::string& text, GtkWidget* widget, const std::string& tooltip) {
    GtkWidget* l = label(text);
    gtk_widget_set_valign(l, GTK_ALIGN_CENTER);
    gtk_grid_attach(GTK_GRID(g), l, 0, row, 1, 1);
    gtk_widget_set_hexpand(widget, TRUE);
    gtk_grid_attach(GTK_GRID(g), widget, 1, row, 1, 1);
    if(!tooltip.empty()) {
        gtk_widget_set_tooltip_text(l, tooltip.c_str());
        gtk_widget_set_tooltip_text(widget, tooltip.c_str());
    }
}

// ---- dialogs ---------------------------------------------------------------

GtkWindow* toplevel(GtkWidget* w) {
    if(!w) return nullptr;
    GtkRoot* t = gtk_widget_get_root(w);
    return t && GTK_IS_WINDOW(t) ? GTK_WINDOW(t) : nullptr;
}

void message(GtkWindow* parent, const std::string& title, const std::string& text, GtkMessageType type) {
    GtkWidget* d = gtk_message_dialog_new(parent, GTK_DIALOG_MODAL, type, GTK_BUTTONS_OK, "%s", title.c_str());
    if(!text.empty()) gtk_message_dialog_format_secondary_text(GTK_MESSAGE_DIALOG(d), "%s", text.c_str());
    addClass(d, "bg");
    dialogRun(GTK_DIALOG(d));
    gtk_window_destroy(GTK_WINDOW(d));
}

bool confirm(GtkWindow* parent, const std::string& title, const std::string& text) {
    GtkWidget* d = gtk_message_dialog_new(parent, GTK_DIALOG_MODAL, GTK_MESSAGE_QUESTION, GTK_BUTTONS_YES_NO, "%s", title.c_str());
    if(!text.empty()) gtk_message_dialog_format_secondary_text(GTK_MESSAGE_DIALOG(d), "%s", text.c_str());
    addClass(d, "bg");
    bool ok = dialogRun(GTK_DIALOG(d)) == GTK_RESPONSE_YES;
    gtk_window_destroy(GTK_WINDOW(d));
    return ok;
}

GtkWidget* dialog(GtkWindow* parent, const std::string& title, int width, int height) {
    GtkWidget* d = gtk_dialog_new_with_buttons(title.c_str(), parent, (GtkDialogFlags)(GTK_DIALOG_MODAL | GTK_DIALOG_DESTROY_WITH_PARENT),
                                               "_Cancel", GTK_RESPONSE_CANCEL, "_OK", GTK_RESPONSE_OK, nullptr);
    gtk_dialog_set_default_response(GTK_DIALOG(d), GTK_RESPONSE_OK);
    if(width > 0 || height > 0) gtk_window_set_default_size(GTK_WINDOW(d), width, height);
    addClass(d, "bg");
    GtkWidget* content = gtk_dialog_get_content_area(GTK_DIALOG(d));
    compat::setMargins(content, 12);
    gtk_box_set_spacing(GTK_BOX(content), 8);
    return d;
}

GtkWidget* dialogContent(GtkWidget* d) { return gtk_dialog_get_content_area(GTK_DIALOG(d)); }

bool askText(GtkWindow* parent, const std::string& title, const std::string& text, std::string& value) {
    GtkWidget* d = dialog(parent, title, 420);
    GtkWidget* e = entry(value);
    gtk_entry_set_activates_default(GTK_ENTRY(e), TRUE);
    gtk_box_pack_start(GTK_BOX(dialogContent(d)), label(text), FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(dialogContent(d)), e, FALSE, FALSE, 0);
    gtk_widget_show_all(d);
    bool ok = dialogRun(GTK_DIALOG(d)) == GTK_RESPONSE_OK;
    if(ok) value = entryText(e);
    gtk_window_destroy(GTK_WINDOW(d));
    return ok;
}

#ifndef _WIN32
namespace {
// GTK 3 sends the starting folder to the file chooser portal only for "Save" dialogs, so pickers open in
// their recent folders. This asks the portal directly (OpenFile, directory=true, current_folder).
// Returns false when there is no portal (the caller then uses GTK's own dialog).
bool portalChooseFolder(GtkWindow* parent, const std::string& title, const std::string& init, std::string& result) {
    GDBusConnection* bus = g_bus_get_sync(G_BUS_TYPE_SESSION, nullptr, nullptr);
    if(!bus) return false;
    struct State {
        GMainLoop* loop = g_main_loop_new(nullptr, FALSE);
        GDBusConnection* bus;
        std::string title, init, parentHandle, result;
        bool ok = false, called = false;
        guint sub = 0;
    } st;
    st.bus = bus;
    st.title = title;
    st.init = init;

    auto call = [](State* st) {
        std::string sender = g_dbus_connection_get_unique_name(st->bus) + 1;  // without ':'
        for(char& c : sender)
            if(c == '.') c = '_';
        std::string token = "bg" + std::to_string(g_random_int());
        std::string path = "/org/freedesktop/portal/desktop/request/" + sender + "/" + token;
        st->sub = g_dbus_connection_signal_subscribe(st->bus, "org.freedesktop.portal.Desktop", "org.freedesktop.portal.Request", "Response", path.c_str(),
                                                     nullptr, G_DBUS_SIGNAL_FLAGS_NO_MATCH_RULE, [](GDBusConnection*, const gchar*, const gchar*, const gchar*, const gchar*, GVariant* params, gpointer p) {
            auto* st = static_cast<State*>(p);
            guint32 response = 2;
            GVariant* results = nullptr;
            g_variant_get(params, "(u@a{sv})", &response, &results);
            const gchar** uris = nullptr;
            if(response == 0 && results && g_variant_lookup(results, "uris", "^a&s", &uris) && uris && uris[0]) {
                gchar* f = g_filename_from_uri(uris[0], nullptr, nullptr);
                if(f) st->result = f;
                g_free(f);
            }
            g_free(uris);
            if(results) g_variant_unref(results);
            st->ok = true;
            g_main_loop_quit(st->loop);
        }, st, nullptr);
        GVariantBuilder opts;
        g_variant_builder_init(&opts, G_VARIANT_TYPE_VARDICT);
        g_variant_builder_add(&opts, "{sv}", "handle_token", g_variant_new_string(token.c_str()));
        g_variant_builder_add(&opts, "{sv}", "directory", g_variant_new_boolean(TRUE));
        g_variant_builder_add(&opts, "{sv}", "modal", g_variant_new_boolean(TRUE));
        g_variant_builder_add(&opts, "{sv}", "accept_label", g_variant_new_string("_Select"));
        if(!st->init.empty()) g_variant_builder_add(&opts, "{sv}", "current_folder", g_variant_new_bytestring(st->init.c_str()));
        g_dbus_connection_call(st->bus, "org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop", "org.freedesktop.portal.FileChooser", "OpenFile",
                               g_variant_new("(ssa{sv})", st->parentHandle.c_str(), st->title.c_str(), &opts), G_VARIANT_TYPE("(o)"), G_DBUS_CALL_FLAGS_NONE, -1,
                               nullptr, [](GObject* src, GAsyncResult* res, gpointer p) {
            auto* st = static_cast<State*>(p);
            GError* err = nullptr;
            GVariant* v = g_dbus_connection_call_finish(G_DBUS_CONNECTION(src), res, &err);
            if(v) {
                g_variant_unref(v);
                st->called = true;
                return;
            }
            g_error_free(err);  // no portal: fall back
            g_main_loop_quit(st->loop);
        }, st);
    };

    GdkSurface* gw = parent ? gtk_native_get_surface(GTK_NATIVE(parent)) : nullptr;
    bool exporting = false;
#ifdef GDK_WINDOWING_WAYLAND
    if(gw && GDK_IS_WAYLAND_TOPLEVEL(gw)) {
        exporting = gdk_wayland_toplevel_export_handle(GDK_TOPLEVEL(gw), [](GdkToplevel*, const char* handle, gpointer p) {
            auto* st = static_cast<State*>(p);
            st->parentHandle = std::string("wayland:") + handle;
            reinterpret_cast<void (*)(State*)>(g_object_get_data(G_OBJECT(st->bus), "bg-portal-call"))(st);
        }, &st, nullptr);
    }
#endif
    void (*callFn)(State*) = call;
    g_object_set_data(G_OBJECT(bus), "bg-portal-call", reinterpret_cast<gpointer>(callFn));
    if(!exporting) callFn(&st);
    if(parent) gtk_widget_set_sensitive(GTK_WIDGET(parent), FALSE);
    g_main_loop_run(st.loop);
    if(parent) gtk_widget_set_sensitive(GTK_WIDGET(parent), TRUE);
#ifdef GDK_WINDOWING_WAYLAND
    if(exporting) gdk_wayland_toplevel_drop_exported_handle(GDK_TOPLEVEL(gw), st.parentHandle.substr(8).c_str());
#endif
    if(st.sub) g_dbus_connection_signal_unsubscribe(bus, st.sub);
    g_object_set_data(G_OBJECT(bus), "bg-portal-call", nullptr);
    g_main_loop_unref(st.loop);
    g_object_unref(bus);
    if(!st.ok) return false;
    result = st.result;
    return true;
}
}  // namespace
#endif

std::string chooseFolder(GtkWindow* parent, const std::string& title, const std::string& initial) {
#ifndef _WIN32
    {
        std::string init = expandHome(initial), result;
        if(!isDir(init)) init.clear();
        if(portalChooseFolder(parent, title, init, result)) return result;
    }
#endif
    // GtkFileDialog (GTK 4.10+), waited for in a nested loop like the dialogs
    struct State {
        GMainLoop* loop = g_main_loop_new(nullptr, FALSE);
        std::string result;
    } st;
    GtkFileDialog* fd = gtk_file_dialog_new();
    gtk_file_dialog_set_title(fd, title.c_str());
    std::string init = expandHome(initial);
    if(!init.empty() && isDir(init)) {
        GFile* f = g_file_new_for_path(init.c_str());
        gtk_file_dialog_set_initial_folder(fd, f);
        g_object_unref(f);
    }
    gtk_file_dialog_select_folder(fd, parent, nullptr, [](GObject* src, GAsyncResult* res, gpointer p) {
        auto* st = static_cast<State*>(p);
        if(GFile* f = gtk_file_dialog_select_folder_finish(GTK_FILE_DIALOG(src), res, nullptr)) {
            if(char* path = g_file_get_path(f)) {
                st->result = path;
                g_free(path);
            }
            g_object_unref(f);
        }
        g_main_loop_quit(st->loop);
    }, &st);
    g_main_loop_run(st.loop);
    g_main_loop_unref(st.loop);
    g_object_unref(fd);
    return st.result;
}

std::string chooseFile(GtkWindow* parent, const std::string& title, bool save, const std::string& initial, const std::string& filterName,
                       const std::string& pattern) {
    struct State {
        GMainLoop* loop = g_main_loop_new(nullptr, FALSE);
        std::string result;
        bool save;
    } st;
    st.save = save;
    GtkFileDialog* fd = gtk_file_dialog_new();
    gtk_file_dialog_set_title(fd, title.c_str());
    std::string init = expandHome(initial);
    if(!init.empty()) {
        std::string dir = isDir(init) ? init : dirName(init);
        if(isDir(dir)) {
            GFile* f = g_file_new_for_path(dir.c_str());
            gtk_file_dialog_set_initial_folder(fd, f);
            g_object_unref(f);
        }
        if(save && !isDir(init)) gtk_file_dialog_set_initial_name(fd, baseName(init).c_str());
    }
    if(!pattern.empty()) {
        GtkFileFilter* f = gtk_file_filter_new();
        gtk_file_filter_set_name(f, filterName.c_str());
        for(auto& p : split(pattern, ';', true)) gtk_file_filter_add_pattern(f, p.c_str());
        GListStore* filters = g_list_store_new(GTK_TYPE_FILE_FILTER);
        g_list_store_append(filters, f);
        gtk_file_dialog_set_filters(fd, G_LIST_MODEL(filters));
        gtk_file_dialog_set_default_filter(fd, f);
        g_object_unref(filters);
        g_object_unref(f);
    }
    auto done = [](GObject* src, GAsyncResult* res, gpointer p) {
        auto* st = static_cast<State*>(p);
        GFile* f = st->save ? gtk_file_dialog_save_finish(GTK_FILE_DIALOG(src), res, nullptr) : gtk_file_dialog_open_finish(GTK_FILE_DIALOG(src), res, nullptr);
        if(f) {
            if(char* path = g_file_get_path(f)) {
                st->result = path;
                g_free(path);
            }
            g_object_unref(f);
        }
        g_main_loop_quit(st->loop);
    };
    if(save)
        gtk_file_dialog_save(fd, parent, nullptr, done, &st);
    else
        gtk_file_dialog_open(fd, parent, nullptr, done, &st);
    g_main_loop_run(st.loop);
    g_main_loop_unref(st.loop);
    g_object_unref(fd);
    return st.result;
}

void copyToClipboard(const std::string& text) {
    gdk_clipboard_set_text(gdk_display_get_clipboard(gdk_display_get_default()), text.c_str());
}

// ---- images ----------------------------------------------------------------

GdkPixbuf* scaleToFit(GdkPixbuf* src, int maxW, int maxH, bool upscale) {
    if(!src) return nullptr;
    int w = gdk_pixbuf_get_width(src), h = gdk_pixbuf_get_height(src);
    if(maxW <= 0 || maxH <= 0 || (!upscale && w <= maxW && h <= maxH)) return GDK_PIXBUF(g_object_ref(src));
    double scale = std::min((double)maxW / w, (double)maxH / h);
    int nw = std::max(1, (int)(w * scale)), nh = std::max(1, (int)(h * scale));
    return gdk_pixbuf_scale_simple(src, nw, nh, GDK_INTERP_BILINEAR);
}

GdkPixbuf* pixbufFromData(const std::string& data, int maxW, int maxH) {
    if(data.empty()) return nullptr;
    GdkPixbufLoader* loader = gdk_pixbuf_loader_new();
    GError* err = nullptr;
    gdk_pixbuf_loader_write(loader, (const guchar*)data.data(), data.size(), &err);
    if(err) g_clear_error(&err);
    gdk_pixbuf_loader_close(loader, &err);
    if(err) g_clear_error(&err);
    GdkPixbuf* pb = gdk_pixbuf_loader_get_pixbuf(loader);
    GdkPixbuf* out = nullptr;
    if(pb) {
        GdkPixbuf* rotated = gdk_pixbuf_apply_embedded_orientation(pb);
        out = scaleToFit(rotated ? rotated : pb, maxW, maxH);
        if(rotated) g_object_unref(rotated);
    }
    g_object_unref(loader);
    return out;
}

GdkPixbuf* appIcon(int size) {
    std::string path = paths::findData("booru-grabber.png");
    if(path.empty()) return nullptr;
    return gdk_pixbuf_new_from_file_at_size(path.c_str(), size, size, nullptr);
}

GdkTexture* textureFromPixbuf(GdkPixbuf* p) {
    if(!p) return nullptr;
    GBytes* bytes = gdk_pixbuf_read_pixel_bytes(p);
    GdkTexture* t = gdk_memory_texture_new(gdk_pixbuf_get_width(p), gdk_pixbuf_get_height(p),
                                           gdk_pixbuf_get_has_alpha(p) ? GDK_MEMORY_R8G8B8A8 : GDK_MEMORY_R8G8B8, bytes, (gsize)gdk_pixbuf_get_rowstride(p));
    g_bytes_unref(bytes);
    return t;
}

void imageSetPixbuf(GtkWidget* image, GdkPixbuf* p) {
    GdkTexture* t = textureFromPixbuf(p);
    if(GTK_IS_PICTURE(image))
        gtk_picture_set_paintable(GTK_PICTURE(image), t ? GDK_PAINTABLE(t) : nullptr);
    else {
        gtk_image_set_from_paintable(GTK_IMAGE(image), t ? GDK_PAINTABLE(t) : nullptr);
        // GtkImage draws paintables at the icon size: show the picture at its own size
        if(p) gtk_image_set_pixel_size(GTK_IMAGE(image), std::max(gdk_pixbuf_get_width(p), gdk_pixbuf_get_height(p)));
    }
    if(t) g_object_unref(t);
}

GtkWidget* imageFromPixbuf(GdkPixbuf* p) {
    GtkWidget* i = gtk_image_new();
    imageSetPixbuf(i, p);
    if(p) gtk_image_set_pixel_size(GTK_IMAGE(i), std::max(gdk_pixbuf_get_width(p), gdk_pixbuf_get_height(p)));
    return i;
}

// ---- tag colours -------------------------------------------------------------

std::string tagColor(const std::string& key) {
    static const std::map<std::string, std::string> defaults{
        {"artists", "#aa0000"}, {"circles", "#55bbff"},   {"copyrights", "#aa00aa"},   {"characters", "#00aa00"},
        {"species", "#ee6600"}, {"metas", "#ee6600"},     {"models", "#00aaff"},       {"generals", ""},
        {"favorites", "#ffaaff"}, {"keptForLater", "#aaaa00"}, {"blacklisteds", "#444444"}, {"ignoreds", "#777777"}};
    auto it = defaults.find(key);
    std::string def = it == defaults.end() ? "" : it->second;
    Profile* p = app().profile;
    std::string v = p ? p->settings().get("Coloring/Colors/" + key, def) : def;
    // General tags follow the theme's text colour unless the user picked one explicitly
    if(key == "generals" && (v == "#000000" || v == "#ffffff") && !(p && p->settings().containsOwn("Coloring/Colors/generals"))) return "";
    return v;
}

std::string tagColorKey(const std::string& tag, const std::string& type) {
    Profile* p = app().profile;
    if(p) {
        for(auto& f : p->favorites())
            if(f.name == tag) return "favorites";
        if(contains(p->keptForLater(), tag)) return "keptForLater";
        if(containsCi(p->ignored(), tag)) return "ignoreds";
        if(p->blacklist().contains(tag)) return "blacklisteds";
    }
    std::string plural = type + (endsWith(type, "s") ? "" : "s");
    static const StringList known{"artists", "circles", "copyrights", "characters", "species", "metas", "models", "generals"};
    return contains(known, plural) ? plural : "generals";
}

std::string formatThousands(long long n) {
    std::string d = std::to_string(n < 0 ? -n : n), out;
    for(size_t i = 0; i < d.size(); i++) {
        if(i > 0 && (d.size() - i) % 3 == 0) out += ',';
        out += d[i];
    }
    return (n < 0 ? "-" : "") + out;
}

std::string tagMarkup(const std::string& text, const std::string& type, int count, bool showCount) {
    std::string color = tagColor(tagColorKey(text, type));
    std::string display = htmlEscape(replaceAll(text, "_", " "));
    std::string out = color.empty() ? display : "<span foreground=\"" + color + "\">" + display + "</span>";
    if(showCount && count > 0) out += " <small><span alpha=\"60%\">(" + formatThousands(count) + ")</span></small>";
    return out;
}

}  // namespace bg::gui
