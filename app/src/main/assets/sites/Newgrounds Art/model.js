// Newgrounds Art (www.newgrounds.com/art), from the website (2026-12): tag search is /search/conduct/art?terms=…,
// browsing without tags is the featured feed (/art/featured?offset=…&inner=1, JSON with the HTML cells). The full
// image is linked on each art page.
const ratingMap = {
    e: "general",
    t: "safe",
    m: "questionable",
    a: "explicit",
};
const PER_PAGE = 28;
function parseCells(html) {
    const re = /<a href="(https:\/\/www\.newgrounds\.com\/art\/view\/([^/"]+)\/([^"]+))" class="item-portalitem-art-[a-z]+" title="([^"]*)"[^>]*>\s*<div class="item-icon">\s*<img\s+src="([^"]+)"[^>]*>([\s\S]*?)<\/a>/g;
    const images = [];
    let m;
    while ((m = re.exec(html)) !== null) {
        const id = m[5].match(/\/thumbnails\/\d+\/(\d+)/);
        const rating = m[6].match(/ngicon-small-rated-([etma])/);
        images.push({
            identity: { id: id ? id[1] : m[1], page_url: m[1] },
            id: id ? id[1] : undefined,
            page_url: m[1],
            author: m[2],
            name: BooruGrabber.htmlDecode ? BooruGrabber.htmlDecode(m[4]) : m[4],
            preview_url: m[5],
            rating: rating ? ratingMap[rating[1]] : undefined,
        });
    }
    return images;
}
const meta = {
    sort: {
        type: "options",
        options: ["relevance", "date", "score", "views"],
        default: "date",
    },
};
export const source = {
    name: "Newgrounds Art",
    meta,
    modifiers: ["sort:relevance", "sort:date", "sort:score", "sort:views"],
    searchFormat: {
        and: " ",
    },
    apis: {
        html: {
            name: "Regex",
            auth: [],
            forcedLimit: PER_PAGE,
            search: {
                url: (query) => {
                    const parsed = BooruGrabber.parseSearchQuery(query.search, meta);
                    if (parsed.query) {
                        const terms = parsed.query.replace(/_/g, " ");
                        const sort = parsed.sort === "relevance" ? "" : "&sort=" + parsed.sort;
                        return "https://www.newgrounds.com/search/conduct/art?terms=" + encodeURIComponent(terms) + sort + "&page=" + query.page;
                    }
                    return {
                        url: "https://www.newgrounds.com/art/featured?offset=" + ((query.page - 1) * PER_PAGE) + "&inner=1",
                        headers: { "X-Requested-With": "XMLHttpRequest" },
                    };
                },
                parse: (src, statusCode, url) => {
                    if (src.trim()[0] === "{") {
                        const data = JSON.parse(src);
                        return {
                            images: parseCells(data["content"] || ""),
                            imageCount: data["total"],
                            pageCount: data["total"] ? Math.ceil(data["total"] / PER_PAGE) : undefined,
                        };
                    }
                    const images = parseCells(src);
                    const pages = [...src.matchAll(/[?&]page=(\d+)/g)].map((m) => parseInt(m[1], 10));
                    const current = parseInt((url || "").match(/[?&]page=(\d+)/)?.[1] || "1", 10);
                    return {
                        images,
                        pageCount: Math.max(current, ...pages),
                    };
                },
            },
            details: {
                url: (id, md5, opts, identity) => {
                    return identity?.["page_url"] || "";
                },
                parse: (src) => {
                    const full = src.match(/<a href="(https:\/\/art\.ngfiles\.com\/images\/[^"]+)"[^>]*class="medium_image"/)
                        || src.match(/(https:\/\/art\.ngfiles\.com\/images\/[^"'\s]+)/);
                    if (!full) {
                        return { error: "No image on the art page" };
                    }
                    const date = src.match(/itemprop="datePublished" content="([^"]+)"/);
                    return {
                        imageUrl: full[1].replace(/&amp;/g, "&"),
                        createdAt: date ? date[1] : undefined,
                    };
                },
            },
            check: {
                url: () => {
                    return "https://www.newgrounds.com/art";
                },
                parse: (src) => {
                    return src.indexOf("newgrounds.com") !== -1;
                },
            },
        },
    },
};
