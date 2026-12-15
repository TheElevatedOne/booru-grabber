package io.github.theelevatedone.boorugrabber.core

import io.github.theelevatedone.boorugrabber.js.JsEngine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class SizeType { Unknown, Thumbnail, Sample, Full }

data class Rect(val x: Int = 0, val y: Int = 0, val w: Int = 0, val h: Int = 0) {
    val empty get() = w <= 0 || h <= 0
}

data class Pool(val id: Int = 0, val name: String = "", val current: Int = 0, val next: Int = 0, val previous: Int = 0)

data class PageInformation(
    val page: Int = 0, val minId: Long = 0, val maxId: Long = 0, val minDate: String = "", val maxDate: String = "",
    val previousPage: String = "", val nextPage: String = "",
)

data class PageUrl(
    val error: String = "", val url: String = "", val headers: Map<String, String> = emptyMap(), val isPost: Boolean = false,
    val payload: String = "",
)

class RawMedia(
    val type: SizeType = SizeType.Unknown, val url: String = "", val width: Int = 0, val height: Int = 0,
    val fileSize: Long = 0, val bitRate: Long = 0, val rect: Rect = Rect(),
)

class RawImage {
    val d = LinkedHashMap<String, String>()
    var identity: JsonObject = JsonObject(emptyMap())
    val data = LinkedHashMap<String, Var>()
    var tags: List<Tag> = emptyList()
    val medias = ArrayList<RawMedia>()
    var galleryImages: JsonElement? = null
    val alternativeUrls = ArrayList<String>()
}

class ParsedPage {
    var error = ""
    var pageCount = -1
    var imageCount = -1
    var tags: List<Tag> = emptyList()
    val images = ArrayList<RawImage>()
    var urlNextPage = ""
    var urlPrevPage = ""
    var wiki = ""
}

class ParsedDetails {
    var error = ""
    var pools: List<Pool> = emptyList()
    var tags: List<Tag> = emptyList()
    var imageUrl = ""
    var createdAt: java.time.ZonedDateTime? = null
    var sources: List<String> = emptyList()
    var image: RawImage? = null
}

/** What a site gives the source functions: base URL, login state, URL fixing and tag types. */
class SiteInfo(
    val baseUrl: String,
    val loggedIn: Boolean,
    val fixUrl: (String) -> String,
    val fixMediaUrl: (String) -> String,
    val tagTypes: Map<Int, TagType>,
    val tagIds: (List<String>) -> Map<String, Int>,
)

class AuthField(
    val id: String = "", val key: String = "", val type: Type = Type.Text, val def: String = "", val constValue: String = "",
    val hashAlgo: String = "", val salt: String = "",
) {
    enum class Type { Text, Password, Const, Hash }

    fun value(setting: (String) -> String): String = when (type) {
        Type.Const -> constValue
        Type.Hash -> {
            val user = setting("auth/pseudo")
            val password = setting("auth/password")
            val siteSalt = setting("auth/salt").replace("--your-password--", "--%password%--")
            if (password.length >= 32) password else {
                var data = password
                if (salt.isNotEmpty() && (user.isNotEmpty() || password.isNotEmpty())) {
                    data = salt.replace("%salt%", siteSalt).replace("%pseudo%", user).replace("%pseudo:lower%", user.lowercase())
                        .replace("%password%", password)
                }
                if (data.isEmpty()) data else if (hashAlgo == "sha1") sha1Hex(data) else md5Hex(data)
            }
        }
        else -> setting("auth/$id").ifEmpty { def }
    }
}

data class AuthSettingField(val id: String, val def: String, val isPassword: Boolean)

class Auth(val id: String, val type: String) {
    var maxPage = 0
    var authType = ""
    var clientAuthentication = ""
    var tokenUrl = ""
    var authorizationUrl = ""
    var oauthRedirectUrl = ""
    var urlProtocol = ""
    var scopes: List<String> = emptyList()
    var passwordType = "password"
    var tokenType = "Basic"
    val fields = ArrayList<AuthField>()
    var url = ""
    var cookie = ""
    var redirectUrl = ""
    var checkHeaders: Map<String, String> = emptyMap()
    var csrfUrl = ""
    var csrfFields: List<String> = emptyList()

    fun settingFields(): List<AuthSettingField> {
        val out = ArrayList<AuthSettingField>()
        if (type == "oauth2") {
            out.add(AuthSettingField("consumerKey", "", false))
            out.add(AuthSettingField("consumerSecret", "", true))
            if (authType == "password" || authType == "password_json") {
                out.add(AuthSettingField("pseudo", "", false))
                out.add(AuthSettingField("password", "", true))
            }
            if (authType == "refresh_token") {
                out.add(AuthSettingField("accessToken", "", true))
                out.add(AuthSettingField("refreshToken", "", true))
            }
            return out
        }
        if (type == "http_basic") {
            out.add(AuthSettingField("pseudo", "", false))
            out.add(AuthSettingField(passwordType, "", true))
            return out
        }
        for (f in fields) {
            if (f.id.isEmpty() || f.type == AuthField.Type.Hash || f.type == AuthField.Type.Const) continue
            out.add(AuthSettingField(f.id, f.def, f.type == AuthField.Type.Password))
        }
        if (fields.any { it.type == AuthField.Type.Hash }) {
            if (out.none { it.id == "pseudo" }) out.add(0, AuthSettingField("pseudo", "", false))
            if (out.none { it.id == "password" }) out.add(AuthSettingField("password", "", true))
        }
        return out
    }
}

class ApiEndpoint(val api: Api, val key: String, desc: JsonObject) {
    val name: String = desc["name"].str ?: ""
    val parseErrors = desc["parseErrors"].bool
    val input: JsonObject = desc["input"].obj ?: JsonObject(emptyMap())
    val needAuth = desc["auth"].let { if (it is JsonArray) it.isNotEmpty() else it.bool }

    suspend fun url(query: JsonObject, page: Int, limit: Int, last: PageInformation, site: SiteInfo): PageUrl {
        val opts = api.options(limit, site, page)
        val r = api.call("endpoints.$key.url", listOf(query, opts, api.previousInfo(last)))
        return api.fillUrl(r, site)
    }

    suspend fun parse(source: String, status: Int, first: Int, site: SiteInfo): ParsedPage {
        val r = api.call("endpoints.$key.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        if (r.error != null) return ParsedPage().apply { error = r.error }
        return api.parseResults(r.value, first, site)
    }

    suspend fun parseAny(source: String, status: Int): JsonElement? {
        val r = api.call("endpoints.$key.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        return if (r.error != null) null else r.value
    }
}

class Api(val source: Source, desc: JsonObject) {
    val key: String = desc["key"].str ?: ""
    val name: String = key.lowercase().replaceFirstChar { it.uppercase() }
    val auth = desc["auth"].stringList()
    val maxLimit = desc["maxLimit"].int ?: 0
    val forcedLimit = desc["forcedLimit"].int ?: 0
    val forcedTokens = desc["forcedTokens"].stringList()
    val modifiers = desc["modifiers"].stringList()
    val searchParseInput = desc["searchParseInput"].bool
    val searchHandlesUrls = desc["searchUrls"].bool
    val searchGivesFiles = desc["searchFiles"].bool
    val parsePageErrors = desc["searchParseErrors"].bool
    val parseDetailsErrors = desc["detailsParseErrors"].bool
    val parseGalleryErrors = desc["galleryParseErrors"].bool
    val canSearch = desc["hasSearch"].bool
    val canLoadDetails = desc["hasDetails"].bool
    val canLoadFullDetails = canLoadDetails && desc["detailsFull"].bool
    val canLoadGallery = desc["hasGallery"].bool
    val canLoadTags = desc["hasTags"].bool
    val canLoadTagTypes = desc["hasTagTypes"].bool
    val mustLoadTagTypes = !desc["tagTypesFalse"].bool
    val canLoadCheck = desc["hasCheck"].bool
    val needAuth get() = auth.isNotEmpty()
    val endpoints: Map<String, ApiEndpoint> = desc["endpoints"].obj?.mapValues { (k, v) -> ApiEndpoint(this, k, v as JsonObject) } ?: emptyMap()

    fun endpoint(name: String) = endpoints[name]

    internal suspend fun call(what: String, args: List<JsonElement>) = JsEngine.call(source.diskName, key, what, args)

    fun fillUrl(result: io.github.theelevatedone.boorugrabber.js.JsResult, site: SiteInfo?): PageUrl {
        if (result.error != null) {
            AppLog.log(result.error, AppLog.Level.Error)
            return PageUrl(error = result.error)
        }
        val r = result.value
        var url: String
        var isPost = false
        var payload = ""
        val headers = LinkedHashMap<String, String>()
        if (r is JsonObject) {
            r["error"]?.let { if (it !is JsonNull) return PageUrl(error = it.str ?: "") }
            url = r["url"].str ?: ""
            isPost = r["method"].str == "POST"
            r["data"]?.let { data ->
                if (data !is JsonNull) {
                    if (data is JsonPrimitive && data.isString) payload = data.content
                    else {
                        payload = data.toString()
                        headers["Content-Type"] = "application/json"
                    }
                }
            }
            r["headers"].obj?.forEach { (k, v) -> headers[k] = v.str ?: "" }
        } else url = r.str ?: ""
        if (site != null && url.isNotEmpty()) url = site.fixUrl(url)
        return PageUrl("", url, headers, isPost, payload)
    }

    fun previousInfo(last: PageInformation): JsonElement {
        if (last.page <= 0) return JsonNull
        return jsonOf(
            "page" to last.page, "minIdM1" to (last.minId - 1).toString(), "minId" to last.minId.toString(),
            "maxId" to last.maxId.toString(), "maxIdP1" to (last.maxId + 1).toString(), "minDate" to last.minDate, "maxDate" to last.maxDate,
        )
    }

    fun options(limit: Int, site: SiteInfo, page: Int? = null): JsonObject {
        val m = linkedMapOf<String, Any?>("limit" to limit, "baseUrl" to site.baseUrl, "loggedIn" to site.loggedIn)
        if (page != null) m["page"] = page
        return toJson(m) as JsonObject
    }

    suspend fun pageUrl(search: String, page: Int, limit: Int, last: PageInformation, site: SiteInfo): PageUrl {
        if (!canSearch) return PageUrl(error = "This API does not support search")
        var parsed: JsonElement = JsonNull
        if (searchParseInput && search.isNotBlank()) {
            val operands = splitSkipEmpty(search)
            val ids = site.tagIds(operands)
            fun makeTag(n: String): JsonElement {
                val id = ids[n] ?: 0
                return if (id > 0) jsonOf("name" to n, "id" to id) else jsonOf("name" to n)
            }
            parsed = makeTag(operands[0])
            for (i in 1 until operands.size) parsed = jsonOf("operator" to "and", "left" to parsed, "right" to makeTag(operands[i]))
        }
        val query = jsonOf("search" to search, "parsedSearch" to parsed, "page" to page)
        return fillUrl(call("search.url", listOf(query, options(limit, site), previousInfo(last))), site)
    }

    fun makeTags(tags: JsonElement?, site: SiteInfo): List<Tag> {
        val arr = tags as? JsonArray ?: return emptyList()
        val ret = ArrayList<Tag>()
        for (t in arr) {
            if (t is JsonPrimitive) {
                ret.add(Tag(t.content))
                continue
            }
            val o = t as? JsonObject ?: continue
            val id = o["id"].int ?: 0
            val count = o["count"].int ?: 0
            val name = (o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
            var typeId = -1
            var type = ""
            val tt = o["type"]
            if (tt is JsonPrimitive && !tt.isString) typeId = tt.int ?: -1
            else if (tt != null && tt !is JsonNull) type = tt.str ?: ""
            o["typeId"].int?.let { typeId = it }
            val rel = o["related"]
            val related = if (rel is JsonArray) rel.stringList() else rel.str?.let { splitSkipEmpty(it) } ?: emptyList()
            val tagType = if (type.isNotEmpty()) TagType(Tag.getType(type)) else site.tagTypes[typeId] ?: TagType()
            ret.add(Tag(name, tagType, count, related, id))
        }
        return ret
    }

    fun makeImage(raw: JsonElement?, site: SiteInfo, index: Int, first: Int): RawImage? {
        val o = raw as? JsonObject ?: return null
        val img = RawImage()
        for ((key, v) in o) {
            if (v is JsonNull) continue
            when {
                key == "gallery_images" -> img.galleryImages = v
                key == "file_url_alternatives" -> (v as? JsonArray)?.forEach { u -> u.str?.let { img.alternativeUrls.add(it) } }
                key == "identity" -> img.identity = v as? JsonObject ?: JsonObject(emptyMap())
                key == "tags_obj" || (key == "tags" && v is JsonArray) -> img.tags = makeTags(v, site)
                key == "tokens" -> (v as? JsonObject)?.forEach { (tk, tv) ->
                    if (tv is JsonPrimitive && tv.isString) {
                        val s = tv.content
                        if (s.startsWith("date:")) {
                            val d = Dates.parse(s.substring(5))
                            if (d != null) {
                                img.data[tk] = Var.Date(d); return@forEach
                            }
                        }
                        if (s.startsWith("b64:")) {
                            img.data[tk] = Var.Str(java.util.Base64.getDecoder().decode(s.substring(4)).joinToString("") { "%02x".format(it) })
                            return@forEach
                        }
                        img.data[tk] = Var.Str(s)
                    } else img.data[tk] = Var.fromJson(tv)
                }
                key == "medias" -> (v as? JsonArray)?.forEach { m ->
                    val mo = m as? JsonObject ?: return@forEach
                    val url = mo["url"].str?.let { site.fixMediaUrl(it) } ?: ""
                    val r = mo["rect"].obj
                    img.medias.add(
                        RawMedia(
                            when (mo["type"].str) {
                                "full" -> SizeType.Full; "sample" -> SizeType.Sample; "preview" -> SizeType.Thumbnail; else -> SizeType.Unknown
                            },
                            url, mo["width"].int ?: 0, mo["height"].int ?: 0, mo["file_size"].long ?: 0, mo["bitrate"].long ?: 0,
                            if (r != null) Rect(r["x"].int ?: 0, r["y"].int ?: 0, r["width"].int ?: 0, r["height"].int ?: 0) else Rect(),
                        )
                    )
                }
                v is JsonArray -> img.d[key] = v.stringList().joinToString(if (key == "sources") "\n" else " ")
                else -> img.d[key] = v.str ?: ""
            }
        }
        if (img.d.isEmpty()) return null
        val pos = first + (img.d["position"]?.toIntOrZero() ?: index)
        img.d["position"] = (pos + 1).toString()
        img.d["ext"]?.let { if (it.startsWith(".")) img.d["ext"] = it.substring(1) }
        if (img.d["file_url"].isNullOrEmpty()) img.d["file_url"] = img.d["sample_url"].takeUnless { it.isNullOrEmpty() } ?: img.d["preview_url"] ?: ""
        if (img.d["sample_url"].isNullOrEmpty()) img.d["sample_url"] = img.d["file_url"] ?: ""
        val ext = img.d["ext"]
        if (!ext.isNullOrEmpty() && img.d["file_url"]!!.endsWith("/.$ext")) {
            AppLog.log("[$name] Image #${pos + 1} ignored. Reason: file url.", AppLog.Level.Info)
            return null
        }
        return img
    }

    fun parseResults(results: JsonElement?, first: Int, site: SiteInfo): ParsedPage {
        val ret = ParsedPage()
        val o = results as? JsonObject ?: return ret.apply { error = "Invalid result" }
        o["error"]?.let { if (it !is JsonNull) ret.error = it.str ?: "" }
        o["tags"]?.let { if (it !is JsonNull) ret.tags = makeTags(it, site) }
        (o["images"] as? JsonArray)?.forEachIndexed { i, el -> makeImage(el, site, i, first)?.let { ret.images.add(it) } }
        o["imageCount"].int?.let { ret.imageCount = it }
        o["pageCount"].int?.let { ret.pageCount = it }
        o["urlNextPage"].str?.let { ret.urlNextPage = it }
        o["urlPrevPage"].str?.let { ret.urlPrevPage = it }
        (o["wiki"] as? JsonPrimitive)?.takeIf { it.isString }?.let { ret.wiki = it.content.replace("href=\"/", "href=\"${site.baseUrl}/") }
        return ret
    }

    suspend fun parsePage(source: String, status: Int, first: Int, site: SiteInfo, url: String): ParsedPage {
        val r = call("search.parse", listOf(JsonPrimitive(source), JsonPrimitive(status), JsonPrimitive(url)))
        if (r.error != null) return ParsedPage().apply { error = r.error }
        return parseResults(r.value, first, site)
    }

    fun parseEmbeddedGallery(images: JsonElement, site: SiteInfo): ParsedPage =
        parseResults(jsonOf("images" to images, "imageCount" to (images as? JsonArray)?.size, "pageCount" to 1), 0, site)

    suspend fun galleryUrl(id: String, md5: String, identity: JsonObject, page: Int, limit: Int, site: SiteInfo): PageUrl {
        if (!canLoadGallery) return PageUrl(error = "This API does not support galleries")
        val query = jsonOf("id" to id, "md5" to md5, "identity" to identity, "page" to page)
        return fillUrl(call("gallery.url", listOf(query, options(limit, site))), site)
    }

    suspend fun parseGallery(source: String, status: Int, first: Int, site: SiteInfo): ParsedPage {
        val r = call("gallery.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        if (r.error != null) return ParsedPage().apply { error = r.error }
        return parseResults(r.value, first, site)
    }

    suspend fun tagTypesUrl(site: SiteInfo): PageUrl {
        if (!canLoadTagTypes) return PageUrl(error = "This API does not support tag type loading")
        return fillUrl(call("tagTypes.url", emptyList()), site)
    }

    suspend fun parseTagTypes(source: String, status: Int): Pair<String, List<Pair<Int, String>>> {
        val r = call("tagTypes.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        if (r.error != null) return r.error to emptyList()
        val o = r.value.obj ?: return "Invalid result" to emptyList()
        val types = (o["types"] as? JsonArray)?.mapNotNull { t -> t.obj?.let { (it["id"].int ?: 0) to (it["name"].str ?: "") } } ?: emptyList()
        return (o["error"].str ?: "") to types
    }

    suspend fun tagsUrl(page: Int, limit: Int, order: String, site: SiteInfo): PageUrl {
        if (!canLoadTags) return PageUrl(error = "This API does not support tag loading")
        return fillUrl(call("tags.url", listOf(jsonOf("page" to page, "order" to order), options(limit, site))), site)
    }

    suspend fun parseTags(source: String, status: Int, site: SiteInfo): Pair<String, List<Tag>> {
        val r = call("tags.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        if (r.error != null) return r.error to emptyList()
        val o = r.value.obj ?: return "Invalid result" to emptyList()
        return (o["error"].str ?: "") to makeTags(o["tags"], site)
    }

    suspend fun detailsUrl(id: Long, md5: String, identity: JsonObject, site: SiteInfo): PageUrl {
        if (!canLoadDetails) return PageUrl(error = "This API does not support details loading")
        val opts = jsonOf("baseUrl" to site.baseUrl, "loggedIn" to site.loggedIn)
        return fillUrl(call("details.url", listOf(JsonPrimitive(id.toString()), JsonPrimitive(md5), opts, identity)), site)
    }

    suspend fun parseDetails(source: String, status: Int, site: SiteInfo): ParsedDetails {
        val ret = ParsedDetails()
        val r = call("details.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        if (r.error != null) return ret.apply { error = r.error }
        val o = r.value.obj ?: return ret.apply { error = "Invalid result" }
        (o["error"] as? JsonPrimitive)?.takeIf { it.isString }?.let { return ret.apply { error = it.content } }
        if (canLoadFullDetails) {
            ret.image = makeImage(o, site, 0, 0)
            if (ret.image == null) ret.error = "No image returned"
            return ret
        }
        o["tags"]?.let { if (it !is JsonNull) ret.tags = makeTags(it, site) }
        o["imageUrl"].str?.let { ret.imageUrl = it }
        o["createdAt"].str?.takeIf { it.isNotEmpty() }?.let { ret.createdAt = Dates.parse(it) }
        (o["source"] as? JsonPrimitive)?.takeIf { it.isString }?.let { ret.sources = listOf(it.content) }
        (o["sources"] as? JsonArray)?.let { ret.sources = it.stringList() }
        ret.pools = (o["pools"] as? JsonArray)?.mapNotNull { p ->
            p.obj?.let { Pool(it["id"].int ?: 0, it["name"].str ?: "", 0, it["next"].int ?: 0, it["previous"].int ?: 0) }
        } ?: emptyList()
        return ret
    }

    suspend fun checkUrl(): PageUrl {
        if (!canLoadCheck) return PageUrl(error = "This API does not support checking")
        return fillUrl(call("check.url", emptyList()), null)
    }

    suspend fun parseCheck(source: String, status: Int): Boolean {
        val r = call("check.parse", listOf(JsonPrimitive(source), JsonPrimitive(status)))
        return r.error == null && r.value.bool
    }
}

/** sites/<Source>/: model.js, sites.txt, supported.txt, icon.png, per-site defaults.ini */
class Source(val diskName: String, desc: JsonObject, var sites: MutableList<String>, val supported: List<String>) {
    val name: String = desc["name"].str ?: diskName
    val tokens = desc["tokens"].stringList()
    val modifiers = desc["modifiers"].stringList()
    val apis: List<Api> = (desc["apis"] as? JsonArray)?.mapNotNull { a -> (a as? JsonObject)?.let { Api(this, it) } } ?: emptyList()
    val auths: Map<String, Auth> = LinkedHashMap<String, Auth>().also { map ->
        desc["auth"].obj?.forEach { (id, aj) ->
            val a = aj.obj ?: return@forEach
            val auth = Auth(id, a["type"].str ?: "")
            val check = a["check"].obj
            val checkType = check?.get("type").str ?: ""
            if (checkType == "max_page") auth.maxPage = check?.get("value").int ?: 0
            when (auth.type) {
                "oauth2" -> {
                    a["authType"].str?.let { auth.authType = it }
                    a["clientAuthentication"].str?.let { auth.clientAuthentication = it }
                    a["tokenUrl"].str?.let { auth.tokenUrl = it }
                    a["authorizationUrl"].str?.let { auth.authorizationUrl = it }
                    a["redirectUrl"].str?.let { auth.oauthRedirectUrl = it }
                    a["urlProtocol"].str?.let { auth.urlProtocol = it }
                    auth.scopes = a["scopes"].stringList()
                }
                "http_basic" -> {
                    a["passwordType"].str?.let { auth.passwordType = it }
                    a["tokenType"].str?.let { auth.tokenType = it }
                }
                "oauth1" -> {}
                else -> {
                    (a["fields"] as? JsonArray)?.forEach { fj ->
                        val f = fj.obj ?: return@forEach
                        val fid = (f["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
                        val key = (f["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
                        auth.fields.add(
                            when (val type = f["type"].str ?: "") {
                                "hash" -> AuthField(fid, key, AuthField.Type.Hash, hashAlgo = f["hash"].str ?: "", salt = f["salt"].str ?: "")
                                "const" -> AuthField(fid, key, AuthField.Type.Const, constValue = f["value"].str ?: "")
                                else -> AuthField(fid, key, if (type == "password") AuthField.Type.Password else AuthField.Type.Text, def = f["def"].str ?: "")
                            }
                        )
                    }
                    if (auth.type == "get" || auth.type == "post") {
                        auth.url = a["url"].str ?: ""
                        if (checkType == "cookie") auth.cookie = check?.get("key").str ?: ""
                        if (checkType == "redirect") auth.redirectUrl = check?.get("url").str ?: ""
                        check?.get("headers").obj?.let { h -> auth.checkHeaders = h.mapValues { it.value.str ?: "" } }
                        a["csrf"].obj?.let { c ->
                            auth.csrfUrl = c["url"].str ?: ""
                            auth.csrfFields = c["fields"].stringList()
                        }
                    }
                }
            }
            map[id] = auth
        }
    }

    fun api(name: String): Api? = apis.firstOrNull { it.name.equals(name, true) }
}
