#include "gui/batchwindow.hpp"

#include "core/profile.hpp"
#include "core/util.hpp"
#include "gui/mainwindow.hpp"

namespace bg::gui {

namespace {
enum { C_STATUS, C_NUM, C_BATCH, C_URL, C_SIZE, C_SPEED, C_PROGRESS, C_PROGRESS_TEXT, C_COUNT };
std::unique_ptr<BatchWindow> g_batch;

bool isSuccess(SaveResult r) {
    return r == SaveResult::Saved || r == SaveResult::Copied || r == SaveResult::Moved || r == SaveResult::Linked || r == SaveResult::Shortcut;
}
}  // namespace

void BatchWindow::open(GtkWindow* parent) {
    if(!g_batch) g_batch.reset(new BatchWindow(parent));
    // A new run after a finished one starts with an empty list
    if(g_batch->m_finished) {
        gtk_list_store_clear(g_batch->m_store);
        g_batch->m_rows.clear();
        g_batch->m_urls.clear();
        g_batch->m_pages.clear();
        g_batch->m_files.clear();
        g_batch->m_lastSaved = -1;
        g_batch->m_pinned = true;
        g_batch->m_done = 0;
        g_batch->m_finished = false;
    }
    gtk_widget_show_all(g_batch->m_window);
    g_batch->updateButtons();
}

void BatchWindow::destroy() { g_batch.reset(); }

GtkWindow* BatchWindow::window() { return g_batch ? GTK_WINDOW(g_batch->m_window) : nullptr; }

BatchWindow::BatchWindow(GtkWindow* parent) {
    m_window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    setWindowClass(m_window, "batch");
    gtk_window_set_title(GTK_WINDOW(m_window), "Batch download");
    gtk_window_set_transient_for(GTK_WINDOW(m_window), parent);
    gtk_window_set_default_size(GTK_WINDOW(m_window), 900, 540);
    GtkWidget* root = vbox(6);
    addClass(root, "bg");
    gtk_container_set_border_width(GTK_CONTAINER(root), 8);

    m_status = label("Downloading images…");
    gtk_box_pack_start(GTK_BOX(root), m_status, FALSE, FALSE, 0);
    m_overall = gtk_progress_bar_new();
    gtk_progress_bar_set_show_text(GTK_PROGRESS_BAR(m_overall), TRUE);
    gtk_widget_set_tooltip_text(m_overall, "All images");
    gtk_box_pack_start(GTK_BOX(root), m_overall, FALSE, FALSE, 0);
    m_file = gtk_progress_bar_new();
    gtk_progress_bar_set_show_text(GTK_PROGRESS_BAR(m_file), TRUE);
    gtk_widget_set_tooltip_text(m_file, "Current file");
    gtk_box_pack_start(GTK_BOX(root), m_file, FALSE, FALSE, 0);

    m_store = gtk_list_store_new(C_COUNT, G_TYPE_STRING, G_TYPE_INT, G_TYPE_STRING, G_TYPE_STRING, G_TYPE_STRING, G_TYPE_STRING, G_TYPE_INT, G_TYPE_STRING);
    m_view = gtk_tree_view_new_with_model(GTK_TREE_MODEL(m_store));
    g_object_unref(m_store);
    const std::vector<std::pair<const char*, int>> columns{{"Status", C_STATUS}, {"#", C_NUM},       {"Batch", C_BATCH},      {"Url", C_URL},
                                                           {"Filesize", C_SIZE}, {"Speed", C_SPEED}, {"Progress", C_PROGRESS}};
    for(auto& [title, col] : columns) {
        GtkTreeViewColumn* c;
        if(col == C_PROGRESS) {
            c = gtk_tree_view_column_new_with_attributes(title, gtk_cell_renderer_progress_new(), "value", C_PROGRESS, "text", C_PROGRESS_TEXT, nullptr);
            gtk_tree_view_column_set_min_width(c, 110);
        } else {
            GtkCellRenderer* r = gtk_cell_renderer_text_new();
            if(col == C_URL) g_object_set(r, "ellipsize", PANGO_ELLIPSIZE_MIDDLE, nullptr);
            c = gtk_tree_view_column_new_with_attributes(title, r, "text", col, nullptr);
            gtk_tree_view_column_set_expand(c, col == C_URL);
            gtk_tree_view_column_set_min_width(c, col == C_URL ? 200 : (col == C_SIZE || col == C_SPEED ? 100 : 40));
        }
        gtk_tree_view_column_set_resizable(c, TRUE);
        gtk_tree_view_append_column(GTK_TREE_VIEW(m_view), c);
    }
    gtk_tree_selection_set_mode(gtk_tree_view_get_selection(GTK_TREE_VIEW(m_view)), GTK_SELECTION_MULTIPLE);
    treeViewMenu(m_view, [this](GtkWidget* menu) { buildMenu(menu); });
    GtkWidget* sc = scrolled(m_view, true);
    GtkAdjustment* adj = gtk_scrolled_window_get_vadjustment(GTK_SCROLLED_WINDOW(sc));
    on<void, GtkAdjustment*>(adj, "value-changed", [this](GtkAdjustment*) {
        if(m_autoScrolling || m_lastSaved < 0) return;
        GtkTreePath *start = nullptr, *end = nullptr;
        if(!gtk_tree_view_get_visible_range(GTK_TREE_VIEW(m_view), &start, &end)) return;
        int a = gtk_tree_path_get_indices(start)[0], b = gtk_tree_path_get_indices(end)[0];
        gtk_tree_path_free(start);
        gtk_tree_path_free(end);
        m_pinned = m_lastSaved >= a && m_lastSaved <= b;
    });
    gtk_widget_set_vexpand(sc, TRUE);
    gtk_box_pack_start(GTK_BOX(root), sc, TRUE, TRUE, 0);

    GtkWidget* options = hbox(8);
    m_follow = gtk_check_button_new_with_label("Follow downloaded files");
    gtk_toggle_button_set_active(GTK_TOGGLE_BUTTON(m_follow), TRUE);
    gtk_box_pack_start(GTK_BOX(options), m_follow, FALSE, FALSE, 0);
    GtkWidget* copy = button("Copy links to clipboard", nullptr, "Copy the URLs of the files in this list");
    onClicked(copy, [this] { copyToClipboard(join(m_urls, "\n")); });
    gtk_box_pack_end(GTK_BOX(options), copy, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(root), options, FALSE, FALSE, 0);

    GtkWidget* done = hbox(8);
    gtk_box_pack_start(GTK_BOX(done), label("When the download is finished"), FALSE, FALSE, 0);
    m_whenDone = combo({"nothing", "folder", "close"}, {"Do nothing", "Open the download folder", "Close this window"},
                       app().profile->settings().get("Batch/end", "nothing"));
    onChanged(m_whenDone, [this] { app().profile->settings().set("Batch/end", comboId(m_whenDone)); });
    gtk_box_pack_start(GTK_BOX(done), m_whenDone, TRUE, TRUE, 0);
    gtk_box_pack_start(GTK_BOX(root), done, FALSE, FALSE, 0);

    GtkWidget* bottom = hbox(6);
    m_counter = label("0/0");
    gtk_box_pack_start(GTK_BOX(bottom), m_counter, TRUE, TRUE, 0);
    m_pause = button("Pause");
    onClicked(m_pause, [] {
        if(app().queue->running())
            app().queue->pause();
        else
            app().queue->start();
    });
    m_close = button("Cancel", nullptr, "Stop the downloads and close this window");
    onClicked(m_close, [this] {
        if(app().queue->running()) app().queue->pause();
        gtk_widget_hide(m_window);
    });
    gtk_box_pack_end(GTK_BOX(bottom), m_close, FALSE, FALSE, 0);
    gtk_box_pack_end(GTK_BOX(bottom), m_pause, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(root), bottom, FALSE, FALSE, 0);
    gtk_container_add(GTK_CONTAINER(m_window), root);
    // Closing only hides it; the list stays until the next start
    on<gboolean, GtkWidget*, GdkEvent*>(m_window, "delete-event", [this](GtkWidget*, GdkEvent*) {
        gtk_widget_hide(m_window);
        return (gboolean)TRUE;
    });

    DownloadQueue* q = app().queue;
    m_connections.push_back({0, q->imageProgress.connect([this](const ImagePtr& img, int64_t a, int64_t b) { progress(img, a, b); })});
    m_connections.push_back({1, q->imageSaved.connect([this](const ImagePtr& img, const SaveResults& r) { saved(img, r); })});
    m_connections.push_back({2, q->finished.connect([this] { finished(); })});
    m_connections.push_back({3, q->changed.connect([this] {
                                 updateButtons();
                                 updateCounters();
                             })});
    m_lastSpeedTime = g_get_monotonic_time();
    updateCounters();
}

BatchWindow::~BatchWindow() {
    DownloadQueue* q = app().queue;
    if(m_window) gtk_widget_destroy(m_window);
    if(!q) return;
    for(auto& [which, id] : m_connections) {
        switch(which) {
            case 0: q->imageProgress.disconnect(id); break;
            case 1: q->imageSaved.disconnect(id); break;
            case 2: q->finished.disconnect(id); break;
            case 3: q->changed.disconnect(id); break;
        }
    }
}

BatchWindow::Row& BatchWindow::row(const ImagePtr& img) {
    auto it = m_rows.find(img.get());
    if(it != m_rows.end()) return it->second;
    Row r{(int)m_rows.size(), g_get_monotonic_time()};
    int group = app().queue->currentGroup();
    GtkTreeIter iter;
    gtk_list_store_append(m_store, &iter);
    gtk_list_store_set(m_store, &iter, C_STATUS, "Waiting", C_NUM, r.index + 1, C_BATCH, group >= 0 ? std::to_string(group + 1).c_str() : "-", C_URL,
                       img->url().c_str(), C_SIZE, "", C_SPEED, "", C_PROGRESS, 0, C_PROGRESS_TEXT, "0 %", -1);
    m_urls.push_back(img->url());
    m_pages.push_back(img->pageUrl());
    m_files.emplace_back();
    return m_rows.emplace(img.get(), r).first->second;
}

void BatchWindow::progress(const ImagePtr& img, int64_t received, int64_t total) {
    Row& r = row(img);
    // A restarted download (retry, other size) starts counting from 0 again
    m_bytes += received >= r.received ? received - r.received : received;
    r.received = received;
    r.total = total;
    double secs = std::max(0.001, (double)(g_get_monotonic_time() - r.start) / 1e6);
    int pct = total > 0 ? (int)(received * 100 / total) : 0;
    GtkTreeIter iter;
    if(gtk_tree_model_iter_nth_child(GTK_TREE_MODEL(m_store), &iter, nullptr, r.index))
        gtk_list_store_set(m_store, &iter, C_STATUS, "Downloading", C_SIZE, total > 0 ? formatFilesize((double)total).c_str() : "", C_SPEED,
                           (formatFilesize((double)received / secs) + "/s").c_str(), C_PROGRESS, pct, C_PROGRESS_TEXT, (std::to_string(pct) + " %").c_str(), -1);
    gtk_progress_bar_set_fraction(GTK_PROGRESS_BAR(m_file), total > 0 ? (double)received / (double)total : 0);
    gtk_progress_bar_set_text(GTK_PROGRESS_BAR(m_file), (std::to_string(pct) + " %").c_str());
    // Total speed over the last second
    gint64 now = g_get_monotonic_time();
    if(now - m_lastSpeedTime >= 1000000) {
        m_speed = formatFilesize((double)(m_bytes - m_lastSpeedBytes) * 1e6 / (double)(now - m_lastSpeedTime)) + "/s";
        m_lastSpeedTime = now;
        m_lastSpeedBytes = m_bytes;
        updateCounters();
    }
}

void BatchWindow::saved(const ImagePtr& img, const SaveResults& results) {
    Row& r = row(img);
    m_done++;
    SaveResult res = results.empty() ? SaveResult::Error : results[0].result;
    std::string status = isSuccess(res) ? "Saved" : saveResultName(res);
    GtkTreeIter iter;
    if(gtk_tree_model_iter_nth_child(GTK_TREE_MODEL(m_store), &iter, nullptr, r.index)) {
        gtk_list_store_set(m_store, &iter, C_STATUS, status.c_str(), C_PROGRESS, 100, C_PROGRESS_TEXT, "100 %", -1);
        if(r.total > 0) gtk_list_store_set(m_store, &iter, C_SIZE, formatFilesize((double)r.total).c_str(), -1);
    }
    if(!results.empty() && !results[0].path.empty() && (size_t)r.index < m_files.size()) m_files[(size_t)r.index] = results[0].path;
    m_lastSaved = r.index;
    if(m_pinned && gtk_toggle_button_get_active(GTK_TOGGLE_BUTTON(m_follow))) scrollTo(r.index);
    updateCounters();
}

void BatchWindow::scrollTo(int index) {
    // Not while the user selects rows or has the menu open
    if(gtk_tree_selection_count_selected_rows(gtk_tree_view_get_selection(GTK_TREE_VIEW(m_view))) > 0) return;
    GtkTreePath* path = gtk_tree_path_new_from_indices(index, -1);
    m_autoScrolling = true;
    gtk_tree_view_scroll_to_cell(GTK_TREE_VIEW(m_view), path, nullptr, FALSE, 0, 0);
    m_autoScrolling = false;
    gtk_tree_path_free(path);
}

std::vector<int> BatchWindow::selectedIndexes() const {
    std::vector<int> out;
    GList* rows = gtk_tree_selection_get_selected_rows(gtk_tree_view_get_selection(GTK_TREE_VIEW(m_view)), nullptr);
    for(GList* l = rows; l; l = l->next) out.push_back(gtk_tree_path_get_indices((GtkTreePath*)l->data)[0]);
    g_list_free_full(rows, (GDestroyNotify)gtk_tree_path_free);
    return out;
}

void BatchWindow::buildMenu(GtkWidget* menu) {
    std::vector<int> rows = selectedIndexes();
    auto collect = [this, rows](const std::vector<std::string>& from) {
        std::vector<std::string> out;
        for(int i : rows)
            if((size_t)i < from.size() && !from[(size_t)i].empty()) out.push_back(from[(size_t)i]);
        return out;
    };
    std::vector<std::string> urls = collect(m_urls), pages = collect(m_pages), files = collect(m_files);
    std::string plural = rows.size() > 1 ? "s" : "";
    if(!urls.empty()) {
        menuItem(menu, "Copy _link" + plural, [urls] { copyToClipboard(join(urls, "\n")); });
        if(!pages.empty()) menuItem(menu, "Copy _page link" + plural, [pages] { copyToClipboard(join(pages, "\n")); });
        if(!files.empty()) menuItem(menu, "Copy file pat_h" + plural, [files] { copyToClipboard(join(files, "\n")); });
        menuSeparator(menu);
        if(rows.size() == 1) {
            menuItem(menu, "Open link in _browser", [u = urls[0]] { openUri(u); });
            if(!pages.empty()) menuItem(menu, "Open p_age in browser", [u = pages[0]] { openUri(u); });
            if(!files.empty()) {
                menuItem(menu, "_Open file", [f = files[0]] { openUri(f); });
                menuItem(menu, "Open _folder", [f = files[0]] { openUri(dirName(f)); });
            }
            menuSeparator(menu);
        }
    }
    menuItem(menu, "Copy _all links", [this] { copyToClipboard(join(m_urls, "\n")); });
    menuItem(menu, "_Unselect", [this] { gtk_tree_selection_unselect_all(gtk_tree_view_get_selection(GTK_TREE_VIEW(m_view))); });
}

void BatchWindow::updateCounters() {
    DownloadQueue* q = app().queue;
    int remaining = 0;
    bool unknown = false;
    for(auto& g : q->groups()) {
        if(g.status == DownloadQueue::Group::Status::Done || g.status == DownloadQueue::Group::Status::Failed) continue;
        int total = g.query->total > 0 ? g.query->total : g.total;
        if(total <= 0) unknown = true;
        remaining += std::max(0, total - g.query->progressVal);
    }
    for(auto& u : q->uniques())
        if(u.status == DownloadQueue::Unique::Status::Pending || u.status == DownloadQueue::Unique::Status::Running) remaining++;
    int all = m_done + remaining;
    double fraction = all > 0 ? (double)m_done / all : 0;
    gtk_progress_bar_set_fraction(GTK_PROGRESS_BAR(m_overall), fraction);
    gtk_progress_bar_set_text(GTK_PROGRESS_BAR(m_overall), (std::to_string((int)(fraction * 100)) + " %").c_str());
    std::string text = std::to_string(m_done) + "/" + (unknown ? "?" : std::to_string(all));
    if(q->running() && !m_speed.empty()) text += "    " + m_speed;
    gtk_label_set_text(GTK_LABEL(m_counter), text.c_str());
}

void BatchWindow::updateButtons() {
    bool running = app().queue->running();
    gtk_button_set_label(GTK_BUTTON(m_pause), running ? "Pause" : "Resume");
    gtk_button_set_label(GTK_BUTTON(m_close), running ? "Cancel" : "Close");
    if(running) gtk_label_set_text(GTK_LABEL(m_status), "Downloading images…");
}

void BatchWindow::finished() {
    m_finished = true;
    gtk_label_set_text(GTK_LABEL(m_status), "Finished");
    gtk_progress_bar_set_fraction(GTK_PROGRESS_BAR(m_file), 0);
    gtk_progress_bar_set_text(GTK_PROGRESS_BAR(m_file), "");
    m_speed.clear();
    updateButtons();
    updateCounters();
    std::string action = comboId(m_whenDone);
    if(action == "folder" && app().window) openUri(app().window->destinationFolder());
    if(action == "close") gtk_widget_hide(m_window);
}

}  // namespace bg::gui
