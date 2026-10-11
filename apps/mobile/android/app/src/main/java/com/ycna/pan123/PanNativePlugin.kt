package com.ycna.pan123

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

@CapacitorPlugin(name = "PanNative")
class PanNativePlugin : Plugin() {
    private lateinit var tokenStore: TokenStore
    private lateinit var api: PanApi
    private lateinit var downloadManager: DownloadManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun load() {
        tokenStore = TokenStore(context)
        api = PanApi(tokenStore)
        downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    }

    override fun handleOnDestroy() {
        scope.cancel()
    }

    @PluginMethod
    fun login(call: PluginCall) {
        val passport = call.getString("passport")?.trim().orEmpty()
        val password = call.getString("password").orEmpty()
        if (passport.isBlank() || password.isBlank()) {
            call.reject("请输入账号和密码")
            return
        }
        runAsync(call) { authStatus(api.login(passport, password)) }
    }

    @PluginMethod
    fun loginWithToken(call: PluginCall) {
        val token = call.getString("token")?.trim().orEmpty()
        if (token.isBlank()) {
            call.reject("请输入 Token")
            return
        }
        if (!tokenStore.isValidToken(token)) {
            call.reject("Token 已过期，请重新获取")
            return
        }
        tokenStore.token = token
        runAsync(call) {
            try {
                authStatus(api.getUserProfile())
            } catch (error: Exception) {
                tokenStore.token = null
                throw error
            }
        }
    }

    @PluginMethod
    fun qrStart(call: PluginCall) {
        runAsync(call) {
            val session = api.generateQr()
            JSObject()
                .put("uniID", session.uniID)
                .put("qrUrl", session.qrUrl)
        }
    }

    @PluginMethod
    fun qrPoll(call: PluginCall) {
        val uniID = call.getString("uniID")?.trim().orEmpty()
        if (uniID.isBlank()) {
            call.reject("缺少二维码会话")
            return
        }
        runAsync(call) {
            val result = api.pollQr(uniID)
            val payload = JSObject()
                .put("status", result.status)
                .put("authenticated", result.status == "success")
            result.message?.let { payload.put("message", it) }
            result.profile?.let { profile ->
                payload
                    .put("account", profile.account)
                    .put("nickname", profile.nickname)
                    .put("avatar", profile.avatar)
            }
            payload
        }
    }

    @PluginMethod
    fun getAuthStatus(call: PluginCall) {
        runAsync(call) {
            if (!api.hasValidToken()) {
                api.logout()
                return@runAsync authStatus(null)
            }
            val stored = api.storedProfile()
            if (stored != null && stored.account.isNotBlank()) {
                authStatus(stored)
            } else {
                authStatus(api.getUserProfile())
            }
        }
    }

    @PluginMethod
    fun logout(call: PluginCall) {
        api.logout()
        call.resolve(authStatus(null))
    }

    @PluginMethod
    fun listFiles(call: PluginCall) {
        val parentId = call.getString("parentId")?.toLongOrNull() ?: 0L
        runAsync(call) {
            JSObject().put("files", filesToJs(api.listFiles(parentId)))
        }
    }

    @PluginMethod
    fun searchFiles(call: PluginCall) {
        val keyword = call.getString("keyword")?.trim().orEmpty()
        if (keyword.isBlank()) {
            call.resolve(JSObject().put("files", JSArray()))
            return
        }
        runAsync(call) {
            JSObject().put("files", filesToJs(api.searchFiles(keyword)))
        }
    }

    @PluginMethod
    fun getUsage(call: PluginCall) {
        runAsync(call) {
            val profile = api.getUserProfile()
            JSObject()
                .put("used", profile.used)
                .put("permanent", profile.permanent)
                .put("temp", profile.temp)
        }
    }

    @PluginMethod
    fun downloadFile(call: PluginCall) {
        val fileId = call.getString("fileId")?.toLongOrNull()
        val requestedName = call.getString("name")?.trim().orEmpty()
        if (fileId == null || fileId <= 0L) {
            call.reject("缺少文件 ID")
            return
        }

        scope.launch {
            try {
                val source = api.getDownloadSource(fileId)
                val name = uniqueName(sanitizeName(requestedName.ifBlank { source.name }))
                val request = DownloadManager.Request(Uri.parse(source.url))
                    .setTitle(name)
                    .setDescription("123Pan 下载")
                    .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    )
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(false)
                val downloadId = downloadManager.enqueue(request)
                pollDownload(call, downloadId, fileId, name)
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    call.reject(error.message ?: "下载失败")
                }
            }
        }
    }

    @PluginMethod
    fun playVideo(call: PluginCall) {
        val fileId = call.getString("fileId")?.toLongOrNull()
        val name = call.getString("name")?.trim().orEmpty()
        if (fileId == null || fileId <= 0L) {
            call.reject("缺少文件 ID")
            return
        }

        scope.launch {
            try {
                val source = api.getDownloadSource(fileId)
                withContext(Dispatchers.Main) {
                    val intent = Intent(context, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_URL, source.url)
                        .putExtra(
                            PlayerActivity.EXTRA_TITLE,
                            name.ifBlank { source.name }
                        )
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    call.resolve(JSObject().put("mode", "stream"))
                }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    call.reject(error.message ?: "无法播放该视频")
                }
            }
        }
    }

    private fun runAsync(call: PluginCall, block: suspend () -> JSObject) {
        scope.launch {
            try {
                val result = block()
                withContext(Dispatchers.Main) { call.resolve(result) }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    call.reject(error.message ?: "操作失败")
                }
            }
        }
    }

    private suspend fun pollDownload(
        call: PluginCall,
        downloadId: Long,
        fileId: Long,
        name: String
    ) {
        while (true) {
            delay(500)
            val query = DownloadManager.Query().setFilterById(downloadId)
            downloadManager.query(query).use { cursor ->
                if (!cursor.moveToFirst()) {
                    withContext(Dispatchers.Main) { call.reject("下载任务不存在") }
                    return
                }
                val status = cursor.getInt(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                )
                val received = cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                )
                val total = cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                )

                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val uri = cursor.getString(
                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
                        ).orEmpty()
                        val size = if (total > 0L) total else received
                        notifyDownload(fileId, name, size, size, "completed", null)
                        withContext(Dispatchers.Main) {
                            call.resolve(
                                JSObject()
                                    .put("id", fileId.toString())
                                    .put("downloadId", downloadId.toString())
                                    .put("name", name)
                                    .put("path", uri)
                                    .put("size", size)
                            )
                        }
                        return
                    }

                    DownloadManager.STATUS_FAILED -> {
                        val reason = cursor.getInt(
                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                        )
                        val message = downloadErrorMessage(reason)
                        notifyDownload(fileId, name, received, total, "failed", message)
                        withContext(Dispatchers.Main) { call.reject(message) }
                        return
                    }

                    else -> notifyDownload(
                        fileId,
                        name,
                        received,
                        total,
                        "downloading",
                        null
                    )
                }
            }
        }
    }

    private suspend fun notifyDownload(
        id: Long,
        name: String,
        received: Long,
        total: Long,
        status: String,
        error: String?
    ) {
        val payload = JSObject()
            .put("id", id.toString())
            .put("name", name)
            .put("received", received)
            .put("total", total)
            .put("status", status)
        if (error != null) payload.put("error", error)
        withContext(Dispatchers.Main) { notifyListeners("downloadProgress", payload) }
    }

    private fun authStatus(profile: UserProfile?): JSObject {
        val result = JSObject().put("authenticated", profile != null)
        if (profile != null) {
            result
                .put("account", profile.account)
                .put("nickname", profile.nickname)
                .put("avatar", profile.avatar)
        }
        return result
    }

    private fun filesToJs(files: List<ApiFile>): JSArray {
        val array = JSArray()
        files.forEach { file ->
            array.put(
                JSObject()
                    .put("id", file.id.toString())
                    .put("name", file.name)
                    .put("type", file.type)
                    .put(
                        "parentId",
                        if (file.parentId == 0L) JSONObject.NULL else file.parentId.toString()
                    )
                    .put("size", file.size)
                    .put("updatedAt", file.updatedAt)
            )
        }
        return array
    }

    private fun sanitizeName(name: String): String {
        val cleaned = name
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_")
            .trim()
            .trimEnd('.', ' ')
        return cleaned.ifBlank { "download" }.take(120)
    }

    private fun uniqueName(name: String): String {
        return runCatching {
            val directory =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val extension = if (dot > 0) name.substring(dot) else ""
            var candidate = name
            var index = 1
            while (File(directory, candidate).exists()) {
                candidate = "$base($index)$extension"
                index++
            }
            candidate
        }.getOrDefault(name)
    }

    private fun downloadErrorMessage(reason: Int): String {
        return when (reason) {
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "下载失败：目标文件已存在"
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "下载失败：存储空间不足"
            DownloadManager.ERROR_FILE_ERROR -> "下载失败：文件写入错误"
            DownloadManager.ERROR_HTTP_DATA_ERROR -> "下载失败：网络数据错误"
            DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "下载失败：重定向过多"
            DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "下载失败：服务器返回异常状态"
            DownloadManager.ERROR_CANNOT_RESUME -> "下载失败：无法续传"
            DownloadManager.ERROR_UNKNOWN -> "下载失败：未知错误"
            else -> "下载失败（$reason）"
        }
    }
}
