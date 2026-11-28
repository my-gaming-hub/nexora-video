package com.nexora.video

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.content.ContentResolver
import android.net.Uri
import java.util.UUID

object SupabaseClient {
    private const val PROJECT_URL = "https://cvkepmpmosmsedlaurvi.supabase.co"
    // Supabase publishable key: intended for use in client applications.
    private const val PUBLISHABLE_KEY = "sb_publishable_YZL33gEMxh-tZfeca7Ph8w_rFT_ifrs"

    data class AuthResult(
        val accessToken: String?,
        val refreshToken: String?,
        val userId: String?,
        val email: String?,
        val needsEmailConfirmation: Boolean
    )

    fun signIn(email: String, password: String): AuthResult {
        val body = JSONObject().put("email", email).put("password", password)
        val response = request("/auth/v1/token?grant_type=password", body)
        return parseAuth(response)
    }

    fun signUp(email: String, password: String): AuthResult {
        val body = JSONObject().put("email", email).put("password", password)
        val response = request("/auth/v1/signup", body)
        return parseAuth(response)
    }

    private fun request(path: String, body: JSONObject): JSONObject {
        val connection = (URL(PROJECT_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $PUBLISHABLE_KEY")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = if (raw.isBlank()) JSONObject() else JSONObject(raw)
            if (status !in 200..299) {
                val message = json.optString("msg").ifBlank {
                    json.optString("message").ifBlank {
                        json.optJSONObject("error")?.optString("message") ?: "Request failed ($status)"
                    }
                }
                throw IllegalStateException(message)
            }
            return json
        } finally {
            connection.disconnect()
        }
    }


    fun fetchPublicVideos(accessToken: String?): org.json.JSONArray {
        val query = "/rest/v1/nexora_video_posts?select=id,title,description,video_url,user_id,created_at&status=eq.published&visibility=eq.public&order=created_at.desc"
        val connection = (URL(PROJECT_URL + query).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer ${accessToken ?: PUBLISHABLE_KEY}")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try { JSONObject(raw).optString("message").ifBlank { raw } } catch (_: Exception) { raw }
                throw IllegalStateException("Video feed request failed ($status): $detail")
            }
            return org.json.JSONArray(raw)
        } finally {
            connection.disconnect()
        }
    }

    // Stream media from Android's content provider; do not load the full video into RAM.
    fun uploadVideo(
        resolver: ContentResolver,
        uri: Uri,
        userId: String,
        accessToken: String,
        title: String,
        description: String
    ): String {
        val mime = resolver.getType(uri) ?: "video/mp4"
        if (mime !in listOf("video/mp4", "video/webm", "video/quicktime")) {
            throw IllegalArgumentException("Unsupported video format ($mime). Choose MP4, WebM or MOV.")
        }
        val size = try { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } } catch (_: Exception) { null } ?: -1L
        val maxBytes = 50L * 1024L * 1024L
        if (size > maxBytes) throw IllegalArgumentException("This video is larger than 50 MB. Choose a smaller clip.")
        val extension = when (mime) {
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            else -> "mp4"
        }
        val objectPath = "$userId/${UUID.randomUUID()}.$extension"
        val connection = (URL("$PROJECT_URL/storage/v1/object/nexora-video/$objectPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 120000
            doOutput = true
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", mime)
            setRequestProperty("x-upsert", "false")
        }
        try {
            val input = resolver.openInputStream(uri) ?: throw IllegalStateException("Android could not open the selected video.")
            var total = 0L
            input.use { source ->
                connection.outputStream.use { target ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IllegalArgumentException("This video is larger than 50 MB. Choose a smaller clip.")
                        target.write(buffer, 0, count)
                    }
                }
            }
            val status = connection.responseCode
            val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try { JSONObject(raw).optString("message").ifBlank { raw } } catch (_: Exception) { raw }
                throw IllegalStateException("Storage upload failed ($status): $detail")
            }
        } finally { connection.disconnect() }

        val publicUrl = "$PROJECT_URL/storage/v1/object/public/nexora-video/$objectPath"
        val post = JSONObject()
            .put("user_id", userId).put("title", title).put("description", description)
            .put("video_url", publicUrl).put("visibility", "public").put("status", "published")
        val postConnection = (URL("$PROJECT_URL/rest/v1/nexora_video_posts").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "return=minimal")
        }
        try {
            postConnection.outputStream.use { it.write(post.toString().toByteArray(Charsets.UTF_8)) }
            val status = postConnection.responseCode
            val raw = (if (status in 200..299) postConnection.inputStream else postConnection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try { JSONObject(raw).optString("message").ifBlank { raw } } catch (_: Exception) { raw }
                throw IllegalStateException("Video uploaded, but publishing failed ($status): $detail")
            }
        } finally { postConnection.disconnect() }
        return publicUrl
    }

    private fun parseAuth(json: JSONObject): AuthResult {
        val user = json.optJSONObject("user") ?: json
        val access = json.optString("access_token").takeIf { it.isNotBlank() }
        return AuthResult(
            accessToken = access,
            refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() },
            userId = user.optString("id").takeIf { it.isNotBlank() },
            email = user.optString("email").takeIf { it.isNotBlank() },
            needsEmailConfirmation = access == null
        )
    }
}
