// "Batch download" window, like the Qt version's: overall progress and one row per file being downloaded.
#pragma once

#include <map>

#include "core/download.hpp"
#include "gui/widgets.hpp"

namespace bg::gui {

class BatchWindow {
public:
    // Opens the window (or brings it back) when downloads start
    static void open(GtkWindow* parent);
    static GtkWindow* window();  // nullptr until opened
    // Closes it for good; before the download queue is freed at exit
    static void destroy();
    ~BatchWindow();

private:
    explicit BatchWindow(GtkWindow* parent);
    struct Row {
        int index;
        gint64 start;
        int64_t received = 0, total = 0;
    };
    Row& row(const ImagePtr& img);
    void progress(const ImagePtr& img, int64_t received, int64_t total);
    void saved(const ImagePtr& img, const SaveResults& r);
    void finished();
    void updateCounters();
    void updateButtons();
    void buildMenu(GtkWidget* menu);
    void scrollTo(int index);
    std::vector<int> selectedIndexes() const;

    GtkWidget *m_window, *m_status, *m_overall, *m_file, *m_view, *m_follow, *m_whenDone, *m_counter, *m_pause, *m_close;
    GtkListStore* m_store;
    std::map<const Image*, Row> m_rows;
    std::vector<std::string> m_urls, m_pages, m_files;  // by row
    // Following stops while the user looks at other rows, and starts again when they scroll back to the last saved one
    bool m_pinned = true, m_autoScrolling = false;
    int m_lastSaved = -1;
    int m_done = 0;
    bool m_finished = false;
    gint64 m_lastSpeedTime = 0;
    int64_t m_lastSpeedBytes = 0, m_bytes = 0;
    std::string m_speed;
    std::vector<std::pair<int, int>> m_connections;
};

}  // namespace bg::gui
