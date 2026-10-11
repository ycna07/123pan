package com.ycna.pan123

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class UserProfile(
    val account: String,
    val nickname: String,
    val avatar: String,
    val used: Long,
    val permanent: Long,
    val temp: Long
)

data class ApiFile(
    val id: Long,
    val name: String,
    val type: String,
    val parentId: Long,
    val size: Long,
    val category: Int,
    val updatedAt: String
)

data class DownloadSource(
    val url: String,
    val name: String,
    val size: Long
)

data class QrSession(
    val uniID: String,
    val qrUrl: String
)

data class QrPoll(
    val status: String,
    val message: String? = null,
    val profile: UserProfile? = null
)

/**
 * 123Pan 普通用户 API 的最小 Kotlin 客户端。
 * 只覆盖当前 Android 端需要的能力，避免把 Node SDK 带进 WebView。
 */
class PanApi(private val tokenStore: TokenStore) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun login(passport: String, password: String): UserProfile {
        val payload = JSONObject()
            .put("passport", passport)
            .put("password", password)
            .put("remember", true)
        val response = execute(
            method = "POST",
            url = "$LOGIN_BASE/user/sign_in",
            body = payload,
            authenticated = false
        )
        val data = dataOf(response)
        val token = data.optString("token").ifBlank { data.optString("accessToken") }
        if (token.isBlank()) throw IOException("登录响应中没有有效 token")
        tokenStore.token = token

        val profile = try {
            getUserProfile()
        } catch (_: Exception) {
            UserProfile(passport, passport, "", 0L, 0L, 0L)
        }
        saveProfile(profile)
        return profile
    }

    fun generateQr(): QrSession {
        val data = dataOf(
            execute("GET", "$LOGIN_BASE/user/qr-code/generate", authenticated = false)
        )
        val uniID = data.optString("uniID")
        val url = data.optString("url")
        if (uniID.isBlank() || url.isBlank()) throw IOException("生成二维码失败")
        val qrUrl = "$url?env=production&uniID=$uniID&source=123pan&type=login"
        return QrSession(uniID, qrUrl)
    }

    fun pollQr(uniID: String): QrPoll {
        if (uniID.isBlank()) throw IOException("二维码会话为空")
        val response = execute(
            "GET",
            buildLoginUrl("/user/qr-code/result", mapOf("uniID" to uniID)),
            authenticated = false
        )
        val data = response.optJSONObject("data")
        if (response.optInt("code", -1) == 200) {
            val token = data?.optString("token").orEmpty()
            if (token.isNotBlank()) {
                tokenStore.token = token
                val profile = try {
                    getUserProfile()
                } catch (_: Exception) {
                    null
                }
                return QrPoll("success", null, profile)
            }
        }
        return when (data?.optInt("loginStatus", -1) ?: -1) {
            0 -> QrPoll("waiting")
            1 -> QrPoll("scanned")
            3 -> QrPoll("logging")
            2 -> QrPoll("cancelled", response.optString("message").ifBlank { "二维码已被取消" })
            4 -> QrPoll("expired", response.optString("message").ifBlank { "二维码已失效" })
            else -> throw IOException(
                response.optString("message").ifBlank { "查询扫码结果失败" }
            )
        }
    }

    fun getUserProfile(): UserProfile {
        val data = dataOf(execute("GET", "$API_BASE/api/user/info"))
        val account = data.optString("Passport").ifBlank { data.optString("Mail") }
        val profile = UserProfile(
            account = account,
            nickname = data.optString("Nickname"),
            avatar = data.optString("HeadImage"),
            used = data.optLong("SpaceUsed", 0L),
            permanent = data.optLong("SpacePermanent", 0L),
            temp = data.optLong("SpaceTemp", 0L)
        )
        saveProfile(profile)
        return profile
    }

    fun listFiles(parentId: Long): List<ApiFile> {
        val result = mutableListOf<ApiFile>()
        var next: Long? = null
        var page = 0
        while (page < 10) {
            val params = linkedMapOf(
                "driveId" to "0",
                "limit" to "100",
                "orderBy" to "fileId",
                "orderDirection" to "asc",
                "Page" to "1",
                "parentFileId" to parentId.toString(),
                "trashed" to "false",
                "event" to "homeListFile",
                "OnlyLookAbnormalFile" to "0"
            )
            next?.let { params["Next"] = it.toString() }
            val data = dataOf(execute("GET", buildUrl("/api/file/list/new", params)))
            appendFiles(data.optJSONArray("InfoList"), result)
            val nextValue = readNext(data)
            if (nextValue <= 0L || nextValue == next) break
            next = nextValue
            page++
        }
        return result
    }

    fun searchFiles(keyword: String): List<ApiFile> {
        val params = linkedMapOf(
            "driveId" to "0",
            "limit" to "100",
            "next" to "0",
            "orderDirection" to "desc",
            "parentFileId" to "0",
            "trashed" to "false",
            "SearchData" to keyword,
            "Page" to "1",
            "OnlyLookAbnormalFile" to "0",
            "event" to "homeListFile",
            "operateType" to "2"
        )
        val data = dataOf(execute("GET", buildUrl("/api/file/list/new", params)))
        val result = mutableListOf<ApiFile>()
        appendFiles(data.optJSONArray("InfoList"), result)
        return result
    }

    fun getDownloadSource(fileId: Long): DownloadSource {
        val infoPayload = JSONObject().put(
            "fileIdList",
            JSONArray().put(JSONObject().put("FileId", fileId))
        )
        val infoData = dataOf(execute("POST", "$API_BASE/api/file/info", infoPayload))
        val infoList = infoData.optJSONArray("infoList")
            ?: infoData.optJSONArray("InfoList")
            ?: JSONArray()
        if (infoList.length() == 0) throw IOException("未找到文件")
        val file = infoList.optJSONObject(0) ?: throw IOException("未找到文件")

        val name = file.optString("FileName")
        val size = file.optLong("Size", 0L)
        val payload = JSONObject()
            .put("Etag", file.optString("Etag"))
            .put("S3KeyFlag", file.optString("S3KeyFlag"))
            .put("FileName", name)
            .put("FileID", file.optLong("FileId", fileId))
            .put("Size", size)
            .put("Type", 0)
            .put("driveId", 0)
        val data = dataOf(
            execute(
                method = "POST",
                url = "$API_BASE/api/file/download_info",
                body = payload,
                platform = "android"
            )
        )
        val url = data.optString("DownloadUrl").ifBlank { data.optString("downloadUrl") }
        if (url.isBlank()) throw IOException("下载信息中没有有效地址")
        return DownloadSource(url, name.ifBlank { fileId.toString() }, size)
    }

    fun logout() {
        tokenStore.clear()
    }

    fun hasValidToken(): Boolean = tokenStore.isValidToken(tokenStore.token)

    fun storedProfile(): UserProfile? {
        val account = tokenStore.account ?: return null
        return UserProfile(
            account = account,
            nickname = tokenStore.nickname ?: "",
            avatar = tokenStore.avatar ?: "",
            used = 0L,
            permanent = 0L,
            temp = 0L
        )
    }

    private fun saveProfile(profile: UserProfile) {
        tokenStore.account = profile.account
        tokenStore.nickname = profile.nickname
        tokenStore.avatar = profile.avatar
    }

    private fun buildUrl(path: String, params: Map<String, String>): String {
        val builder = "$API_BASE$path".toHttpUrl().newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    private fun buildLoginUrl(path: String, params: Map<String, String>): String {
        val builder = "$LOGIN_BASE$path".toHttpUrl().newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    private fun execute(
        method: String,
        url: String,
        body: JSONObject? = null,
        authenticated: Boolean = true,
        platform: String = "web"
    ): JSONObject {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("User-Agent", USER_AGENT)
            .header("platform", platform)
            .header("app-version", "3")

        if (authenticated) {
            val token = tokenStore.token
            if (token.isNullOrBlank()) throw IOException("未登录或登录已过期，请重新登录")
            builder.header("Authorization", "Bearer $token")
        }

        if (method == "GET") {
            builder.get()
        } else {
            val payload = (body ?: JSONObject()).toString()
            builder.method(method, payload.toRequestBody(JSON_MEDIA))
        }

        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    JSONObject(text).optString("message")
                }.getOrDefault("")
                throw IOException(message.ifBlank { "HTTP ${response.code}" })
            }
            if (text.isBlank()) throw IOException("服务器返回空响应")
            return runCatching { JSONObject(text) }.getOrElse {
                throw IOException("服务器返回了无法解析的数据")
            }
        }
    }

    private fun dataOf(response: JSONObject): JSONObject {
        val code = response.optInt("code", -1)
        if (code != 0 && code != 200) {
            val message = response.optString("message")
            throw IOException(message.ifBlank { "请求失败（code=$code）" })
        }
        return response.optJSONObject("data") ?: JSONObject()
    }

    private fun appendFiles(array: JSONArray?, target: MutableList<ApiFile>) {
        if (array == null) return
        for (index in 0 until array.length()) {
            val raw = array.optJSONObject(index) ?: continue
            parseFile(raw)?.let(target::add)
        }
    }

    private fun parseFile(raw: JSONObject): ApiFile? {
        val trashed = raw.optBoolean("Trashed", false) || raw.optInt("Trashed", 0) == 1
        if (trashed) return null

        val id = raw.optLong("FileId", raw.optLong("FileID", 0L))
        val name = raw.optString("FileName")
        if (id <= 0L || name.isBlank()) return null

        val rawType = raw.optInt("Type", 0)
        val category = raw.optInt("Category", 0)
        val type = when {
            rawType == 1 -> "folder"
            category == 1 -> "audio"
            category == 2 -> "video"
            category == 3 -> "image"
            else -> classifyByExtension(name)
        }
        return ApiFile(
            id = id,
            name = name,
            type = type,
            parentId = raw.optLong("ParentFileId", 0L),
            size = raw.optLong("Size", 0L),
            category = category,
            updatedAt = normalizeTime(raw.opt("UpdateAt") ?: raw.opt("CreateAt"))
        )
    }

    private fun readNext(data: JSONObject): Long {
        val raw = data.opt("Next") ?: return -1L
        return when (raw) {
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull() ?: -1L
            else -> -1L
        }
    }

    private fun normalizeTime(value: Any?): String {
        return when (value) {
            null -> ""
            is String -> value
            is Number -> {
                val epoch = value.toLong()
                val millis = if (epoch < 10_000_000_000L) epoch * 1000L else epoch
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(millis))
            }
            else -> value.toString()
        }
    }

    private fun classifyByExtension(name: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (extension) {
            in VIDEO_EXTENSIONS -> "video"
            in AUDIO_EXTENSIONS -> "audio"
            in IMAGE_EXTENSIONS -> "image"
            in ARCHIVE_EXTENSIONS -> "archive"
            in DOC_EXTENSIONS -> "doc"
            else -> "other"
        }
    }

    private companion object {
        const val API_BASE = "https://www.123pan.cn/b"
        const val LOGIN_BASE = "https://login.123pan.com/api"
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "m4v", "ts")
        val AUDIO_EXTENSIONS = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "ape")
        val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "ico")
        val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
        val DOC_EXTENSIONS = setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "md", "txt", "csv", "epub", "rtf"
        )
    }
}
