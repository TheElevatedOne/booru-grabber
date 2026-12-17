#include "gui/searchtab.hpp"
#include "core/monitoring.hpp"

#include <algorithm>

#include "core/logger.hpp"
#include "core/paths.hpp"
#include "core/profile.hpp"
#include "core/site.hpp"
#include "gui/dialogs.hpp"
#include "gui/mainwindow.hpp"
#include "gui/sitesdialog.hpp"
#include "gui/thumbnails.hpp"

namespace bg::gui {

// ---- tag completion (completes the word under the cursor) ------------------------------

// Tab titles: whole up to 30 characters (the notebook would otherwise squeeze an ellipsized label)
static std::string shortTitle(const std::string& t) {
    gchar* valid = g_utf8_make_valid(t.c_str(), -1);
    std::string r = valid;
    if(g_utf8_strlen(valid, -1) > 30) r = std::string(valid, g_utf8_offset_to_pointer(valid, 29) - valid) + "…";
    g_free(valid);
    return r;
}

static std::string lastWord(const std::string& text) {
    size_t sp = text.find_last_of(' ');
    std::string w = sp == std::string::npos ? text : text.substr(sp + 1);
    while(!w.empty() && (w[0] == '-' || w[0] == '~')) w = w.substr(1);
    return w;
}

static gboolean completionMatch(GtkEntryCompletion* completion, const gchar* key, GtkTreeIter* iter, gpointer) {
    std::string word = lastWord(key);
    if(word.size() < 2) return FALSE;
    GtkTreeModel* model = gtk_entry_completion_get_model(completion);
    gchar* value = nullptr;
    gtk_tree_model_get(model, iter, 0, &value, -1);
    bool ok = value && g_str_has_prefix(value, toLower(word).c_str());
    g_free(value);
    return ok;
}

static void attachCompletion(GtkWidget* entryWidget) {
    static GtkListStore* store = nullptr;
    if(!store) {
        store = gtk_list_store_new(1, G_TYPE_STRING);
        GtkTreeIter it;
        for(auto& w : app().profile->autoComplete()) {
            gtk_list_store_append(store, &it);
            gtk_list_store_set(store, &it, 0, w.c_str(), -1);
        }
    }
    GtkEntryCompletion* c = gtk_entry_completion_new();
    gtk_entry_completion_set_model(c, GTK_TREE_MODEL(store));
    gtk_entry_completion_set_text_column(c, 0);
    gtk_entry_completion_set_match_func(c, completionMatch, nullptr, nullptr);
    gtk_entry_completion_set_minimum_key_length(c, 2);
    gtk_entry_completion_set_popup_set_width(c, FALSE);
    on<gboolean, GtkEntryCompletion*, GtkTreeModel*, GtkTreeIter*>(
        c, "match-selected", [entryWidget](GtkEntryCompletion*, GtkTreeModel* model, GtkTreeIter* iter) -> gboolean {
            gchar* value = nullptr;
            gtk_tree_model_get(model, iter, 0, &value, -1);
            std::string text = entryText(entryWidget);
            size_t sp = text.find_last_of(' ');
            std::string prefix = sp == std::string::npos ? "" : text.substr(0, sp + 1);
            std::string word = sp == std::string::npos ? text : text.substr(sp + 1);
            std::string modifier;
            while(!word.empty() && (word[0] == '-' || word[0] == '~')) {
                modifier += word[0];
                word = word.substr(1);
            }
            std::string result = prefix + modifier + (value ? value : "") + " ";
            g_free(value);
            gtk_entry_set_text((entryWidget), result.c_str());
            gtk_editable_set_position(GTK_EDITABLE(entryWidget), -1);
            return TRUE;
        });
    gtk_entry_set_completion(GTK_ENTRY(entryWidget), c);
    g_object_unref(c);
}

// ---- construction -------------------------------------------------------------------

SearchTab::SearchTab(MainWindow* window, const StringList& tags, const StringList& sites, const ImagePtr& gallery)
    : m_window(window), m_sites(sites), m_gallery(gallery) {
    if(m_sites.empty()) m_sites = app().profile->settings().getList("sites", {"safebooru.org"});
    build();
    if(!tags.empty()) gtk_entry_set_text((m_entry), (join(tags, " ") + " ").c_str());
    setSites(m_sites);
}

SearchTab::~SearchTab() {
    *m_alive = false;
    for(auto& [_, p] : m_pages) p->abort();
}

void SearchTab::build() {
    Profile* profile = app().profile;
    m_root = vbox(0);
    addClass(m_root, "bg");

    // Query bar
    GtkWidget* bar = hbox(6);
    addClass(bar, "bg-toolbar");
    m_entry = entry("", m_gallery ? "Gallery" : "Tags, e.g. cat_ears rating:general -comic");
    if(m_gallery) {
        gtk_entry_set_text((m_entry), ("Gallery: " + m_gallery->name()).c_str());
        gtk_widget_set_sensitive(m_entry, FALSE);
    } else {
        attachCompletion(m_entry);
    }
    onActivate(m_entry, [this] { search(1); });
    gtk_box_pack_start(GTK_BOX(bar), m_entry, TRUE, TRUE, 0);
    m_sitesButton = button("Sites", "network-server-symbolic", "Choose the sites to search");
    onClicked(m_sitesButton, [this] { chooseSites(); });
    gtk_box_pack_start(GTK_BOX(bar), m_sitesButton, FALSE, FALSE, 0);
    m_postFilterEntry = entry("", "Post-filter");
    gtk_widget_set_tooltip_text(m_postFilterEntry,
                                "Filters applied to the results after loading, e.g. \"width:>=1920 -rating:explicit score:>10\"");
    gtk_editable_set_width_chars(GTK_EDITABLE(m_postFilterEntry), 18);
    onActivate(m_postFilterEntry, [this] { search(1); });
    gtk_box_pack_start(GTK_BOX(bar), m_postFilterEntry, FALSE, FALSE, 0);
    GtkWidget* go = button("_Search", "system-search-symbolic");
    onClicked(go, [this] { search(1); });
    gtk_box_pack_start(GTK_BOX(bar), go, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(m_root), bar, FALSE, FALSE, 0);

    // Results
    m_resultsBox = vbox(0);
    addClass(m_resultsBox, "bg-results");
    m_scroll = scrolled(m_resultsBox);
    addClass(m_scroll, "bg-results");
    gtk_widget_set_vexpand(m_scroll, TRUE);
    gtk_box_pack_start(GTK_BOX(m_root), m_scroll, TRUE, TRUE, 0);

    // Bottom bar: pagination and actions
    GtkWidget* bottom = hbox(4);
    addClass(bottom, "bg-bottombar");
    m_firstBtn = iconButton("go-first-symbolic", "First page");
    m_prevBtn = iconButton("go-previous-symbolic", "Previous page");
    m_pageSpin = spin(1, 100000, 1);
    gtk_widget_set_tooltip_text(m_pageSpin, "Page");
    gtk_editable_set_width_chars(GTK_EDITABLE(m_pageSpin), 3);
    m_nextBtn = iconButton("go-next-symbolic", "Next page");
    m_lastBtn = iconButton("go-last-symbolic", "Last page");
    onClicked(m_firstBtn, [this] { navigate(1); });
    onClicked(m_prevBtn, [this] { navigate(m_page - 1); });
    onClicked(m_nextBtn, [this] { navigate(m_page + 1); });
    onClicked(m_lastBtn, [this] {
        int last = maxPage();
        if(last > 0) navigate(last);
    });
    onActivate(m_pageSpin, [this] { navigate(gtk_spin_button_get_value_as_int(GTK_SPIN_BUTTON(m_pageSpin))); });
    for(GtkWidget* w : {m_firstBtn, m_prevBtn, m_pageSpin, m_nextBtn, m_lastBtn}) gtk_box_pack_start(GTK_BOX(bottom), w, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(bottom), gtk_separator_new(GTK_ORIENTATION_VERTICAL), FALSE, FALSE, 4);
    m_perPageSpin = spin(1, 1000, (double)profile->settings().getInt("limit", 20));
    gtk_widget_set_tooltip_text(m_perPageSpin, "Images per page");
    gtk_editable_set_width_chars(GTK_EDITABLE(m_perPageSpin), 3);
    gtk_box_pack_start(GTK_BOX(bottom), m_perPageSpin, FALSE, FALSE, 0);
    m_mergeCheck = gtk_check_button_new_with_label("Merge");
    gtk_widget_set_tooltip_text(m_mergeCheck, "Show the results of all selected sites in one grid, without duplicates");
    setToggleActive(m_mergeCheck, profile->settings().getBool("mergeresults", false));
    onToggled(m_mergeCheck, [this] { rebuildGrid(); });
    gtk_box_pack_start(GTK_BOX(bottom), m_mergeCheck, FALSE, FALSE, 4);
    m_spinner = gtk_spinner_new();
    gtk_box_pack_start(GTK_BOX(bottom), m_spinner, FALSE, FALSE, 4);
    m_status = label("");
    gtk_label_set_ellipsize(GTK_LABEL(m_status), PANGO_ELLIPSIZE_END);
    gtk_box_pack_start(GTK_BOX(bottom), m_status, TRUE, TRUE, 4);

    // Actions, in the Qt version's order: Monitor, Get selected, Get this page, Get all
    GtkWidget* monitor = button("Monitor", nullptr, "Monitor this search for new images");
    onClicked(monitor, [this] {
        Monitor m;
        Settings& s = app().profile->settings();
        m.interval = (int)s.getInt("Monitoring/defaultInterval", 86400);
        m.delay = (int)s.getInt("Monitoring/defaultDelay", 0);
        m.download = s.getBool("Monitoring/defaultDownloadEnabled", false);
        m.notify = s.getBool("Monitoring/defaultNotificationEnabled", true);
        m.sites = m_sites;
        m.query.tags = split(query(), ' ', true);
        m.postFilters = postFilters();
        m.lastSuccess = DateTime::nowUtc();
        if(editMonitorDialog(toplevel(m_root), m, true)) {
            app().profile->monitors().push_back(m);
            app().profile->syncMonitors();
            app().profile->monitorsChanged.emit();
        }
    });
    GtkWidget* getSel = button("Get selected", nullptr, "Add the selected images (Ctrl+click) to the downloads");
    onClicked(getSel, [this] {
        for(auto& img : selectedImages()) m_window->addImageToDownloads(img);
        m_selected.clear();
        refreshStates();
    });
    GtkWidget* getPage = button("Get this page", nullptr, "Add the images of this page to the downloads");
    onClicked(getPage, [this] { m_window->addSearchToDownloads(this, false); });
    GtkWidget* getAll = button("Get all", nullptr, "Add every result of this search to the downloads");
    onClicked(getAll, [this] { m_window->addSearchToDownloads(this, true); });
    if(m_gallery) gtk_widget_set_sensitive(monitor, FALSE);
    for(GtkWidget* w : {getAll, getPage, getSel, monitor}) gtk_box_pack_end(GTK_BOX(bottom), w, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(m_root), bottom, FALSE, FALSE, 0);

    // Tab label
    m_tabLabel = hbox(4);
    m_titleLabel = label(m_gallery ? "Gallery" : "Search");
    GtkWidget* close = gtk_button_new_from_icon_name("window-close-symbolic");
    gtk_button_set_has_frame(GTK_BUTTON(close), FALSE);
    gtk_widget_set_tooltip_text(close, "Close tab");
    onClicked(close, [this] {
        if(onClose) onClose();
    });
    // Middle click on the tab closes it too
    GtkWidget* evbox = gtk_box_new(GTK_ORIENTATION_VERTICAL, 0);
    gtk_container_add(GTK_CONTAINER(evbox), m_titleLabel);
    onButtonPress(evbox, [this](const Click& e) {
        if(e.button == 2 && onClose) {
            onClose();
            return true;
        }
        return false;
    });
    // Not expanding: in GTK 4 that would stretch the tab over the whole tab bar
    // Centred next to the taller close button (GTK 3's event box did that by itself)
    gtk_widget_set_valign(evbox, GTK_ALIGN_CENTER);
    gtk_widget_set_valign(close, GTK_ALIGN_CENTER);
    gtk_box_pack_start(GTK_BOX(m_tabLabel), evbox, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(m_tabLabel), close, FALSE, FALSE, 0);
    gtk_widget_show_all(m_tabLabel);
    gtk_widget_show_all(m_root);
    gtk_widget_hide(m_spinner);
    updatePagination();
}

std::string SearchTab::title() const {
    if(m_gallery) return "Gallery: " + m_gallery->name();
    std::string q = trim(query());
    return q.empty() ? "Search" : q;
}

std::string SearchTab::query() const { return entryText(m_entry); }
void SearchTab::setQuery(const std::string& tags) { gtk_entry_set_text((m_entry), (trim(tags) + " ").c_str()); }
void SearchTab::focusSearch() {
    gtk_widget_grab_focus(m_entry);
    gtk_editable_set_position(GTK_EDITABLE(m_entry), -1);
}

int SearchTab::perPage() const { return gtk_spin_button_get_value_as_int(GTK_SPIN_BUTTON(m_perPageSpin)); }
StringList SearchTab::postFilters() const { return split(entryText(m_postFilterEntry), ' ', true); }

void SearchTab::setSites(const StringList& sites) {
    m_sites = sites;
    std::string text = sites.size() == 1 ? sites[0] : std::to_string(sites.size()) + " sites";
    setButtonText(m_sitesButton, text);
    gtk_widget_set_tooltip_text(m_sitesButton, join(sites, "\n").c_str());
}

void SearchTab::chooseSites() {
    StringList chosen = m_sites;
    if(!chooseSitesDialog(toplevel(m_root), chosen)) return;
    if(chosen.empty()) return;
    setSites(chosen);
    app().profile->settings().setList("sites", chosen);
    search(1);
}

// ---- searching -----------------------------------------------------------------------

void SearchTab::clearResults() {
    for(auto& [_, p] : m_pages) p->abort();
    m_pages.clear();
    m_errors.clear();
    m_tags.clear();
    m_shown.clear();
    m_selected.clear();
    m_thumbHandles.clear();
    m_thumbWidgets.clear();
    GList* children = gtk_container_get_children(GTK_CONTAINER(m_resultsBox));
    for(GList* l = children; l; l = l->next) gtk_widget_destroy(GTK_WIDGET(l->data));
    g_list_free(children);
}

void SearchTab::navigate(int page) {
    if(page < 1) return;
    int last = maxPage();
    if(last > 0 && page > last) page = last;
    // Remember the current page boundaries so sources paging by ID can continue from them
    m_lastInfo.clear();
    for(auto& [url, p] : m_pages)
        if(p->isLoaded()) m_lastInfo[url] = p->pageInformation();
    search(page);
}

void SearchTab::search(int page) {
    Profile* profile = app().profile;
    bool continuing = !m_lastInfo.empty();
    std::map<std::string, PageInformation> lastInfo = continuing ? m_lastInfo : std::map<std::string, PageInformation>();
    m_lastInfo.clear();
    clearResults();
    m_page = std::max(1, page);
    gtk_spin_button_set_value(GTK_SPIN_BUTTON(m_pageSpin), m_page);
    gtk_label_set_text(GTK_LABEL(m_titleLabel), shortTitle(title()).c_str());
    gtk_widget_set_tooltip_text(m_titleLabel, title().c_str());

    SearchQuery q;
    if(m_gallery)
        q.gallery = m_gallery;
    else
        q.tags = split(query(), ' ', true);
    // A pasted link (a creator page, a post) is searched on the site it belongs to
    if(!m_gallery && q.tags.size() == 1)
        if(auto linked = profile->siteForLink(q.tags[0]))
            if(m_sites != StringList{linked->url()}) setSites({linked->url()});
    auto sites = profile->filteredSites(m_sites);
    if(sites.empty()) {
        gtk_label_set_text(GTK_LABEL(m_status), "No valid site selected");
        return;
    }
    if(!m_gallery && m_page == 1) profile->addHistory(q, m_sites);
    std::vector<Site*> raw;
    for(auto& s : sites) raw.push_back(s.get());
    m_pending = (int)sites.size();
    gtk_widget_show(m_spinner);
    gtk_spinner_start(GTK_SPINNER(m_spinner));
    gtk_label_set_text(GTK_LABEL(m_status), "Loading…");
    for(auto& site : sites) {
        PageInformation last;
        auto it = lastInfo.find(site->url());
        if(it != lastInfo.end()) last = it->second;
        auto page = std::make_shared<Page>(profile, site, raw, q, m_page, perPage(), postFilters(), true, last);
        std::string url = site->url();
        m_pages[url] = page;
        std::weak_ptr<bool> alive = m_alive;
        page->load([this, alive, url](Page* p, bool ok) {
            if(!alive.lock()) return;
            pageLoaded(url, p, ok);
        });
    }
    m_window->tabChanged(this);
}

void SearchTab::pageLoaded(const std::string& siteUrl, Page* page, bool ok) {
    m_pending--;
    if(!ok) m_errors[siteUrl] = page->errors().empty() ? "Error" : page->errors().back();
    // Merge tags of all sites (keeping the highest count)
    std::map<std::string, size_t> index;
    for(size_t i = 0; i < m_tags.size(); i++) index[m_tags[i].text()] = i;
    for(auto& t : page->tags()) {
        auto it = index.find(t.text());
        if(it == index.end()) {
            index[t.text()] = m_tags.size();
            m_tags.push_back(t);
        } else if(t.count() > m_tags[it->second].count()) {
            m_tags[it->second].setCount(t.count());
        }
    }
    if(!page->tags().empty()) app().profile->addAutoComplete(page->tags());
    rebuildGrid();
    updatePagination();
    if(m_pending <= 0) {
        gtk_spinner_stop(GTK_SPINNER(m_spinner));
        gtk_widget_hide(m_spinner);
    }
    m_window->tabChanged(this);
}

int SearchTab::maxPage() const {
    int max = -1;
    for(auto& [_, p] : m_pages) {
        int n = p->pagesCount();
        if(n <= 0) n = p->maxPagesCount();
        max = std::max(max, n);
    }
    return max;
}

void SearchTab::updatePagination() {
    int last = maxPage();
    bool hasNext = false;
    for(auto& [_, p] : m_pages) hasNext = hasNext || p->hasNext();
    gtk_widget_set_sensitive(m_firstBtn, m_page > 1);
    gtk_widget_set_sensitive(m_prevBtn, m_page > 1);
    gtk_widget_set_sensitive(m_nextBtn, hasNext || m_pages.empty());
    gtk_widget_set_sensitive(m_lastBtn, last > m_page);
    long long total = 0;
    bool known = false;
    for(auto& [_, p] : m_pages) {
        int c = p->imagesCount();
        if(c > 0) {
            total += c;
            known = true;
        }
    }
    std::string status = std::to_string(m_shown.size()) + " shown";
    if(known) status += " · " + std::to_string(total) + " results";
    status += " · page " + std::to_string(m_page) + (last > 0 ? " of " + std::to_string(last) : "");
    if(!m_errors.empty()) status += " · " + std::to_string(m_errors.size()) + " site(s) failed";
    if(m_pending > 0) status += " · loading…";
    gtk_label_set_text(GTK_LABEL(m_status), status.c_str());
    gtk_widget_set_tooltip_text(m_status, status.c_str());
}

std::vector<ImagePtr> SearchTab::images() const { return m_shown; }

std::vector<ImagePtr> SearchTab::selectedImages() const {
    std::vector<ImagePtr> out;
    for(auto& img : m_shown)
        if(m_selected.count(img.get())) out.push_back(img);
    return out;
}

std::string SearchTab::wiki() const {
    for(auto& [_, p] : m_pages)
        if(!p->wiki().empty()) return p->wiki();
    return "";
}

// ---- results grid ---------------------------------------------------------------------------

static GtkWidget* newFlowBox() {
    GtkWidget* fb = gtk_flow_box_new();
    gtk_flow_box_set_homogeneous(GTK_FLOW_BOX(fb), TRUE);
    gtk_flow_box_set_selection_mode(GTK_FLOW_BOX(fb), GTK_SELECTION_NONE);
    gtk_flow_box_set_max_children_per_line(GTK_FLOW_BOX(fb), 64);
    gtk_flow_box_set_column_spacing(GTK_FLOW_BOX(fb), 4);
    gtk_flow_box_set_row_spacing(GTK_FLOW_BOX(fb), 4);
    gtk_flow_box_set_activate_on_single_click(GTK_FLOW_BOX(fb), FALSE);
    gtk_widget_set_valign(fb, GTK_ALIGN_START);
    return fb;
}

void SearchTab::rebuildGrid() {
    Profile* profile = app().profile;
    bool hideBlacklisted = profile->settings().getBool("hideblacklisted", false);
    bool merge = toggleActive(m_mergeCheck);
    GList* children = gtk_container_get_children(GTK_CONTAINER(m_resultsBox));
    for(GList* l = children; l; l = l->next) gtk_widget_destroy(GTK_WIDGET(l->data));
    g_list_free(children);
    m_thumbHandles.clear();
    m_thumbWidgets.clear();
    m_shown.clear();

    auto visible = [&](const ImagePtr& img) { return !hideBlacklisted || img->state() != "blacklisted"; };
    GtkWidget* mergedBox = nullptr;
    std::set<std::string> seenMd5;
    for(auto& url : m_sites) {
        auto pit = m_pages.find(url);
        if(pit == m_pages.end()) continue;
        Page* page = pit->second.get();
        auto errIt = m_errors.find(url);
        if(!merge || m_sites.size() == 1) {
            // Like the Qt version: "<site> - Page 1 of 357276 (20 of 7145512)", "No result" or the error
            std::string base = page->site()->baseUrl();
            std::string header = "<a href=\"" + htmlEscape(base) + "\">" + htmlEscape(page->site()->name()) + "</a> - ";
            if(errIt != m_errors.end()) {
                header += "No result: " + htmlEscape(errIt->second);
            } else if(!page->isLoaded()) {
                header += "Loading…";
            } else if(page->images().empty()) {
                header += "No result";
            } else {
                auto num = [](int sure, int max) {
                    if(sure > 0) return formatThousands(sure);
                    if(max > 0) return "~" + formatThousands(max);
                    return std::string("?");
                };
                int pages = page->pagesCount(false), images = page->imagesCount(false);
                header += "Page " + std::to_string(page->page()) + " of " + num(pages, page->pagesCount()) + " (" + std::to_string(page->images().size()) +
                          " of " + num(images, page->imagesCount()) + ")";
                if(page->filteredImageCount() > 0) header += ", " + std::to_string(page->filteredImageCount()) + " filtered";
            }
            GtkWidget* h = label("");
            gtk_label_set_markup(GTK_LABEL(h), header.c_str());
            gtk_widget_set_hexpand(h, TRUE);
            gtk_label_set_xalign(GTK_LABEL(h), 0);
            if(errIt != m_errors.end()) addClass(h, "error");
            GtkWidget* row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 4);
            addClass(row, "bg-site-header");
            gtk_box_append(GTK_BOX(row), h);
            // Download from this site only, when the search shows several
            if(m_sites.size() > 1 && page->isLoaded() && !page->images().empty()) {
                GtkWidget* get = gtk_menu_button_new();
                gtk_menu_button_set_icon_name(GTK_MENU_BUTTON(get), "document-save-symbolic");
                gtk_menu_button_set_has_frame(GTK_MENU_BUTTON(get), FALSE);
                gtk_widget_set_tooltip_text(get, ("Download from " + page->site()->name()).c_str());
                GtkWidget* menu = newMenu();
                std::string siteUrl = url;
                menuItem(menu, "Get this page from " + page->site()->name(), [this, siteUrl] { m_window->addSearchToDownloads(this, false, siteUrl); });
                menuItem(menu, "Get all from " + page->site()->name(), [this, siteUrl] { m_window->addSearchToDownloads(this, true, siteUrl); });
                GtkWidget* pop = gtk_popover_new();
                gtk_popover_set_has_arrow(GTK_POPOVER(pop), FALSE);
                addClass(pop, "bg-menu");
                gtk_popover_set_child(GTK_POPOVER(pop), menu);
                gtk_menu_button_set_popover(GTK_MENU_BUTTON(get), pop);
                gtk_box_append(GTK_BOX(row), get);
            }
            gtk_box_pack_start(GTK_BOX(m_resultsBox), row, FALSE, FALSE, 0);
        }
        GtkWidget* fb = nullptr;
        if(merge) {
            if(!mergedBox) {
                mergedBox = newFlowBox();
                gtk_box_pack_start(GTK_BOX(m_resultsBox), mergedBox, FALSE, FALSE, 0);
            }
            fb = mergedBox;
        } else {
            fb = newFlowBox();
            gtk_box_pack_start(GTK_BOX(m_resultsBox), fb, FALSE, FALSE, 0);
        }
        for(auto& img : page->images()) {
            if(!visible(img)) continue;
            if(merge && !img->md5().empty() && !seenMd5.insert(img->md5()).second) continue;
            size_t index = m_shown.size();
            m_shown.push_back(img);
            gtk_container_add(GTK_CONTAINER(fb), makeThumbnail(img, index));
        }
    }
    if(m_shown.empty() && m_pending <= 0) {
        GtkWidget* l = label(m_errors.empty() ? "No results" : "No results — see the Log tab for details", 0.5f);
        addClass(l, "bg-placeholder");
        gtk_widget_set_margin_top(l, 40);
        gtk_box_pack_start(GTK_BOX(m_resultsBox), l, FALSE, FALSE, 0);
    }
    gtk_widget_show_all(m_resultsBox);
}

GtkWidget* SearchTab::makeThumbnail(const ImagePtr& img, size_t index) {
    int size = (int)app().profile->settings().getInt("Interface/thumbnailSize", 150);
    GtkWidget* ev = gtk_box_new(GTK_ORIENTATION_VERTICAL, 0);
    GtkWidget* frame = vbox(0);
    addClass(frame, "bg-thumb");
    std::string state = img->state();
    if(!state.empty()) addClass(frame, state.c_str());
    if(m_selected.count(img.get())) addClass(frame, "selected");
    GtkWidget* overlay = gtk_overlay_new();
    GtkWidget* image = gtk_image_new_from_icon_name("image-loading-symbolic");
    gtk_widget_set_size_request(image, size, size);
    gtk_container_add(GTK_CONTAINER(overlay), image);
    std::string badge;
    if(img->isGallery())
        badge = img->galleryCount() > 0 ? std::to_string(img->galleryCount()) + " ▤" : "▤";
    else if(img->isVideo())
        badge = "▶";
    else if(!img->isAnimated().empty())
        badge = "GIF";
    if(!badge.empty()) {
        GtkWidget* b = label(badge);
        addClass(b, "bg-badge");
        gtk_widget_set_halign(b, GTK_ALIGN_END);
        gtk_widget_set_valign(b, GTK_ALIGN_END);
        gtk_overlay_add_overlay(GTK_OVERLAY(overlay), b);
    }
    gtk_box_pack_start(GTK_BOX(frame), overlay, TRUE, TRUE, 0);
    gtk_container_add(GTK_CONTAINER(ev), frame);
    gtk_widget_set_has_tooltip(ev, TRUE);
    std::weak_ptr<Image> weakImg = img;
    on<gboolean, GtkWidget*, gint, gint, gboolean, GtkTooltip*>(ev, "query-tooltip", [weakImg](GtkWidget*, gint, gint, gboolean, GtkTooltip* tip) -> gboolean {
        auto i = weakImg.lock();
        if(!i) return FALSE;
        gtk_tooltip_set_markup(tip, i->tooltip().c_str());
        return TRUE;
    });
    onButtonPress(ev, [this, img, index, frame, ev](const Click& e) {
        if(e.n != 1) return false;
        if(e.button == 1 && (e.state & GDK_CONTROL_MASK)) {
            if(m_selected.count(img.get())) {
                m_selected.erase(img.get());
                removeClass(frame, "selected");
            } else {
                m_selected.insert(img.get());
                addClass(frame, "selected");
            }
            return true;
        }
        if(e.button == 1) {
            if(img->isGallery())
                m_window->addSearchTab({}, {img->site()->url()}, true, img);
            else
                m_window->openViewer(m_shown, index, this);
            return true;
        }
        if(e.button == 2) {
            m_window->addImageToDownloads(img);
            return true;
        }
        if(e.button == 3) {
            imageMenu(img, ev, e.x, e.y);
            return true;
        }
        return false;
    });
    m_thumbWidgets[img.get()] = frame;
    std::weak_ptr<bool> alive = m_alive;
    m_thumbHandles.push_back(app().thumbnails->request(img, size, [image, alive](GdkPixbuf* pb) {
        if(!alive.lock()) return;
        if(pb)
            imageSetPixbuf(image, pb);
        else
            gtk_image_set_from_icon_name(GTK_IMAGE(image), "image-missing-symbolic");
    }));
    return ev;
}

void SearchTab::refreshStates() {
    for(auto& [img, frame] : m_thumbWidgets) {
        for(const char* cls : {"blacklisted", "favorited", "parent", "children", "pending", "selected"}) removeClass(frame, cls);
        std::string state = img->state();
        if(!state.empty()) addClass(frame, state.c_str());
        if(m_selected.count(img)) addClass(frame, "selected");
    }
}

void SearchTab::imageMenu(const ImagePtr& img, GtkWidget* at, double x, double y) {
    GtkWidget* menu = newMenu();
    std::vector<ImagePtr> shown = m_shown;
    size_t index = std::find(shown.begin(), shown.end(), img) - shown.begin();
    menuItem(menu, "_Open", [this, shown, index] { m_window->openViewer(shown, index, this); });
    if(img->isGallery()) menuItem(menu, "Open gallery in a new tab", [this, img] { m_window->addSearchTab({}, {img->site()->url()}, true, img); });
    menuItem(menu, "Open in _browser", [img] { openUri(img->pageUrl().empty() ? img->url() : img->pageUrl()); });
    if(!img->sources().empty()) menuItem(menu, "Open _source", [img] { openUri(img->sources()[0]); });
    menuSeparator(menu);
    menuItem(menu, "_Save", [img] { quickSave(img, false); });
    menuItem(menu, "Add to _downloads", [this, img] { m_window->addImageToDownloads(img); });
    menuItem(menu, "Add selected to downloads", [this] {
        for(auto& i : selectedImages()) m_window->addImageToDownloads(i);
    });
    menuSeparator(menu);
    menuItem(menu, "Copy file _URL", [img] { copyToClipboard(img->url()); });
    menuItem(menu, "Copy _page URL", [img] { copyToClipboard(img->pageUrl()); });
    menuItem(menu, "Copy tags", [img] { copyToClipboard(join(img->tagNames(), " ")); });
    GtkWidget* sub = subMenu(menu, "_Reverse image search");
    for(auto& [name, url] : webServices())
        menuItem(sub, name, [img, url = url] { openUri(replaceAll(url, "{url}", urlEncode(img->url(SizeType::Sample).empty() ? img->url() : img->url(SizeType::Sample)))); });
    popupMenu(menu, at, x, y);
}

// ---- session ------------------------------------------------------------------------

nlohmann::json SearchTab::toJson() const {
    nlohmann::json j;
    j["type"] = m_gallery ? "gallery" : "tag";
    j["tags"] = split(query(), ' ', true);
    j["sites"] = m_sites;
    j["page"] = m_page;
    j["perpage"] = perPage();
    j["postFiltering"] = postFilters();
    j["mergeResults"] = (bool)toggleActive(m_mergeCheck);
    if(m_gallery) j["gallery"] = m_gallery->write();
    return j;
}

void SearchTab::fromJson(const nlohmann::json& j) {
    if(j.contains("tags") && j["tags"].is_array() && !m_gallery) {
        StringList tags;
        for(auto& t : j["tags"])
            if(t.is_string()) tags.push_back(t.get<std::string>());
        if(!tags.empty()) setQuery(join(tags, " "));
    }
    if(j.contains("perpage") && j["perpage"].is_number()) gtk_spin_button_set_value(GTK_SPIN_BUTTON(m_perPageSpin), j["perpage"].get<int>());
    if(j.contains("postFiltering") && j["postFiltering"].is_array()) {
        StringList pf;
        for(auto& t : j["postFiltering"])
            if(t.is_string()) pf.push_back(t.get<std::string>());
        gtk_entry_set_text((m_postFilterEntry), join(pf, " ").c_str());
    }
    if(j.contains("mergeResults") && j["mergeResults"].is_boolean())
        setToggleActive(m_mergeCheck, j["mergeResults"].get<bool>());
    if(j.contains("page") && j["page"].is_number()) m_page = std::max(1, j["page"].get<int>());
    gtk_label_set_text(GTK_LABEL(m_titleLabel), shortTitle(title()).c_str());
}

}  // namespace bg::gui
