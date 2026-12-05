// cum.st: an archive of creator posts with its own API (/api/v1, files addressed by SHA-256).
// Searches posts by text, and a pasted creator or post URL ("https://cum.st/fansly/user/123",
// "onlyfans/user/name/post/456") lists that creator's posts or that post's files.

const creatorRegex = /(?:^|\/)([a-z]+)\/user\/([^/?#\s]+)(?:\/post\/([^/?#\s]+))?/i;
const imgBase = "https://img.cum.st";
const mediaBase = "https://cdn.cum.st";

function extensionOf(att: any): string {
    const name: string | undefined = att["originalFilename"];
    const ext = name && name.indexOf(".") !== -1 ? name.split(".").pop() : undefined;
    if (ext) {
        return ext.toLowerCase();
    }
    switch (att["kind"]) {
        case "gif": return "gif";
        case "video": return "mp4";
        case "audio": return "m4a";
        case "file": return "bin";
        default: return "jpg";
    }
}

// Same rules as the site: videos are always served as original.mp4
function fileUrlOf(att: any): string {
    const ext = att["kind"] === "video" ? "mp4" : extensionOf(att);
    return `${mediaBase}/media/${att["sha256"]}/original.${ext}`;
}

function previewOf(att: any): string | undefined {
    if (att["kind"] === "audio" || att["kind"] === "file") {
        return undefined;
    }
    return `${imgBase}/thumbnail/${att["sha256"]}/preview.webp`;
}

function baseImage(post: any, creatorId: string | undefined, att: any): IImage {
    const creator = post["creatorId"] || creatorId;
    const text: string = post["title"] || post["captionText"] || "";
    return {
        identity: {
            service: post["service"],
            user: creator,
            id: post["id"],
        },
        id: post["id"],
        author: post["creatorName"] || post["creator"]?.["name"],
        author_id: creator,
        name: text.substring(0, 120),
        created_at: post["published"] || post["added"],
        page_url: `/${post["service"]}/user/${creator}/post/${post["id"]}`,
        file_url: att ? fileUrlOf(att) : undefined,
        preview_url: att ? previewOf(att) : undefined,
        width: att?.["width"],
        height: att?.["height"],
        file_size: att?.["bytes"],
        md5: att?.["sha256"],
        ext: att ? (att["kind"] === "video" ? "mp4" : extensionOf(att)) : undefined,
    } as any;
}

function parsePost(post: any, creatorId?: string): IImage | undefined {
    const atts: any[] = (post["attachments"] || []).filter((a: any) => a && a["sha256"]);
    if (atts.length === 0) {
        return undefined;
    }
    const img = baseImage(post, creatorId, atts[0]);
    if (atts.length > 1) {
        img.type = "gallery";
        img.gallery_count = atts.length;
    }
    return img;
}

function expandPost(post: any, creatorId?: string): IImage[] {
    const atts: any[] = (post["attachments"] || []).filter((a: any) => a && a["sha256"]);
    return atts.map((att: any) => baseImage(post, creatorId, att));
}

function parseJson(src: string, statusCode: number): any {
    try {
        return JSON.parse(src);
    } catch (e) {
        return { error: statusCode === 429 ? "Too many requests, wait a bit" : "Invalid JSON response (" + statusCode + ")" };
    }
}

export const source: ISource = {
    name: "Cum.st",
    tagFormat: {
        case: "lower",
        wordSeparator: " ",
    },
    searchFormat: {
        and: " ",
    },
    apis: {
        json: {
            name: "JSON",
            auth: [],
            forcedLimit: 50,
            search: {
                parseErrors: true,
                urls: true,
                url: (query: ISearchQuery): string => {
                    const offset = (query.page - 1) * 50;
                    const m = query.search.trim().match(creatorRegex);
                    if (m && m[3]) {
                        return `/api/v1/${m[1].toLowerCase()}/user/${m[2]}/post/${m[3]}?include=linked,revisions`;
                    }
                    if (m) {
                        return `/api/v1/${m[1].toLowerCase()}/user/${m[2]}/posts?o=${offset}&n=50&compact=1&sort=recent`;
                    }
                    const q = query.search.trim();
                    if (!q) {
                        return `/api/v1/posts?o=${offset}&n=50&compact=1&sort=recent&type=media`;
                    }
                    return `/api/v1/posts?o=${offset}&n=50&compact=1&sort=relevance&q=${encodeURIComponent(q)}&type=media`;
                },
                parse: (src: string, statusCode: number): IParsedSearch | IError => {
                    const data = parseJson(src, statusCode);
                    if (data["error"]) {
                        return { error: String(data["error"]) };
                    }
                    // A single post: all its files
                    if (!data["posts"] && data["attachments"]) {
                        const images = expandPost(data);
                        return { images, imageCount: images.length, pageCount: 1 };
                    }
                    const images: IImage[] = [];
                    for (const post of data["posts"] || []) {
                        const img = parsePost(post);
                        if (img) {
                            images.push(img);
                        }
                    }
                    const total = data["total"];
                    return {
                        images,
                        imageCount: total,
                        pageCount: total !== undefined ? Math.ceil(total / 50) : undefined,
                    };
                },
            },
            gallery: {
                url: (query: IGalleryQuery): string => {
                    const identity = query.identity!;
                    return `/api/v1/${identity["service"]}/user/${identity["user"]}/post/${identity["id"]}?include=linked,revisions`;
                },
                parse: (src: string, statusCode: number): IParsedGallery | IError => {
                    const data = parseJson(src, statusCode);
                    if (data["error"]) {
                        return { error: String(data["error"]) };
                    }
                    const images = expandPost(data);
                    return { images, imageCount: images.length, pageCount: 1 };
                },
            },
            check: {
                url: (): string => {
                    return "/";
                },
                parse: (src: string): boolean => {
                    return src.indexOf("IMG_BASE_URL") !== -1;
                },
            },
        },
    },
};
