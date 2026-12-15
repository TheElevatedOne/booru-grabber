// Hitomi.la. Its search reads binary index files and one gallery file per result, so the app does that natively
// (net/Hitomi.kt) and answers the hitomi-api:// addresses below with JSON.
// Search like on the site: female:big_ass artist:x series:x character:x group:x type:manga language:english,
// -term to exclude, free text, orderby:popular orderbykey:today|week|month|year, orderbydirection:random.
const PER_PAGE = 25;
function galleryToImage(g) {
    return {
        type: "gallery",
        id: g["id"],
        name: g["title"],
        gallery_count: g["pages"],
        page_url: g["url"],
        created_at: g["date"],
        author: (g["artists"] || []).join(" "),
        tags: g["tags"],
        preview_url: g["thumb"],
        rating: "explicit",
    };
}
export const source = {
    name: "Hitomi",
    modifiers: [
        "female:", "male:", "artist:", "series:", "character:", "group:", "type:", "language:",
        "orderby:popular", "orderby:date", "orderbykey:today", "orderbykey:week", "orderbykey:month", "orderbykey:year",
        "orderbydirection:random",
    ],
    forcedTokens: ["*"],
    tagFormat: {
        case: "lower",
        wordSeparator: "_",
    },
    searchFormat: {
        and: " ",
    },
    apis: {
        json: {
            name: "JSON",
            auth: [],
            forcedLimit: PER_PAGE,
            search: {
                url: (query) => {
                    return "hitomi-api://search?per=" + PER_PAGE + "&page=" + query.page + "&q=" + encodeURIComponent(query.search);
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    return {
                        images: (data["galleries"] || []).map(galleryToImage),
                        imageCount: data["total"],
                        pageCount: Math.max(1, Math.ceil(data["total"] / PER_PAGE)),
                    };
                },
            },
            gallery: {
                url: (query) => {
                    return "hitomi-api://gallery/" + query.id;
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    const g = data["gallery"] || {};
                    const images = (data["images"] || []).map((img) => ({
                        id: g["id"],
                        file_url: img["url"],
                        sample_url: img["url"],
                        preview_url: img["thumb"],
                        width: img["width"],
                        height: img["height"],
                        ext: "webp",
                        name: img["name"],
                        created_at: g["date"],
                        author: (g["artists"] || []).join(" "),
                        tags: g["tags"],
                    }));
                    return {
                        images,
                        pageCount: 1,
                        imageCount: images.length,
                    };
                },
            },
            check: {
                url: () => {
                    return "hitomi-api://search?per=1&page=1&q=";
                },
                parse: (src) => {
                    return src.indexOf("galleries") !== -1;
                },
            },
        },
    },
};
