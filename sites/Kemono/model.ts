// Kemono-style archives (kemono.cr, coomer.st, pawchive.pw and other copies of the same software).
// Searches posts by text, and a pasted creator or post URL ("https://kemono.cr/patreon/user/123",
// "fanbox/user/456/post/789") lists that creator's posts or that post's files.

const services = "patreon|fanbox|fantia|afdian|boosty|gumroad|subscribestar|dlsite|discord|onlyfans|fansly|candfans";
const creatorRegex = new RegExp("(?:^|/)(" + services + ")/(?:user|server)/([^/?#\\s]+)(?:/post/([^/?#\\s]+))?", "i");

// The API refuses requests that look like a browser asking for a page
const apiHeaders = { "Accept": "text/css" };

interface ICreatorQuery {
    service: string;
    user: string;
    post?: string;
}

function parseCreator(search: string): ICreatorQuery | undefined {
    const m = search.trim().match(creatorRegex);
    if (!m) {
        return undefined;
    }
    return { service: m[1].toLowerCase(), user: decodeURIComponent(m[2]), post: m[3] };
}

// File URL: "/0e/d3/hash.png" → "/data/0e/d3/hash.png", on the file's own server when the API gives it
// (pawchive only serves files from its nX servers, with an extra prefix in the path: "/2e0/48/e048…")
function fileUrlOf(f: any): string | undefined {
    const path: string | undefined = f?.path;
    if (!path) {
        return undefined;
    }
    if (path.substring(0, 4) === "http") {
        return path;
    }
    const rel = path.indexOf("/data/") === 0 ? path : "/data" + (path[0] === "/" ? path : "/" + path);
    // Like the site's own links: the original file name as ?f=
    const query = f.name ? "?f=" + encodeURIComponent(String(f.name)) : "";
    return (f.server ? String(f.server).replace(/\/$/, "") + rel : rel) + query;
}

// pawchive copies its files from kemono.cr / coomer.st: a file it has not copied yet (404) may still be there.
// The archives use the plain hash layout and redirect to their own file server.
function mirrorsOf(f: any, service: string): string[] | undefined {
    const path: string | undefined = f?.path;
    if (!path || !f.server || String(f.server).indexOf("pawchive") === -1) {
        return undefined;
    }
    const name = path.substring(path.lastIndexOf("/") + 1);
    if (!/^[0-9a-f]{64}\./i.test(name)) {
        return undefined;
    }
    const host = ["onlyfans", "fansly", "candfans"].indexOf(service) !== -1 ? "coomer.st" : "kemono.cr";
    const query = f.name ? "?f=" + encodeURIComponent(String(f.name)) : "";
    return [`https://${host}/data/${name.substring(0, 2)}/${name.substring(2, 4)}/${name}${query}`];
}

// Thumbnails always use the plain hash layout: /thumbnail/data/e0/48/e048….jpg, on the img. server
function thumbnailOf(f: any): string | undefined {
    const path: string | undefined = f?.path;
    if (!path || !/\.(jpe?g|png|gif|webp|avif|bmp)$/i.test(path)) {
        return undefined;
    }
    const name = path.substring(path.lastIndexOf("/") + 1);
    const rel = "/thumbnail/data/" + name.substring(0, 2) + "/" + name.substring(2, 4) + "/" + name;
    return f.server ? String(f.server).replace(/\/\/[^./]+\./, "//img.").replace(/\/$/, "") + rel : rel;
}

function fileName(file: any): string | undefined {
    return file?.name ? String(file.name).replace(/\.[^.]+$/, "") : undefined;
}

// Files of a post: the main file then the attachments, without duplicates
function postFiles(post: any, attachments?: any[]): any[] {
    const files: any[] = [];
    const seen: { [path: string]: boolean } = {};
    const add = (f: any) => {
        if (f && f.path && !seen[f.path]) {
            seen[f.path] = true;
            files.push(f);
        }
    };
    add(post["file"]);
    for (const a of attachments || post["attachments"] || []) {
        add(a);
    }
    return files;
}

function parsePost(post: any, attachments?: any[]): IImage {
    const files = postFiles(post, attachments);
    const first = files[0];
    const img: IImage = {
        identity: {
            service: post["service"],
            user: post["user"],
            id: post["id"],
        },
        id: post["id"],
        author_id: post["user"],
        page_url: `/${post["service"]}/user/${post["user"]}/post/${post["id"]}`,
        name: post["title"] || fileName(first),
        created_at: post["published"] || post["added"],
        file_url: fileUrlOf(first),
        file_url_alternatives: mirrorsOf(first, post["service"]),
        preview_url: thumbnailOf(first),
    } as any;
    if (files.length > 1) {
        img.type = "gallery";
        img.gallery_count = files.length;
        // The listing already has every file: downloads open the post without another request
        (img as any).gallery_images = expandFiles(img, files);
    }
    return img;
}

function expandFiles(base: IImage, files: any[]): IImage[] {
    return files.map((f: any, i: number) => {
        return {
            ...base,
            type: "image",
            gallery_count: undefined,
            gallery_images: undefined,
            name: (base.name || "") + (i > 0 ? " " + (i + 1) : ""),
            file_url: fileUrlOf(f),
            file_url_alternatives: mirrorsOf(f, (base as any).identity?.service),
            preview_url: thumbnailOf(f),
        } as any;
    });
}

// One result per file, for a single post
function expandPost(post: any, attachments?: any[]): IImage[] {
    return expandFiles(parsePost(post, attachments), postFiles(post, attachments));
}

// The single-post endpoint answers {post, attachments} (kemono, coomer), the post itself (pawchive)
// or [post] (older copies)
function isSinglePost(data: any): boolean {
    return !!data && !Array.isArray(data) && (!!data["post"] || (data["id"] !== undefined && data["service"] !== undefined));
}

function parseSinglePost(data: any): IImage[] {
    if (Array.isArray(data)) {
        return data.length > 0 ? expandPost(data[0]) : [];
    }
    if (data && data["post"]) {
        return expandPost(data["post"], data["attachments"]);
    }
    if (isSinglePost(data)) {
        return expandPost(data);
    }
    return [];
}

export const source: ISource = {
    name: "Kemono",
    tagFormat: {
        case: "lower",
        wordSeparator: " ",
    },
    searchFormat: {
        and: " ",
    },
    auth: {
        session: {
            type: "post",
            url: "/api/v1/authentication/login",
            fields: [
                {
                    id: "pseudo",
                    key: "username",
                },
                {
                    id: "password",
                    key: "password",
                    type: "password",
                },
            ],
            check: {
                type: "cookie",
                key: "session",
            },
        },
    },
    apis: {
        json: {
            name: "JSON",
            auth: [],
            forcedLimit: 50,
            search: {
                parseErrors: true,
                urls: true,
                files: true,
                url: (query: ISearchQuery, opts: IUrlOptions): IRequest => {
                    const offset = (query.page - 1) * 50;
                    const creator = parseCreator(query.search);
                    if (creator && creator.post) {
                        return { url: `/api/v1/${creator.service}/user/${creator.user}/post/${creator.post}`, headers: apiHeaders };
                    }
                    if (creator) {
                        return { url: `/api/v1/${creator.service}/user/${creator.user}/posts?o=${offset}`, headers: apiHeaders };
                    }
                    const q = query.search.trim();
                    return { url: "/api/v1/posts?o=" + offset + (q ? "&q=" + encodeURIComponent(q) : ""), headers: apiHeaders };
                },
                parse: (src: string, statusCode: number): IParsedSearch | IError => {
                    let data: any;
                    try {
                        data = JSON.parse(src);
                    } catch (e) {
                        return { error: statusCode === 429 ? "Too many requests, wait a bit" : "Invalid JSON response (" + statusCode + ")" };
                    }
                    if (data && !Array.isArray(data) && data["error"]) {
                        return { error: String(data["error"]) };
                    }
                    // A single post: all its files
                    if (isSinglePost(data)) {
                        const images = parseSinglePost(data);
                        return { images, imageCount: images.length, pageCount: 1 };
                    }
                    // Creator posts (array) or a text search ({count, posts})
                    const posts: any[] = Array.isArray(data) ? data : (data["posts"] || data["results"] || []);
                    const images = posts.filter((p: any) => postFiles(p).length > 0).map((p: any) => parsePost(p))  // posts not archived yet have no files;
                    const count = Array.isArray(data) ? undefined : (data["count"] ?? data["true_count"]);
                    return {
                        images,
                        imageCount: count !== undefined ? parseInt(String(count), 10) : undefined,
                    };
                },
            },
            gallery: {
                url: (query: IGalleryQuery): IRequest => {
                    const identity = query.identity!;
                    return { url: `/api/v1/${identity["service"]}/user/${identity["user"]}/post/${identity["id"]}`, headers: apiHeaders };
                },
                parse: (src: string): IParsedGallery | IError => {
                    let data: any;
                    try {
                        data = JSON.parse(src);
                    } catch (e) {
                        return { error: "Invalid JSON response" };
                    }
                    const images = parseSinglePost(data);
                    return { images, imageCount: images.length, pageCount: 1 };
                },
            },
            check: {
                url: (): string => {
                    return "/";
                },
                parse: (src: string): boolean => {
                    return src.indexOf("post-card") !== -1 || src.indexOf("kemono") !== -1 || src.indexOf("coomer") !== -1;
                },
            },
        },
        html: {
            name: "Regex",
            auth: [],
            forcedLimit: 50,
            search: {
                urls: true,
                url: (query: ISearchQuery): string | IError => {
                    const offset = (query.page - 1) * 50;
                    const creator = parseCreator(query.search);
                    if (creator && creator.post) {
                        return { error: "Single posts need the JSON API." };
                    }
                    if (creator) {
                        return `/${creator.service}/user/${creator.user}?o=${offset}`;
                    }
                    return "/posts?o=" + offset + "&q=" + encodeURIComponent(query.search.trim());
                },
                parse: (src: string): IParsedSearch | IError => {
                    const html = BooruGrabber.parseHTML(src);
                    const articles = html.find("article.post-card");

                    const images: IImage[] = [];
                    for (const article of articles) {
                        const identity = {
                            service: article.attr("data-service"),
                            user: article.attr("data-user"),
                            id: article.attr("data-id"),
                        };
                        const header = article.find("header");
                        const time = article.find("time");
                        const image: IImage = {
                            identity,
                            id: identity["id"],
                            author_id: identity["user"],
                            name: header.length > 0 ? header[0].innerText().trim() : undefined,
                            created_at: time.length > 0 ? time[0].attr("datetime") : undefined,
                        } as any;

                        image.page_url = `/${identity["service"]}/user/${identity["user"]}/post/${identity["id"]}`;
                        const img = article.find("img.post-card__image");
                        if (img.length > 0) {
                            image.preview_url = img[0].attr("src");
                        }

                        // The files and their servers come from the post itself (JSON gallery endpoint);
                        // posts without files have nothing to download
                        const card = article.innerHTML();
                        const count = parseInt(BooruGrabber.regexToConst("count", "(?<count>\\d+) attachments?", card) || "0", 10);
                        if (count === 0 && img.length === 0) {
                            continue;
                        }
                        image.type = "gallery";
                        image.gallery_count = Math.max(count, 1);

                        images.push(image);
                    }

                    // 50 posts per page; the paginator links the last page as ?o=<offset>
                    let lastOffset = 0;
                    const pager = src.match(/<menu>[\s\S]*?<\/menu>/);
                    if (pager) {
                        const re = /[?&](?:amp;)?o=(\d+)/g;
                        let m: RegExpExecArray | null;
                        while ((m = re.exec(pager[0])) !== null) {
                            lastOffset = Math.max(lastOffset, parseInt(m[1], 10));
                        }
                    }
                    const total = BooruGrabber.regexToConst("count", "Showing \\d+ - \\d+ of (?<count>\\d+)", src);
                    return {
                        images,
                        imageCount: total ? parseInt(total, 10) : undefined,
                        pageCount: total ? Math.ceil(parseInt(total, 10) / 50) : (pager ? lastOffset / 50 + 1 : undefined),
                    };
                },
            },
        },
    },
};
