#pragma once
#include <string>

#include "gui/widgets.hpp"

namespace bg::gui {

void settingsDialog(GtkWindow* parent, const std::string& page = "");

}  // namespace bg::gui
