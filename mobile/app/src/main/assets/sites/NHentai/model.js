const THUMBNAILS_DOMAIN = "t1.nhentai.net";
const IMAGES_DOMAIN = "i1.nhentai.net";
const extensionMap = {
    j: "jpg",
    p: "png",
    g: "gif",
    w: "webp",
};
function makeGallery(gallery) {
    gallery.type = "gallery";
    gallery.tags = gallery["tag_ids"].split(" ").map((id) => ({ id: parseInt(id.trim(), 10) }));
    return gallery;
}
function makeImage(image) {
    image["file_url"] = image["preview_url"]
        .replace(/https:\/\/t([\d]?)\./, "https://i$1.")
        .replace(/t.jpg$/, ".jpg")
        .replace(/t.png$/, ".png")
        .replace(/t.gif$/, ".gif")
        .replace(/t.webp$/, ".webp");
    return image;
}
const tagTypeMap = {
    tag: "general",
    language: "meta",
    category: "general",
    character: "character",
    parody: "copyright",
    artist: "artist",
    group: "artist",
};
function makeTag(tag) {
    return {
        id: tag["id"],
        type: tag["type"] in tagTypeMap ? tagTypeMap[tag["type"]] : undefined,
        name: tag["name"],
        count: tag["count"],
    };
}
const meta = {
    sort: {
        type: "options",
        default: "date",
        options: ["popular", "popular-week", "popular-today", "date"],
    }
};
export const source = {
    name: "NHentai",
    modifiers: ["parodies:", "tag:"],
    forcedTokens: ["*"],
    searchFormat: {
        and: " ",
    },
    meta,
    apis: {
        json: {
            // API v2 (2026-12): /api/v2/search, /api/v2/galleries, /api/v2/galleries/<id>; paths are relative to the
            // image and thumbnail servers listed by /api/v2/config
            name: "JSON",
            auth: [],
            forcedLimit: 25,
            search: {
                url: (query) => {
                    const search = BooruGrabber.parseSearchQuery(query.search, meta);
                    if (search.query.length > 0) {
                        return "/api/v2/search?query=" + encodeURIComponent(search.query) + "&sort=" + search.sort + "&page=" + query.page;
                    }
                    if (search.sort !== "date") {
                        console.warn("Sorting is not supported without search.");
                    }
                    return "/api/v2/galleries?page=" + query.page;
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    const results = Array.isArray(data) ? data : (data["result"] || []);
                    const images = results.map((gallery) => {
                        const thumb = gallery["thumbnail"];
                        const thumbPath = typeof thumb === "string" ? thumb : thumb?.["path"];
                        return {
                            type: "gallery",
                            gallery_count: gallery["num_pages"],
                            id: gallery["id"],
                            page_url: "/g/" + gallery["id"] + "/",
                            name: gallery["english_title"] || gallery["title"]?.["english"] || gallery["japanese_title"],
                            created_at: gallery["upload_date"],
                            tags: (gallery["tags"] || []).map(makeTag),
                            preview_url: thumbPath ? "https://" + THUMBNAILS_DOMAIN + "/" + thumbPath : undefined,
                            preview_width: gallery["thumbnail_width"] ?? thumb?.["width"],
                            preview_height: gallery["thumbnail_height"] ?? thumb?.["height"],
                        };
                    });
                    return {
                        images,
                        pageCount: data["num_pages"],
                        imageCount: data["total"],
                    };
                },
            },
            gallery: {
                url: (query) => {
                    return "/api/v2/galleries/" + query.id;
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    const tags = (data["tags"] || []).map(makeTag);
                    const images = (data["pages"] || []).map((page) => ({
                        created_at: data["upload_date"],
                        tags,
                        file_url: "https://" + IMAGES_DOMAIN + "/" + page["path"],
                        width: page["width"],
                        height: page["height"],
                        preview_url: page["thumbnail"] ? "https://" + THUMBNAILS_DOMAIN + "/" + page["thumbnail"] : undefined,
                        preview_width: page["thumbnail_width"],
                        preview_height: page["thumbnail_height"],
                    }));
                    return {
                        images,
                        pageCount: 1,
                        imageCount: data["num_pages"],
                    };
                },
            },
        },
        html: {
            name: "Regex",
            auth: [],
            forcedLimit: 25,
            search: {
                url: (query) => {
                    const search = BooruGrabber.parseSearchQuery(query.search, meta);
                    if (search.query.length > 0) {
                        return "/search/?page=" + query.page + "&sort=" + search.sort + "&q=" + encodeURIComponent(search.query);
                    }
                    if (search.sort !== "date") {
                        console.warn("Sorting is not supported without search.");
                    }
                    return "/?page=" + query.page;
                },
                parse: (src) => {
                    const matches = BooruGrabber.regexMatches('<div class="gallery" data-tags="(?<tag_ids>[0-9 ]+)"><a href="(?<page_url>/g/(?<id>[0-9]+)/)" class="cover"[^>]*><img[^>]*><noscript><img src="(?<preview_url>[^"]+)" width="(?<preview_width>[0-9]+)" height="(?<preview_height>[0-9]+)"[^>]*></noscript><div class="caption">(?<name>[^<]+)</div>', src);
                    const images = matches.map(makeGallery);
                    return {
                        images,
                        pageCount: BooruGrabber.regexToConst("page", '<a href="[^"]+page=(?<page>[0-9]+)[^"]*" class="last">', src),
                        imageCount: BooruGrabber.countToInt(BooruGrabber.regexToConst("count", "<h2>(?<count>[0-9,]+) Results</h2>", src)),
                    };
                },
            },
            gallery: {
                url: (query) => {
                    return "/g/" + query.id + "/";
                },
                parse: (src) => {
                    const matches = BooruGrabber.regexMatches('<a class="gallerythumb"[^>]*>\\s*<img[^>]*><noscript><img src="(?<preview_url>[^"]+)" width="(?<preview_width>[0-9]+)" height="(?<preview_height>[0-9]+)"[^>]*>', src);
                    const images = matches.map(makeImage);
                    return {
                        images,
                        pageCount: 1,
                        imageCount: BooruGrabber.countToInt(BooruGrabber.regexToConst("count", '<p class="gpc">Showing [0-9,]+ - [0-9,]+ of (?<count>[0-9,]+) images</p>', src)),
                    };
                },
            },
        },
    },
};
