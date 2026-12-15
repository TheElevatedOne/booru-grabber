// Alpha Coders (alphacoders.com) wallpapers, from the website (2026-12, recorded session): searches are
// /search/view?q=…&type=wallpaper|mobile_wallpaper, the newest ones /newest and /newest-phone-wallpapers, and more
// results load with "page=N". The original file is linked on each wallpaper's page.
const meta = {
    type: {
        type: "options",
        options: ["wallpaper", "mobile"],
        default: "wallpaper",
    },
};
function decode(s) {
    return String(s || "").replace(/&amp;/g, "&").replace(/&quot;/g, '"').replace(/&#0?39;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">");
}
// Each result carries schema.org ImageObject microdata: the original file, thumbnail, name, author, date, keywords
function parseCards(html) {
    const parts = html.split(/itemtype="http:\/\/schema\.org\/ImageObject"/).slice(1);
    const images = [];
    for (const part of parts) {
        const prop = (name) => (part.match(new RegExp('itemprop="' + name + '" content="([^"]*)"')) || [])[1];
        const full = prop("contentUrl");
        const page = prop("url");
        if (!full || !page) {
            continue;
        }
        const id = (page.match(/(?:big\.php\?i=|wallpapers\/view\/|\/)(\d+)\/?$/) || full.match(/\/(\d+)\.[a-z0-9]+$/i) || [])[1];
        const kw = prop("keywords");
        const skip = /wallpaper|background|^hd$|ultra hd|^\d+k$|iphone|android|lockscreen|phone/i;
        images.push({
            identity: { id, page_url: page },
            id,
            page_url: page,
            name: decode(prop("name")),
            author: decode(prop("author")),
            created_at: prop("uploadDate") || prop("datePublished"),
            file_url: full,
            sample_url: full,
            preview_url: prop("thumbnailUrl") || prop("thumbnail"),
            tags: kw ? decode(kw).split(",").map((t) => t.trim()).filter((t) => t && !skip.test(t)).map((t) => t.toLowerCase().replace(/ /g, "_")) : [],
        });
    }
    return images;
}
export const source = {
    name: "Alpha Coders",
    modifiers: ["type:wallpaper", "type:mobile"],
    searchFormat: {
        and: " ",
    },
    meta,
    apis: {
        html: {
            name: "Regex",
            auth: [],
            forcedLimit: 30,
            search: {
                url: (query) => {
                    const search = BooruGrabber.parseSearchQuery(query.search, meta);
                    const mobile = search.type === "mobile";
                    if (search.query) {
                        const q = encodeURIComponent(search.query.replace(/_/g, " "));
                        return "/search/view?q=" + q + "&type=" + (mobile ? "mobile_wallpaper" : "wallpaper") + "&page=" + query.page;
                    }
                    return (mobile ? "/newest-phone-wallpapers" : "/newest") + "?page=" + query.page;
                },
                parse: (src, statusCode, url) => {
                    const images = parseCards(src);
                    const page = parseInt((url || "").match(/[?&]page=(\d+)/)?.[1] || "1", 10);
                    const more = images.length > 0;
                    return {
                        images,
                        pageCount: more ? undefined : page,
                        urlNextPage: more && url ? url.replace(/([?&]page=)\d+/, "$1" + (page + 1)) : undefined,
                    };
                },
            },
            details: {
                url: (id, md5, opts, identity) => {
                    return identity?.["page_url"] || "";
                },
                parse: (src) => {
                    const id = (src.match(/(?:big\.php\?i=|wallpapers\/view\/)(\d+)/) || [])[1];
                    const re = id
                        ? new RegExp("https://(?:images\\d*|mfiles|initiate)\\.alphacoders\\.com/\\d+/" + id + "\\.[a-z0-9]+", "i")
                        : /https:\/\/(?:images\d*|mfiles)\.alphacoders\.com\/\d+\/\d+\.[a-z0-9]+/i;
                    const full = src.match(re);
                    if (!full) {
                        return { error: "No original file on the wallpaper page" };
                    }
                    return { imageUrl: full[0] };
                },
            },
            check: {
                url: () => {
                    return "/";
                },
                parse: (src) => {
                    return src.indexOf("alphacoders") !== -1;
                },
            },
        },
    },
};
