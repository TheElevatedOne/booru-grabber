// Pixilart (www.pixilart.com), through the JSON API its website uses (2026-12, from a recorded session):
// /api/w/gallery/<page>/0/<sort> for the gallery feeds and /api/w/search/0/<page>?s=… for searches.
const SORTS = ["rising", "new", "popular", "featured", "staff-picks", "highlighted"];
const meta = {
    sort: {
        type: "options",
        options: SORTS,
        default: "new",
    },
};
const headers = {
    "Accept": "application/json, text/plain, */*",
    "X-Requested-With": "XMLHttpRequest",
};
function absolute(url) {
    return url && url[0] === "/" ? "https://www.pixilart.com" + url : url;
}
function hashtags(text) {
    return (String(text || "").match(/#[\w-]+/g) || []).map((t) => t.substring(1).toLowerCase());
}
function parseArt(a) {
    const user = a["user"] || a["from_user"] || {};
    const full = a["full_image_url"] || a["image_url"];
    return {
        id: a["table_id"] || a["id"],
        name: a["title"],
        author: user["username"],
        author_id: user["id"],
        created_at: a["created_at"],
        width: a["size_width"] || a["width"],
        height: a["size_height"] || a["height"],
        file_url: full,
        sample_url: full,
        preview_url: a["thumb_image_url"] || (full ? full.replace(/(pixilart\.com\/)(?!thumb\/)/, "$1thumb/") : undefined),
        page_url: absolute(a["url"]),
        rating: a["is_mature"] || a["content_warning"] ? "questionable" : "safe",
        tags: hashtags(a["description"]),
        ext: full ? full.split("?")[0].split(".").pop() : undefined,
    };
}
export const source = {
    name: "Pixilart",
    modifiers: SORTS.map((s) => "sort:" + s),
    searchFormat: {
        and: " ",
    },
    meta,
    apis: {
        json: {
            name: "JSON",
            auth: [],
            forcedLimit: 11,
            search: {
                url: (query) => {
                    const search = BooruGrabber.parseSearchQuery(query.search, meta);
                    if (search.query) {
                        return {
                            url: "/api/w/search/0/" + query.page + "?s=" + encodeURIComponent(search.query.replace(/_/g, " ")) + "&l=true&q=25&p=true&fa=true&b=true",
                            headers,
                        };
                    }
                    return { url: "/api/w/gallery/" + query.page + "/0/" + search.sort + "?user=true", headers };
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    if (data["status"] !== "success") {
                        return { error: data["message"] || "Error" };
                    }
                    const list = (data["art"] || data["activity"] || []).filter((a) => !a["type"] || a["type"] === "art");
                    return {
                        images: list.map(parseArt),
                    };
                },
            },
            check: {
                url: () => {
                    return "/";
                },
                parse: (src) => {
                    return src.indexOf("pixilart") !== -1;
                },
            },
        },
    },
};
