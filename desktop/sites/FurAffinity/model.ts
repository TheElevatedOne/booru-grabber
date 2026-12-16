function parseDate(src: string): string | undefined {
    // Current markup: <span class="popup_date" data-time="1796503324" title="December 5, 2026 11:42:04 PM">
    const time = src.match(/class="popup_date"[^>]*\sdata-time="(\d+)"/);
    if (time) {
        return new Date(parseInt(time[1], 10) * 1000).toISOString();
    }
    return BooruGrabber.regexToConst("date", '<strong><span title="(?<date>[^"]+)" class="popup_date">', src);
}

// A pasted user link: /gallery/<name>/, /scraps/<name>/ or /user/<name>/ (its gallery)
function parseUserLink(search: string): { folder: string, user: string } | undefined {
    const m = search.trim().match(/furaffinity\.net\/(gallery|scraps|user)\/([^/?#\s]+)/i);
    if (!m) {
        return undefined;
    }
    return { folder: m[1].toLowerCase() === "scraps" ? "scraps" : "gallery", user: m[2].toLowerCase() };
}

// Thumbnails of search, browse, gallery and scraps pages (galleries don't put the author in the class)
function parseFigures(src: string): IImage[] {
    const images: IImage[] = [];
    const re = /<figure id="sid-(\d+)" class="([^"]*)"[^>]*>([\s\S]*?)<\/figure>/g;
    let m: RegExpExecArray | null;
    while ((m = re.exec(src)) !== null) {
        const cls = m[2], body = m[3];
        const img = body.match(/<img[^>]*\ssrc="([^"]+)"[^>]*?\sdata-width="([0-9.]+)"\s*data-height="([0-9.]+)"/);
        if (!img) {
            continue;
        }
        const author = cls.match(/\bu-([^" ]+)/)?.[1] || body.match(/<a href="\/user\/([^/"]+)\/"/)?.[1];
        const tags = body.match(/data-tags="([^"]*)"/)?.[1];
        images.push({
            id: m[1],
            rating: cls.match(/\br-([^ ]+)/)?.[1],
            author,
            name: body.match(/<figcaption>[\s\S]*?<a [^>]*title="([^"]*)"/)?.[1],
            preview_url: img[1],
            preview_width: parseFloat(img[2]),
            preview_height: parseFloat(img[3]),
            tags: tags ? tags.split(" ").filter((t: string) => t && !/^[ucts]_/.test(t)) : undefined,
        } as any);
    }
    return images;
}

export const source: ISource = {
    name: "FurAffinity",
    tagFormat: {
        case: "lower",
        wordSeparator: "_",
    },
    searchFormat: {
        and: " ",
        or: " | ",
        parenthesis: true,
        precedence: "or",
    },
    apis: {
        html: {
            name: "Regex",
            auth: [],
            forcedLimit: 24,
            forcedTokens: ["*"],
            search: {
                parseErrors: true,
                urls: true,
                url: (query: ISearchQuery): string | IError => {
                    const link = parseUserLink(query.search);
                    if (link) {
                        return "/" + link.folder + "/" + link.user + "/" + query.page + "/";
                    }
                    const perpage = 24; // opts.limit <= 36 ? 24 : (opts.limit > 60 ? 72 : 48);
                    if (query.search.length === 0) {
                        return "/browse/?order-by=date&page=" + query.page + "&perpage=" + perpage;
                    }
                    return "/search/?q=" + encodeURIComponent(query.search) + "&order-by=date&range=all&page=" + query.page + "&perpage=" + perpage;
                },
                parse: (src: string, statusCode: number, url?: string): IParsedSearch | IError => {
                    const images = parseFigures(src);
                    const count = BooruGrabber.regexToConst("count", "\\(\\d+ - \\d+ of (?<count>\\d+)\\)", src);
                    // Galleries give no total: the last page is the one without a "Next" button
                    let pageCount: number | undefined;
                    const page = url?.match(/\/(?:gallery|scraps)\/[^/]+\/(\d+)\//);
                    if (page && !/<button[^>]*type="submit">Next<\/button>/.test(src)) {
                        pageCount = parseInt(page[1], 10);
                    }
                    return {
                        images,
                        imageCount: count ? parseInt(count, 10) : undefined,
                        pageCount,
                    };
                },
            },
            details: {
                url: (id: string, md5: string): string => {
                    return "/view/" + id + "/";
                },
                parse: (src: string): IParsedDetails => {
                    return {
                        tags: BooruGrabber.regexToTags('<a href="/search/@keywords [^"]+">(?<name>[^<]+)</a>', src),
                        createdAt: parseDate(src),
                        imageUrl: BooruGrabber.regexToConst("url", '<a[^>]*\\shref="(?<url>[^"]+)"[^>]*>\\s*(?:Download|Download Submission)\\s*</a>', src),
                    };
                },
            },
            check: {
                url: (): string => {
                    return "/";
                },
                parse: (src: string): boolean => {
                    return src.indexOf("Fur Affinity is &copy;") !== -1
                        || src.indexOf("Fur Affinity [dot] net") !== -1;
                },
            },
        },
    },
};
