// Sankaku Complex (www.sankakucomplex.com, formerly Sankaku Channel) and Idol Complex (www.idolcomplex.com),
// through the JSON API the sites' own web apps use (sankakuapi.com / i.sankakuapi.com). Listings page with a
// cursor ("next"); the file URLs are signed and come from /posts/<id>/fu, loaded before downloading.
// Sign-in: login.*/auth/token, then /sso/token-exchange for the API token (login/exchangeUrl in defaults.ini).
function apiBase(baseUrl) {
    return baseUrl.indexOf("idolcomplex") !== -1 || baseUrl.indexOf("//idol.") !== -1
        ? "https://i.sankakuapi.com"
        : "https://sankakuapi.com";
}
const apiHeaders = {
    "Accept": "application/vnd.sankaku.api+json;v=2",
    "Platform": "web-app",
    "Api-Version": "2",
    "Client-Type": "non-premium",
};
function buildSearch(search) {
    // "ratio:4:3" meta → "4:3_aspect_ratio" tag
    return search.replace(/(^| )ratio:(\d+:\d+)($| )/g, "$1$2_aspect_ratio$3").trim();
}
function setParam(url, key, value) {
    const re = new RegExp("([?&])" + key + "=[^&]*");
    if (re.test(url)) {
        return url.replace(re, "$1" + key + "=" + encodeURIComponent(value));
    }
    return url + (url.indexOf("?") === -1 ? "?" : "&") + key + "=" + encodeURIComponent(value);
}
function parseImage(raw) {
    const names = raw["tag_names"] || [];
    const tags = (raw["tags"] || []).map((t, i) => ({
        name: names.length === raw["tags"].length ? names[i] : String(t["tagName"] || t["name_en"] || t["name"]).toLowerCase().replace(/ /g, "_"),
        typeId: t["type"],
        count: t["post_count"] ?? t["count"],
    }));
    const img = {
        identity: { id: raw["id"] },
        page_url: "/posts/" + raw["id"],
        md5: raw["md5"],
        rating: raw["rating"],
        author: raw["author"]?.["name"],
        width: raw["width"],
        height: raw["height"],
        file_size: raw["file_size"],
        ext: raw["file_ext"],
        created_at: raw["created_at"]?.["s"],
        score: raw["total_score"],
        has_children: raw["has_children"],
        parent_id: raw["parent_id"],
        sources: raw["source"] && raw["source"] !== "removed" ? [raw["source"]] : undefined,
        preview_url: raw["preview_url"],
        preview_width: raw["preview_width"],
        preview_height: raw["preview_height"],
        sample_url: raw["sample_url"] || undefined,
        sample_width: raw["sample_width"],
        sample_height: raw["sample_height"],
        file_url: raw["file_url"] || undefined,
        tags: tags.length > 0 ? tags : names,
    };
    return img;
}
export const source = {
    name: "Sankaku",
    modifiers: ["rating:safe", "rating:questionable", "rating:explicit", "user:", "fav:", "md5:", "source:", "id:", "width:", "height:", "score:", "mpixels:", "filesize:", "date:", "order:id", "order:id_desc", "order:score", "order:score_asc", "order:mpixels", "order:mpixels_asc", "order:filesize", "order:landscape", "order:portrait", "order:favcount", "order:rank", "order:quality", "order:popularity", "parent:none"],
    forcedTokens: ["*"],
    tagFormat: {
        case: "lower",
        wordSeparator: "_",
    },
    searchFormat: {
        and: " ",
        or: {
            separator: " ",
            prefix: "~",
        },
        parenthesis: false,
        precedence: "or",
    },
    auth: {
        oauth2: {
            type: "oauth2",
            authType: "password_json",
            // Overridden per site by login/tokenUrl (login.sankakucomplex.com, login.idol.sankakucomplex.com)
            tokenUrl: "https://login.sankakucomplex.com/auth/token",
        },
    },
    apis: {
        json: {
            name: "JSON",
            auth: [],
            maxLimit: 100,
            search: {
                parseErrors: true,
                url: (query, opts) => {
                    const url = apiBase(opts.baseUrl) + "/v2/posts/keyset?lang=en&default_threshold=2&hide_posts_in_books=in-larger-tags"
                        + "&limit=" + opts.limit + "&page=" + query.page + "&tags=" + encodeURIComponent(buildSearch(query.search));
                    return { url, headers: apiHeaders };
                },
                parse: (src, statusCode, url) => {
                    let data;
                    try {
                        data = JSON.parse(src);
                    }
                    catch (e) {
                        return { error: "Invalid JSON response (" + statusCode + ")" };
                    }
                    if (data["success"] === false || data["error"] || data["code"]) {
                        return { error: String(data["error"] || data["code"] || "API error") };
                    }
                    const posts = Array.isArray(data) ? data : (data["data"] || []);
                    const images = posts.map(parseImage);
                    const next = data["meta"]?.["next"];
                    let urlNextPage;
                    if (next && url) {
                        const page = parseInt(url.match(/[?&]page=(\d+)/)?.[1] || "1", 10);
                        urlNextPage = setParam(setParam(url, "next", next), "page", String(page + 1));
                    }
                    return { images, urlNextPage };
                },
            },
            details: {
                url: (id, md5, opts, identity) => {
                    const postId = identity?.["id"] || id;
                    return { url: apiBase(opts.baseUrl) + "/posts/" + postId + "/fu?lang=en", headers: apiHeaders };
                },
                parse: (src) => {
                    let data;
                    try {
                        data = JSON.parse(src);
                    }
                    catch (e) {
                        return { error: "Invalid JSON response" };
                    }
                    const d = data["data"] || data;
                    if (!d["file_url"]) {
                        return { error: String(data["error"] || data["code"] || "No file URL (this post may need a sign-in)") };
                    }
                    return { imageUrl: d["file_url"] };
                },
            },
            check: {
                url: () => {
                    return "/";
                },
                parse: (src) => {
                    return src.indexOf("Sankaku") !== -1 || src.indexOf("sankaku") !== -1;
                },
            },
        },
    },
};
