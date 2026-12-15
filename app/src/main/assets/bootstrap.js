// Natives the site sources expect (BooruGrabber.*, console) and the entry points the app calls.
// Native work (HTML/XML parsing, regexes) happens in Kotlin through __host(name, a, b).
"use strict";
var BooruGrabber = {};
var window = {};

(function () {
    function HtmlNode(id) { this.__id = id; }
    function wrap(id) { return id === undefined || id === null || id === "" ? undefined : new HtmlNode(id); }
    HtmlNode.prototype.outerHTML = function () { return __host("html.outer", this.__id) || ""; };
    HtmlNode.prototype.innerHTML = function () { return __host("html.inner", this.__id) || ""; };
    HtmlNode.prototype.innerText = function () { return __host("html.text", this.__id) || ""; };
    HtmlNode.prototype.tag = function () { return __host("html.tag", this.__id) || ""; };
    HtmlNode.prototype.attr = function (name) { return __host("html.attr", this.__id, String(name)) || ""; };
    HtmlNode.prototype.path = function () { return JSON.parse(__host("html.path", this.__id) || "[]"); };
    HtmlNode.prototype.pathIds = function () { return JSON.parse(__host("html.pathIds", this.__id) || "[]"); };
    HtmlNode.prototype.parent = function () { return wrap(__host("html.parent", this.__id)); };
    HtmlNode.prototype.find = function (sel) {
        var ids = JSON.parse(__host("html.find", this.__id, String(sel)) || "[]");
        return ids.map(function (i) { return new HtmlNode(i); });
    };

    BooruGrabber.htmlDecode = function (s) { return __host("htmlDecode", s === undefined || s === null ? "" : String(s)) || ""; };
    BooruGrabber.regexMatches = function (rx, src) {
        return JSON.parse(__host("regexMatches", String(rx), src === undefined || src === null ? "" : String(src)) || "[]");
    };
    BooruGrabber.parseXML = function (xml) {
        var r = __host("parseXML", xml === undefined || xml === null ? "" : String(xml));
        return r ? JSON.parse(r) : undefined;
    };
    BooruGrabber.parseHTML = function (html, fragment) {
        return wrap(__host("parseHTML", html === undefined || html === null ? "" : String(html), fragment ? "1" : ""));
    };

    var levels = ["debug", "error", "info", "log", "warn"];
    var cons = {};
    levels.forEach(function (l) {
        cons[l] = function () {
            var parts = [];
            for (var i = 0; i < arguments.length; i++) {
                var a = arguments[i];
                parts.push(typeof a === "string" ? a : (function () { try { return JSON.stringify(a); } catch (e) { return String(a); } })());
            }
            __host("log", l, parts.join(" "));
        };
    });
    globalThis.console = cons;
})();

// ---- entry points ---------------------------------------------------------------------------------

var __sources = {};

function __path(obj, path) {
    var parts = path.split(".");
    for (var i = 0; i < parts.length; i++) {
        if (obj === undefined || obj === null) return undefined;
        obj = obj[parts[i]];
    }
    return obj;
}

function __plain(v) {
    // JSON-safe copy without functions
    if (v === undefined || typeof v === "function") return undefined;
    return JSON.parse(JSON.stringify(v, function (k, x) { return typeof x === "function" ? undefined : x; }));
}

function __describeApi(src, key) {
    var api = src.apis[key];
    function cst(p) {
        var v = __path(api, p);
        return v !== undefined ? v : __path(src, p);
    }
    function fn(p) { return typeof __path(api, p) === "function"; }
    var endpoints = {};
    if (api.endpoints) {
        Object.keys(api.endpoints).forEach(function (k) {
            var e = api.endpoints[k];
            endpoints[k] = { name: e.name, input: __plain(e.input), auth: __plain(e.auth), parseErrors: !!e.parseErrors };
        });
    }
    var tagTypes = api.tagTypes;
    return {
        key: key,
        name: api.name,
        auth: __plain(cst("auth")) || [],
        maxLimit: cst("maxLimit"),
        forcedLimit: cst("forcedLimit"),
        forcedTokens: __plain(cst("forcedTokens")) || [],
        modifiers: __plain(cst("modifiers")) || [],
        searchParseInput: !!cst("search.parseInput"),
        searchUrls: !!cst("search.urls"),
        searchFiles: !!cst("search.files"),
        searchParseErrors: !!cst("search.parseErrors"),
        detailsParseErrors: !!cst("details.parseErrors"),
        galleryParseErrors: !!cst("gallery.parseErrors"),
        detailsFull: !!cst("details.fullResults"),
        hasSearch: fn("search.url"),
        hasDetails: fn("details.url"),
        hasGallery: fn("gallery.url"),
        hasTags: fn("tags.url"),
        hasTagTypes: fn("tagTypes.url"),
        tagTypesFalse: tagTypes === false,
        hasCheck: fn("check.url"),
        endpoints: endpoints
    };
}

function __bgLoad(disk, code) {
    var wrapped = "(function() { var window = {}; " + code.replace(/export\s+(?:var|const|let)\s+source\s*=/, "return ") + "\n})()";
    var src = (0, eval)(wrapped);
    if (!src || typeof src !== "object") throw new Error("model.js did not return a source");
    __sources[disk] = src;
    var apis = [];
    Object.keys(src.apis || {}).forEach(function (k) { apis.push(__describeApi(src, k)); });
    return JSON.stringify({
        name: src.name,
        tokens: __plain(src.tokens) || [],
        modifiers: __plain(src.modifiers) || [],
        forcedTokens: __plain(src.forcedTokens) || [],
        tagFormat: __plain(src.tagFormat),
        searchFormat: __plain(src.searchFormat),
        meta: __plain(src.meta),
        auth: __plain(src.auth) || {},
        apis: apis
    });
}

// what: "search.url", "details.parse", "endpoints.<name>.url", ...; args: JSON array
function __bgCall(disk, apiKey, what, argsJson) {
    try {
        var src = __sources[disk];
        if (!src) return JSON.stringify({ __error: "Unknown source " + disk });
        var api = src.apis[apiKey];
        var dot = what.lastIndexOf(".");
        var owner = __path(api, what.substring(0, dot));
        var f = owner ? owner[what.substring(dot + 1)] : undefined;
        if (typeof f !== "function") return JSON.stringify({ __error: "This API does not support " + what });
        var args = argsJson ? JSON.parse(argsJson) : [];
        var r = f.apply(owner, args);
        if (r === undefined) return "null";
        return JSON.stringify(r, function (k, x) { return typeof x === "function" ? undefined : x; });
    } catch (e) {
        return JSON.stringify({ __error: String(e && e.message ? e.message : e) + (e && e.stack ? "\n" + e.stack : "") });
    }
}

// Filename / condition JavaScript: vars is a JSON object of the tokens; dates come as {"__date": ms}
function __bgEvalWith(varsJson, script) {
    var vars = JSON.parse(varsJson);
    function revive(o) {
        if (o && typeof o === "object" && !Array.isArray(o)) {
            if (o.__date !== undefined && Object.keys(o).length === 1) return new Date(o.__date);
            Object.keys(o).forEach(function (k) { o[k] = revive(o[k]); });
        }
        return o;
    }
    vars = revive(vars);
    var names = Object.keys(vars).filter(function (k) { return /^[A-Za-z_$][\w$]*$/.test(k); });
    var values = names.map(function (k) { return vars[k]; });
    try {
        var f = Function.apply(null, names.concat(["return eval(" + JSON.stringify(script) + ");"]));
        var r = f.apply(null, values);
        return JSON.stringify({ ok: r === undefined ? null : r });
    } catch (e) {
        return JSON.stringify({ __error: String(e && e.message ? e.message : e) });
    }
}
