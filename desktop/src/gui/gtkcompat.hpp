// GTK 4 versions of the GTK 3 calls the GUI was written with, so most call sites stay as they are.
// Containers: GTK 4 has no GtkContainer; gtk_container_add() picks the right call for the parent's type.
#pragma once

#include <gtk/gtk.h>

#include <string>

namespace bg::gui::compat {

inline void updateSpacer(GtkBox* box);

// End-packed children of a box sit after this expanding spacer (GTK 4 boxes only append)
inline GtkWidget* boxSpacer(GtkBox* box) {
    auto* s = static_cast<GtkWidget*>(g_object_get_data(G_OBJECT(box), "bg-end-spacer"));
    if(s) return s;
    s = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 0);
    gtk_widget_set_can_target(s, FALSE);
    gtk_widget_set_focusable(s, FALSE);
    gtk_box_append(box, s);
    g_object_set_data(G_OBJECT(box), "bg-end-spacer", s);
    g_signal_connect(box, "map", G_CALLBACK(+[](GtkWidget* b, gpointer) { updateSpacer(GTK_BOX(b)); }), nullptr);
    return s;
}

inline void setExpand(GtkBox* box, GtkWidget* w, bool expand) {
    if(gtk_orientable_get_orientation(GTK_ORIENTABLE(box)) == GTK_ORIENTATION_HORIZONTAL)
        gtk_widget_set_hexpand(w, expand);
    else
        gtk_widget_set_vexpand(w, expand);
}

// GTK 3's pack_end left the free space between the start and the end children only when none of them expanded: the
// spacer takes it only then (otherwise GTK 4 would share it out, e.g. halving the sidebar's tag list). Checked again
// when the box is shown, for children made to expand after they were packed.
inline void updateSpacer(GtkBox* box) {  // NOLINT(readability-inconsistent-declaration-parameter-name)
    auto* s = static_cast<GtkWidget*>(g_object_get_data(G_OBJECT(box), "bg-end-spacer"));
    if(!s) return;
    bool horizontal = gtk_orientable_get_orientation(GTK_ORIENTABLE(box)) == GTK_ORIENTATION_HORIZONTAL;
    bool other = false;
    for(GtkWidget* c = gtk_widget_get_first_child(GTK_WIDGET(box)); c && !other; c = gtk_widget_get_next_sibling(c))
        if(c != s && gtk_widget_get_visible(c)) other = horizontal ? gtk_widget_compute_expand(c, GTK_ORIENTATION_HORIZONTAL)
                                                                   : gtk_widget_compute_expand(c, GTK_ORIENTATION_VERTICAL);
    if(horizontal)
        gtk_widget_set_hexpand(s, !other);
    else
        gtk_widget_set_vexpand(s, !other);
}

inline void setMargins(GtkWidget* w, int m) {
    gtk_widget_set_margin_start(w, m);
    gtk_widget_set_margin_end(w, m);
    gtk_widget_set_margin_top(w, m);
    gtk_widget_set_margin_bottom(w, m);
}

}  // namespace bg::gui::compat

#define GTK_CONTAINER(w) GTK_WIDGET(w)
typedef GtkWidget GtkContainer;

inline void gtk_box_pack_start(GtkBox* box, GtkWidget* w, gboolean expand, gboolean fill, guint padding) {
    (void)fill;
    GtkWidget* spacer = static_cast<GtkWidget*>(g_object_get_data(G_OBJECT(box), "bg-end-spacer"));
    if(spacer)
        gtk_box_insert_child_after(box, w, gtk_widget_get_prev_sibling(spacer));
    else
        gtk_box_append(box, w);
    if(expand) bg::gui::compat::setExpand(box, w, true);
    bg::gui::compat::updateSpacer(box);
    if(padding) {
        if(gtk_orientable_get_orientation(GTK_ORIENTABLE(box)) == GTK_ORIENTATION_HORIZONTAL) {
            gtk_widget_set_margin_start(w, (int)padding);
            gtk_widget_set_margin_end(w, (int)padding);
        } else {
            gtk_widget_set_margin_top(w, (int)padding);
            gtk_widget_set_margin_bottom(w, (int)padding);
        }
    }
}

inline void gtk_box_pack_end(GtkBox* box, GtkWidget* w, gboolean expand, gboolean fill, guint padding) {
    (void)fill;
    GtkWidget* spacer = bg::gui::compat::boxSpacer(box);
    gtk_box_insert_child_after(box, w, spacer);
    if(expand) bg::gui::compat::setExpand(box, w, true);
    bg::gui::compat::updateSpacer(box);
    if(padding) bg::gui::compat::setMargins(w, (int)padding);
}

inline void gtk_container_add(GtkWidget* parent, GtkWidget* child) {
    if(GTK_IS_BOX(parent))
        gtk_box_append(GTK_BOX(parent), child);
    else if(GTK_IS_WINDOW(parent))
        gtk_window_set_child(GTK_WINDOW(parent), child);
    else if(GTK_IS_SCROLLED_WINDOW(parent))
        gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(parent), child);
    else if(GTK_IS_FRAME(parent))
        gtk_frame_set_child(GTK_FRAME(parent), child);
    else if(GTK_IS_BUTTON(parent))
        gtk_button_set_child(GTK_BUTTON(parent), child);
    else if(GTK_IS_POPOVER(parent))
        gtk_popover_set_child(GTK_POPOVER(parent), child);
    else if(GTK_IS_REVEALER(parent))
        gtk_revealer_set_child(GTK_REVEALER(parent), child);
    else if(GTK_IS_EXPANDER(parent))
        gtk_expander_set_child(GTK_EXPANDER(parent), child);
    else if(GTK_IS_OVERLAY(parent))
        gtk_overlay_set_child(GTK_OVERLAY(parent), child);
    else if(GTK_IS_VIEWPORT(parent))
        gtk_viewport_set_child(GTK_VIEWPORT(parent), child);
    else if(GTK_IS_LIST_BOX(parent))
        gtk_list_box_append(GTK_LIST_BOX(parent), child);
    else if(GTK_IS_FLOW_BOX(parent))
        gtk_flow_box_append(GTK_FLOW_BOX(parent), child);
    else if(GTK_IS_LIST_BOX_ROW(parent))
        gtk_list_box_row_set_child(GTK_LIST_BOX_ROW(parent), child);
    else if(GTK_IS_FLOW_BOX_CHILD(parent))
        gtk_flow_box_child_set_child(GTK_FLOW_BOX_CHILD(parent), child);
    else if(GTK_IS_PANED(parent)) {
        if(!gtk_paned_get_start_child(GTK_PANED(parent)))
            gtk_paned_set_start_child(GTK_PANED(parent), child);
        else
            gtk_paned_set_end_child(GTK_PANED(parent), child);
    } else
        g_warning("gtk_container_add: unsupported parent %s", G_OBJECT_TYPE_NAME(parent));
}

inline void gtk_container_remove(GtkWidget* parent, GtkWidget* child) {
    if(GTK_IS_BOX(parent))
        gtk_box_remove(GTK_BOX(parent), child);
    else if(GTK_IS_LIST_BOX(parent))
        gtk_list_box_remove(GTK_LIST_BOX(parent), child);
    else if(GTK_IS_FLOW_BOX(parent))
        gtk_flow_box_remove(GTK_FLOW_BOX(parent), child);
    else if(GTK_IS_STACK(parent))
        gtk_stack_remove(GTK_STACK(parent), child);
    else
        gtk_widget_unparent(child);
}

inline void gtk_container_set_border_width(GtkWidget* w, guint n) {
    if(GTK_IS_WINDOW(w)) {
        if(GtkWidget* c = gtk_window_get_child(GTK_WINDOW(w))) bg::gui::compat::setMargins(c, (int)n);
        return;
    }
    bg::gui::compat::setMargins(w, (int)n);
}

inline void gtk_widget_show_all(GtkWidget* w) {
    if(GTK_IS_WINDOW(w))
        gtk_window_present(GTK_WINDOW(w));
    else
        gtk_widget_set_visible(w, TRUE);
}
inline void gtk_widget_show(GtkWidget* w) { gtk_widget_set_visible(w, TRUE); }
inline void gtk_widget_hide(GtkWidget* w) { gtk_widget_set_visible(w, FALSE); }

inline void gtk_widget_destroy(GtkWidget* w) {
    if(GTK_IS_WINDOW(w))
        gtk_window_destroy(GTK_WINDOW(w));
    else if(GtkWidget* p = gtk_widget_get_parent(w))
        gtk_container_remove(p, w);
}

inline GtkWidget* gtk_widget_get_toplevel(GtkWidget* w) {
    GtkRoot* r = gtk_widget_get_root(w);
    return r ? GTK_WIDGET(r) : w;
}

inline const char* gtk_entry_get_text(gpointer e) { return gtk_editable_get_text(GTK_EDITABLE(e)); }
inline void gtk_entry_set_text(gpointer e, const char* t) { gtk_editable_set_text(GTK_EDITABLE(e), t ? t : ""); }

inline void gtk_style_context_add_class_w(GtkWidget* w, const char* c) { gtk_widget_add_css_class(w, c); }

inline void gtk_label_set_line_wrap(GtkLabel* l, gboolean wrap) { gtk_label_set_wrap(l, wrap); }

inline void gtk_paned_pack1(GtkPaned* p, GtkWidget* w, gboolean resize, gboolean shrink) {
    gtk_paned_set_start_child(p, w);
    gtk_paned_set_resize_start_child(p, resize);
    gtk_paned_set_shrink_start_child(p, shrink);
}
inline void gtk_paned_pack2(GtkPaned* p, GtkWidget* w, gboolean resize, gboolean shrink) {
    gtk_paned_set_end_child(p, w);
    gtk_paned_set_resize_end_child(p, resize);
    gtk_paned_set_shrink_end_child(p, shrink);
}

inline void gtk_window_set_icon(GtkWindow* w, GdkPixbuf*) { gtk_window_set_icon_name(w, "booru-grabber"); }

inline GList* gtk_container_get_children(GtkWidget* w) {
    GList* out = nullptr;
    for(GtkWidget* c = gtk_widget_get_first_child(w); c; c = gtk_widget_get_next_sibling(c))
        if(!g_object_get_data(G_OBJECT(w), "bg-end-spacer") || c != g_object_get_data(G_OBJECT(w), "bg-end-spacer")) out = g_list_append(out, c);
    return out;
}

inline void gtk_button_clicked(GtkButton* b) { g_signal_emit_by_name(b, "clicked"); }

// GTK 4 check buttons are no toggle buttons any more
inline bool toggleActive(gpointer w) {
    return GTK_IS_CHECK_BUTTON(w) ? gtk_check_button_get_active(GTK_CHECK_BUTTON(w)) : gtk_toggle_button_get_active(GTK_TOGGLE_BUTTON(w));
}
inline void setToggleActive(gpointer w, bool on) {
    if(GTK_IS_CHECK_BUTTON(w))
        gtk_check_button_set_active(GTK_CHECK_BUTTON(w), on);
    else
        gtk_toggle_button_set_active(GTK_TOGGLE_BUTTON(w), on);
}

inline void gtk_button_set_image(GtkButton* b, GtkWidget* image) { gtk_button_set_child(b, image); }
inline int gtk_widget_get_allocated_width(GtkWidget* w) { return gtk_widget_get_width(w); }
inline int gtk_widget_get_allocated_height(GtkWidget* w) { return gtk_widget_get_height(w); }
