function buildImage(raw) {
    const map = {
        "id": "id",
        "md5": "hash_id",
        "name": "title",
        "author": "user.username",
        "tags": "tags",
        "createdAt": "created_at",
    };
    const img = BooruGrabber.mapFields(raw, map);
    img.rating = raw.hide_as_adult ? "explicit" : "safe";
    img.preview_url = raw.smaller_square_cover_url || raw.cover?.thumb_url;
    img.authorid = raw.user_id || raw.user?.id;
    if (raw.icons?.multiple_images) {
        img.type = "gallery";
    }
    return img;
}
function buildGalleryImage(raw, base) {
    const map = {
        "id": "id",
        "width": "width",
        "height": "height",
        "sample_url": "image_url",
        "file_url": "image_url",
        "name": "title",
    };
    const asset = BooruGrabber.mapFields(raw, map);
    if (raw.asset_type === "video" || raw.asset_type === "video_clip") {
        delete asset.file_url;
    }
    else {
        asset.file_url = asset.sample_url.replace("/large/", "/4k/");
    }
    const img = { ...base, ...asset };
    if (!img.preview_url && img.sample_url) {
        img.preview_url = img.sample_url.replace("/large/", "/smaller_square/");
    }
    return img;
}
const meta = {
    user: {
        type: "input",
    },
};
export const source = {
    name: "ArtStation",
    modifiers: [],
    forcedTokens: [],
    meta,
    apis: {
        json: {
            name: "JSON",
            auth: [],
            maxLimit: 50,
            search: {
                url: (query, opts) => {
                    const search = BooruGrabber.parseSearchQuery(query.search, meta);
                    if (search.query) {
                        // The search API wants a CSRF token: "token:<key>@<path>" headers are filled in by the app with the
                        // JSON answer of a POST to that path (like gallery-dl does)
                        return {
                            method: "POST",
                            url: "/api/v2/search/projects.json",
                            data: {
                                query: search.query,
                                page: query.page,
                                per_page: opts.limit,
                                sorting: "date",
                                pro_first: "0",
                                filters: [],
                                additional_fields: [],
                            },
                            headers: {
                                "Accept": "application/json, text/plain, */*",
                                "PUBLIC-CSRF-TOKEN": "token:public_csrf_token@/api/v2/csrf_protection/token.json",
                            },
                        };
                    }
                    if (search.user) {
                        return "/users/" + search.user + "/projects.json?page=" + query.page + "&per_page=" + opts.limit;
                    }
                    return "/api/v2/community/explore/projects/latest.json?page=" + query.page + "&per_page=" + Math.max(10, opts.limit);
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    if (!data.data || typeof data.data === "string") {
                        return { error: data.data || "Error" };
                    }
                    return {
                        images: data.data.map(buildImage),
                        imageCount: data.total_count,
                    };
                },
            },
            gallery: {
                url: (query) => {
                    return "/projects/" + query.md5 + ".json";
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    if (!data.assets) {
                        return { error: "Not a gallery" };
                    }
                    const images = [];
                    const base = buildImage(data);
                    for (const asset of data.assets) {
                        images.push(buildGalleryImage(asset, base));
                    }
                    return {
                        images,
                        imageCount: images.length,
                    };
                },
            },
            details: {
                fullResults: true,
                url: (id, md5) => {
                    return "/projects/" + md5 + ".json";
                },
                parse: (src) => {
                    const data = JSON.parse(src);
                    if (!data.assets) {
                        return { error: "Error" };
                    }
                    if (data.assets.length > 1) {
                        return { error: "Not an image (gallery)" };
                    }
                    const base = buildImage(data);
                    return buildGalleryImage(data.assets[0], base);
                },
            },
        },
    },
};
