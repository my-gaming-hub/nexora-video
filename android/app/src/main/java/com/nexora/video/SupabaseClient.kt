package com.nexora.video

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.content.ContentResolver
import android.content.SharedPreferences
import android.net.Uri
import java.util.UUID

object SupabaseClient {
    @Volatile private var sessionPrefs: SharedPreferences? = null
    private val refreshLock = Any()

    fun configureSessionStore(preferences: SharedPreferences) {
        sessionPrefs = preferences
    }

    // Refresh shortly before expiry so normal authenticated requests do not
    // start with an already-expired access token. SharedPreferences is updated
    // atomically because Supabase refresh tokens rotate.
    private fun sessionToken(providedToken: String): String {
        if (providedToken == PUBLISHABLE_KEY) return providedToken
        val prefs = sessionPrefs ?: return providedToken
        synchronized(refreshLock) {
            val savedAccess = prefs.getString("access_token", null)
            val current = savedAccess?.takeIf { it.isNotBlank() } ?: providedToken
            val refresh = prefs.getString("refresh_token", null)
            if (refresh.isNullOrBlank()) return current
            val expiresAt = try {
                val payload = current.split(".").getOrNull(1) ?: ""
                val decoded = android.util.Base64.decode(
                    payload.replace('-', '+').replace('_', '/').padEnd(((payload.length + 3) / 4) * 4, '='),
                    android.util.Base64.DEFAULT
                )
                JSONObject(String(decoded, Charsets.UTF_8)).optLong("exp", 0L)
            } catch (_: Exception) { 0L }
            if (expiresAt > System.currentTimeMillis() / 1000L + 90L) return current
            return try {
                val renewed = refreshSession(refresh)
                val nextAccess = renewed.accessToken ?: return current
                val nextRefresh = renewed.refreshToken ?: refresh
                val saved = prefs.edit()
                    .putString("access_token", nextAccess)
                    .putString("refresh_token", nextRefresh)
                    .commit()
                if (saved) nextAccess else current
            } catch (_: Exception) {
                current
            }
        }
    }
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

    // Exchange the rotating Supabase refresh token for a fresh access token.
    fun refreshSession(refreshToken: String): AuthResult {
        val body = JSONObject().put("refresh_token", refreshToken)
        val response = request("/auth/v1/token?grant_type=refresh_token", body)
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
        val query = "/rest/v1/nexora_video_posts?select=id,title,description,video_url,thumbnail_url,video_type,user_id,created_at,nexora_video_likes(count)&status=eq.published&visibility=eq.public&order=created_at.desc"
        return org.json.JSONArray(restRequest(query, "GET", accessToken ?: PUBLISHABLE_KEY))
    }

    // Stream media from Android's content provider; do not load the full video into RAM.
    fun uploadVideo(
        resolver: ContentResolver,
        uri: Uri,
        userId: String,
        accessToken: String,
        title: String,
        description: String,
        videoType: String = "video",
        thumbnailBytes: ByteArray? = null
    ): String {
        val activeToken = sessionToken(accessToken)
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
            setRequestProperty("Authorization", "Bearer $activeToken")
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
        var thumbnailUrl: String? = null
        if (thumbnailBytes != null && thumbnailBytes.isNotEmpty()) {
            val thumbPath = userId + "/" + UUID.randomUUID().toString() + ".jpg"
            val thumbConnection = (URL(PROJECT_URL + "/storage/v1/object/nexora-video/" + thumbPath).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 30000
                doOutput = true
                setRequestProperty("apikey", PUBLISHABLE_KEY)
                setRequestProperty("Authorization", "Bearer " + activeToken)
                setRequestProperty("Content-Type", "image/jpeg")
                setRequestProperty("x-upsert", "false")
            }
            try {
                thumbConnection.outputStream.use { it.write(thumbnailBytes) }
                val thumbStatus = thumbConnection.responseCode
                val thumbRaw = (if (thumbStatus in 200..299) thumbConnection.inputStream else thumbConnection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (thumbStatus !in 200..299) throw IllegalStateException("Thumbnail upload failed (" + thumbStatus + "): " + thumbRaw)
                thumbnailUrl = PROJECT_URL + "/storage/v1/object/public/nexora-video/" + thumbPath
            } finally { thumbConnection.disconnect() }
        }
        val post = JSONObject()
            .put("user_id", userId).put("title", title).put("description", description)
            .put("video_url", publicUrl).put("video_type", videoType)
            .put("visibility", "public").put("status", "published")
        if (!thumbnailUrl.isNullOrBlank()) post.put("thumbnail_url", thumbnailUrl)
        val postConnection = (URL("$PROJECT_URL/rest/v1/nexora_video_posts").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $activeToken")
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


    private fun restRequest(path: String, method: String, accessToken: String, body: JSONObject? = null, prefer: String? = null): String {
        val token = sessionToken(accessToken)
        val connection = (URL(PROJECT_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            if (prefer != null) setRequestProperty("Prefer", prefer)
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try { JSONObject(raw).optString("message").ifBlank { raw } } catch (_: Exception) { raw }
                throw IllegalStateException("JIKZO request failed ($status): $detail")
            }
            return raw
        } finally { connection.disconnect() }
    }

    fun searchPublicVideos(query: String, accessToken: String?): org.json.JSONArray {
        val token = accessToken ?: PUBLISHABLE_KEY
        val encoded = java.net.URLEncoder.encode("%$query%", "UTF-8")
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_posts?select=id,title,description,video_url,thumbnail_url,video_type,user_id,created_at,nexora_video_likes(count)&status=eq.published&visibility=eq.public&title=ilike.$encoded&order=created_at.desc&limit=30",
            "GET", token
        ))
    }

    fun searchCreatorProfiles(query: String, accessToken: String?): org.json.JSONArray {
        val token = accessToken ?: PUBLISHABLE_KEY
        val encoded = java.net.URLEncoder.encode("%$query%", "UTF-8")
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_profiles?select=id,username,display_name,bio&or=(username.ilike.$encoded,display_name.ilike.$encoded)&order=display_name.asc&limit=30",
            "GET", token
        ))
    }

    data class CreatorProfile(
        val id: String,
        val username: String,
        val displayName: String,
        val bio: String
    )

    fun fetchCreatorProfiles(accessToken: String?): org.json.JSONArray {
        val token = accessToken ?: PUBLISHABLE_KEY
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_profiles?select=id,username,display_name,bio,avatar_url,cover_url,is_verified&order=display_name.asc",
            "GET", token
        ))
    }

    fun fetchNotifications(userId: String, accessToken: String): org.json.JSONArray {
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_notifications?select=id,creator_id,post_id,video_title,created_at,read_at&recipient_id=eq.$userId&order=created_at.desc&limit=100",
            "GET", accessToken
        ))
    }

    fun markNotificationRead(notificationId: String, accessToken: String) {
        val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            .format(java.util.Date())
        restRequest(
            "/rest/v1/nexora_video_notifications?id=eq.$notificationId",
            "PATCH", accessToken, JSONObject().put("read_at", timestamp), "return=minimal"
        )
    }

    fun fetchFollowingCreatorIds(userId: String, accessToken: String): Set<String> {
        val rows = org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_subscriptions?select=creator_id&subscriber_id=eq.$userId",
            "GET", accessToken
        ))
        return (0 until rows.length()).map { rows.getJSONObject(it).optString("creator_id") }.toSet()
    }

    fun toggleFollow(creatorId: String, userId: String, accessToken: String, currentlyFollowing: Boolean) {
        if (currentlyFollowing) {
            restRequest(
                "/rest/v1/nexora_video_subscriptions?creator_id=eq.$creatorId&subscriber_id=eq.$userId",
                "DELETE", accessToken, prefer = "return=minimal"
            )
        } else {
            restRequest(
                "/rest/v1/nexora_video_subscriptions",
                "POST", accessToken,
                JSONObject().put("creator_id", creatorId).put("subscriber_id", userId),
                "return=minimal"
            )
        }
    }

    fun uploadCreatorImage(resolver: android.content.ContentResolver, uri: Uri, userId: String, accessToken: String, kind: String): String {
        val activeToken = sessionToken(accessToken)
        val mime = resolver.getType(uri) ?: "image/jpeg"
        require(mime in listOf("image/jpeg", "image/png", "image/webp")) { "Choose a JPG, PNG or WebP image." }
        val path = "$userId/${kind}_${UUID.randomUUID()}." + when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        val connection = (URL("$PROJECT_URL/storage/v1/object/nexora-video/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 15000; readTimeout = 60000; doOutput = true
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $activeToken")
            setRequestProperty("Content-Type", mime)
            setRequestProperty("x-upsert", "false")
        }
        try {
            val input = resolver.openInputStream(uri) ?: throw IllegalStateException("Cannot read selected image.")
            input.use { source -> connection.outputStream.use { target -> source.copyTo(target) } }
            val status = connection.responseCode
            val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IllegalStateException("Image upload failed ($status): $raw")
        } finally { connection.disconnect() }
        return "$PROJECT_URL/storage/v1/object/public/nexora-video/$path"
    }

    fun updateCreatorImages(userId: String, accessToken: String, avatarUrl: String? = null, coverUrl: String? = null) {
        val body = JSONObject()
        if (!avatarUrl.isNullOrBlank()) body.put("avatar_url", avatarUrl)
        if (!coverUrl.isNullOrBlank()) body.put("cover_url", coverUrl)
        restRequest("/rest/v1/nexora_video_profiles?id=eq.$userId", "PATCH", accessToken, body, "return=minimal")
    }

    fun updateNewCreatorIdentity(userId: String, accessToken: String, username: String, displayName: String) {
        val body = JSONObject()
            .put("username", username)
            .put("display_name", displayName)
        restRequest(
            "/rest/v1/nexora_video_profiles?id=eq.$userId",
            "PATCH", accessToken, body, "return=minimal"
        )
    }

    fun updateCreatorProfile(userId: String, accessToken: String, username: String, displayName: String, bio: String) {
        val body = JSONObject().put("username", username).put("display_name", displayName).put("bio", bio)
        restRequest(
            "/rest/v1/nexora_video_profiles?id=eq.$userId",
            "PATCH", accessToken, body, "return=minimal"
        )
    }

    fun fetchCreatorVideos(creatorId: String, accessToken: String?): org.json.JSONArray {
        val token = accessToken ?: PUBLISHABLE_KEY
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_posts?select=id,title,description,video_url,thumbnail_url,video_type,user_id,created_at,nexora_video_likes(count)&user_id=eq.$creatorId&status=eq.published&visibility=eq.public&order=created_at.desc",
            "GET", token
        ))
    }

    fun fetchVideosFromCreators(creatorIds: Set<String>, accessToken: String): org.json.JSONArray {
        if (creatorIds.isEmpty()) return org.json.JSONArray()
        val ids = creatorIds.joinToString(",")
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_posts?select=id,title,description,video_url,thumbnail_url,video_type,user_id,created_at,nexora_video_likes(count)&user_id=in.($ids)&status=eq.published&visibility=eq.public&order=created_at.desc",
            "GET", accessToken
        ))
    }

    fun fetchFollowerCounts(accessToken: String?): Map<String, Int> {
        val token = accessToken ?: PUBLISHABLE_KEY
        val rows = org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_subscriptions?select=creator_id",
            "GET", token
        ))
        val counts = mutableMapOf<String, Int>()
        for (i in 0 until rows.length()) {
            val id = rows.getJSONObject(i).optString("creator_id")
            counts[id] = (counts[id] ?: 0) + 1
        }
        return counts
    }

    fun fetchLikedPostIds(userId: String, accessToken: String): Set<String> {
        val rows = org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_likes?select=post_id&user_id=eq.$userId",
            "GET", accessToken
        ))
        return (0 until rows.length()).map { rows.getJSONObject(it).optString("post_id") }.toSet()
    }

    fun toggleLike(postId: String, userId: String, accessToken: String, currentlyLiked: Boolean) {
        if (currentlyLiked) {
            restRequest(
                "/rest/v1/nexora_video_likes?post_id=eq.$postId&user_id=eq.$userId",
                "DELETE", accessToken, prefer = "return=minimal"
            )
        } else {
            restRequest(
                "/rest/v1/nexora_video_likes",
                "POST", accessToken,
                JSONObject().put("post_id", postId).put("user_id", userId),
                "return=minimal"
            )
        }
    }

    fun hasApplaudedVideo(postId: String, userId: String, accessToken: String): Boolean {
        val rows = org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_applause?select=id&post_id=eq.$postId&user_id=eq.$userId",
            "GET", accessToken
        ))
        return rows.length() > 0
    }

    fun applaudVideo(postId: String, creatorId: String, userId: String, accessToken: String) {
        restRequest(
            "/rest/v1/nexora_video_applause",
            "POST", accessToken,
            JSONObject().put("post_id", postId).put("creator_id", creatorId).put("user_id", userId),
            "return=minimal"
        )
    }

    fun fetchMyCreatorEligibility(accessToken: String): JSONObject {
        val rows = org.json.JSONArray(restRequest(
            "/rest/v1/rpc/nexora_video_my_creator_eligibility",
            "POST", accessToken, JSONObject()
        ))
        return if (rows.length() > 0) rows.getJSONObject(0) else JSONObject()
    }

    fun applyForCreatorMonetization(accessToken: String): String {
        return restRequest(
            "/rest/v1/rpc/nexora_video_apply_for_creator_monetization",
            "POST", accessToken, JSONObject()
        ).trim().removeSurrounding("\"")
    }

    fun isMonetizationAdmin(accessToken: String): Boolean {
        return restRequest(
            "/rest/v1/rpc/nexora_video_is_monetization_admin",
            "POST", accessToken, JSONObject()
        ).trim().equals("true", true)
    }

    fun fetchPendingCreatorApplications(accessToken: String): org.json.JSONArray {
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_creator_monetization_applications?select=id,creator_id,qualification_route,submitted_at,status&status=eq.pending&order=submitted_at.asc",
            "GET", accessToken
        ))
    }

    fun reviewCreatorApplication(applicationId: String, decision: String, note: String, accessToken: String) {
        restRequest(
            "/rest/v1/rpc/nexora_video_review_creator_application",
            "POST", accessToken,
            JSONObject()
                .put("p_application_id", applicationId)
                .put("p_decision", decision)
                .put("p_admin_note", note)
        )
    }

    fun fetchMyCreatorApplication(accessToken: String): JSONObject? {
        val rows = org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_creator_monetization_applications?select=id,status,qualification_route,submitted_at,reviewed_at,admin_note&order=submitted_at.desc&limit=1",
            "GET", accessToken
        ))
        return if (rows.length() > 0) rows.getJSONObject(0) else null
    }

    fun fetchComments(postId: String, accessToken: String): org.json.JSONArray {
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_comments?select=id,user_id,body,created_at&post_id=eq.$postId&order=created_at.asc",
            "GET", accessToken
        ))
    }

    fun addComment(postId: String, userId: String, accessToken: String, body: String) {
        restRequest(
            "/rest/v1/nexora_video_comments",
            "POST", accessToken,
            JSONObject().put("post_id", postId).put("user_id", userId).put("body", body),
            "return=minimal"
        )
    }

    fun fetchCommentProfiles(userIds: Set<String>, accessToken: String): org.json.JSONArray {
        if (userIds.isEmpty()) return org.json.JSONArray()
        val ids = userIds.joinToString(",")
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_profiles?select=id,username,display_name,avatar_url,is_verified&id=in.($ids)",
            "GET", accessToken
        ))
    }

    fun updateComment(commentId: String, accessToken: String, body: String) {
        restRequest(
            "/rest/v1/nexora_video_comments?id=eq.$commentId",
            "PATCH", accessToken, JSONObject().put("body", body).put("updated_at", java.time.Instant.now().toString()),
            "return=minimal"
        )
    }

    fun deleteComment(commentId: String, accessToken: String) {
        restRequest("/rest/v1/nexora_video_comments?id=eq.$commentId", "DELETE", accessToken, prefer = "return=minimal")
    }


    fun fetchCommunityPosts(creatorId: String, accessToken: String?): org.json.JSONArray {
        val token = accessToken ?: PUBLISHABLE_KEY
        return org.json.JSONArray(restRequest(
            "/rest/v1/nexora_video_community_posts?select=id,creator_id,body,image_url,created_at&creator_id=eq.$creatorId&order=created_at.desc",
            "GET", token
        ))
    }

    fun addCommunityPost(creatorId: String, accessToken: String, body: String) {
        require(body.trim().isNotEmpty()) { "Write something before posting." }
        require(body.length <= 5000) { "Community posts must be 5,000 characters or less." }
        restRequest(
            "/rest/v1/nexora_video_community_posts",
            "POST", accessToken,
            JSONObject().put("creator_id", creatorId).put("body", body.trim()),
            "return=minimal"
        )
    }

    fun recordVideoView(postId: String, userId: String?, accessToken: String?) {
        val token = accessToken ?: PUBLISHABLE_KEY
        val body = JSONObject().put("post_id", postId)
        if (!userId.isNullOrBlank()) body.put("viewer_id", userId)
        restRequest("/rest/v1/nexora_video_views", "POST", token, body, "return=minimal")
    }

    fun fetchCreatorViewCount(creatorId: String, accessToken: String): Int {
        val posts = fetchCreatorVideos(creatorId, accessToken)
        var total = 0
        for (i in 0 until posts.length()) {
            val postId = posts.getJSONObject(i).optString("id")
            val views = org.json.JSONArray(restRequest(
                "/rest/v1/nexora_video_views?select=id&post_id=eq.$postId",
                "GET", accessToken
            ))
            total += views.length()
        }
        return total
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
