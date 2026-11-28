package com.nexora.video

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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
