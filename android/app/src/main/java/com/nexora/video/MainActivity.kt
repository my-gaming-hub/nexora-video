package com.nexora.video

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.ByteArrayOutputStream
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.RadioGroup
import android.widget.RadioButton
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.CookieManager
import android.webkit.WebViewClient
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2

data class VideoPost(
    val title: String,
    val creator: String,
    val description: String,
    val videoUrl: String,
    val likes: String,
    val postId: String? = null,
    val likeCount: Int = 0,
    val creatorId: String? = null,
    val thumbnailUrl: String? = null,
    val videoType: String = "video",
    val createdAt: String = ""
)

class MainActivity : Activity() {
    private val background = Color.rgb(7, 10, 20)
    private val blue = Color.rgb(48, 132, 255)
    private lateinit var player: ExoPlayer
    private lateinit var pager: ViewPager2
    private lateinit var videoAdapter: VideoAdapter
    private var likedPostIds = mutableSetOf<String>()
    private var currentMode = "For You"
    private var homeSort = "All"
    private var watchingVideo = false
    private var isHomeFeed = true
    private var preShortsVideos: List<VideoPost>? = null
    private var preSearchVideos: List<VideoPost>? = null
    private var preSearchLikedPostIds: Set<String>? = null
    private var resumePlaybackOnForeground = false
    private val prefs by lazy { getSharedPreferences("nexora_video_settings", MODE_PRIVATE) }
    private val authPrefs by lazy { getSharedPreferences("nexora_video_auth", MODE_PRIVATE) }
    private var autoplay = true
    private var loopVideo = false
    private var dataSaver = false
    private val posterCache = linkedMapOf<String, Bitmap>()

    // Only creator-uploaded, published JIKZO posts belong in the feed.
    // No demo clips or external sample videos are bundled.
    private var videos: List<VideoPost> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = background
        window.navigationBarColor = background
        val quickStartLoadControl = DefaultLoadControl.Builder()
            // Keep startup thresholds low for mobile data while allowing a useful
            // forward buffer so the next moments don't immediately stall.
            .setBufferDurationsMs(1000, 30000, 350, 800)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        player = ExoPlayer.Builder(this)
            .setLoadControl(quickStartLoadControl)
            .build()
        autoplay = prefs.getBoolean("autoplay", true)
        loopVideo = prefs.getBoolean("loop_video", false)
        dataSaver = prefs.getBoolean("data_saver", false)
        applyPlaybackPreferences()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // Never leave the feed on an empty end-of-stream frame.
                    // Autoplay advances to the next clip (and wraps at the end);
                    // with autoplay disabled, rewind to the opening frame.
                    if (autoplay && videos.isNotEmpty()) {
                        val next = if (videos.size > 1) (pager.currentItem + 1) % videos.size else pager.currentItem
                        if (videos.size > 1) pager.setCurrentItem(next, true)
                        else {
                            player.seekTo(0)
                            player.play()
                        }
                    } else {
                        player.seekTo(0)
                        player.pause()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                runOnUiThread {
                    // Expose the underlying HTTP response instead of only showing
                    // ExoPlayer's generic "Source error" message.
                    var cause: Throwable? = error
                    var detail = error.errorCodeName + ": " + (error.message ?: "unknown playback error")
                    while (cause != null) {
                        if (cause is HttpDataSource.InvalidResponseCodeException) {
                            detail = "HTTP ${cause.responseCode} — ${cause.message ?: "server rejected request"}"
                            break
                        }
                        cause = cause.cause
                    }
                    val url = player.currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
                    val message = "Playback failed — $detail" + if (url.isNotBlank()) "\\n$url" else ""
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                }
            }
        })
        // Render the feed immediately; don't hold the user behind a fixed splash delay.
        showFeed()
        loadRemoteVideos()
    }

    private fun showLaunchScreen() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF0F0F0F.toInt()) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(24))
        }
        val logo = TextView(this).apply {
            text = "JB"
            textSize = 35f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            letterSpacing = 0.04f
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF398DFF.toInt(), 0xFF1456C8.toInt())
            ).apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setStroke(dp(2), 0xFF75B5FF.toInt())
            }
            elevation = dp(12).toFloat()
        }
        content.addView(logo, LinearLayout.LayoutParams(dp(112), dp(112)).apply { bottomMargin = dp(25) })
        content.addView(text("JIKZO VIDEO", 25f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.13f
        })
        content.addView(text("JB CREATION", 11f, 0xFF3EA6FF.toInt(), true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.24f
            setPadding(0, dp(8), 0, dp(18))
        })
        content.addView(text("Your world. Your creators.", 13f, 0xFFAAAAAA.toInt()).apply {
            gravity = Gravity.CENTER
        })
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding(0, 4, 0, 4)
        }

    // Load a stored poster first. Older posts without a stored thumbnail get
    // a real frame extracted from the public video URL instead of a blank logo.
    private fun showProfilePictureViewer(url: String) {
        val dialog = Dialog(this)
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            setOnClickListener { dialog.dismiss() }
        }
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Profile picture"
            isClickable = false
        }
        root.addView(picture, FrameLayout.LayoutParams(-1, -1))
        val close = TextView(this).apply {
            text = "✕"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xAA172235.toInt())
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setStroke(dp(1), 0xFF526783.toInt())
            }
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(close, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(24)
            marginEnd = dp(20)
        })
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        loadCreatorAvatar(url, picture)
    }

    private fun loadCreatorAvatar(url: String?, image: ImageView, fallback: View? = null) {
        if (url.isNullOrBlank() || !url.startsWith("https://")) {
            image.visibility = View.GONE
            return
        }
        image.visibility = View.VISIBLE
        val expected = url
        image.tag = expected
        Thread {
            try {
                val connection = java.net.URL(expected).openConnection().apply {
                    connectTimeout = 8000
                    readTimeout = 12000
                }
                val bitmap = connection.getInputStream().use { BitmapFactory.decodeStream(it) }
                if (bitmap != null) runOnUiThread {
                    if (image.tag == expected) {
                        image.setImageBitmap(bitmap)
                        fallback?.visibility = View.GONE
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (image.tag == expected) image.visibility = View.GONE
                }
            }
        }.start()
    }

    private fun bindVideoPoster(post: VideoPost, target: ImageView, fallback: View? = null) {
        val key = post.postId ?: post.videoUrl
        target.tag = key
        synchronized(posterCache) {
            posterCache[key]?.let {
                target.setImageBitmap(it)
                fallback?.visibility = View.GONE
                return
            }
        }
        Thread {
            var bitmap: Bitmap? = null
            val thumbnail = post.thumbnailUrl
            if (!thumbnail.isNullOrBlank() && thumbnail.startsWith("https://")) {
                try {
                    val connection = java.net.URL(thumbnail).openConnection().apply {
                        connectTimeout = 8000
                        readTimeout = 10000
                    }
                    bitmap = connection.getInputStream().use { BitmapFactory.decodeStream(it) }
                } catch (_: Exception) { }
            }
            if (bitmap == null) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(post.videoUrl, HashMap())
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    val frameTime = if (duration > 0L) (duration * 1000L / 3L).coerceIn(0L, 4_000_000L)
                        else 1_000_000L
                    bitmap = retriever.getFrameAtTime(frameTime, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (_: Exception) {
                    // Keep the branded fallback visible if the host blocks frame extraction.
                } finally {
                    try { retriever.release() } catch (_: Exception) { }
                }
            }
            if (bitmap != null) {
                val original = bitmap!!
                val scaled = if (original.width > 720) {
                    val h = (720f * original.height / original.width).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(original, 720, h, true).also {
                        if (it !== original) original.recycle()
                    }
                } else original
                synchronized(posterCache) {
                    if (posterCache.size >= 24) {
                        val firstKey = posterCache.keys.firstOrNull()
                        if (firstKey != null) posterCache.remove(firstKey)
                    }
                    posterCache[key] = scaled
                }
                runOnUiThread {
                    if (target.tag == key) {
                        target.setImageBitmap(scaled)
                        fallback?.visibility = View.GONE
                    }
                }
            }
        }.start()
    }

    private fun showFeed() {
        isHomeFeed = true

        watchingVideo = false
        preShortsVideos?.let { videos = it; preShortsVideos = null }
        preSearchVideos?.let { videos = it; preSearchVideos = null }
        preSearchLikedPostIds?.let { likedPostIds = it.toMutableSet(); preSearchLikedPostIds = null }
        if (::player.isInitialized) player.pause()

        val page = 0xFF080D17.toInt()
        val panel = 0xFF121B2A.toInt()
        val muted = 0xFF9AA9BC.toInt()
        val accent = 0xFF438DFF.toInt()
        fun surface(fill: Int, radius: Int, stroke: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(fill)
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(null, Typeface.BOLD)
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
        }

        // Compact creator-first app bar.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(16), dp(12))
        }
        val logo = TextView(this).apply {
            text = "JB"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF56A5FF.toInt(), 0xFF2456C8.toInt())
            ).apply { cornerRadius = dp(15).toFloat() }
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(43), dp(43)).apply { marginEnd = dp(11) })
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("JIKZO", 22f, Color.WHITE, true))
            addView(label("VIDEO", 9f, 0xFF8FA7C7.toInt(), true).apply { letterSpacing = 0.22f })
        }
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        fun headerAction(symbol: String, action: () -> Unit): TextView =
            TextView(this).apply {
                text = symbol
                textSize = 21f
                gravity = Gravity.CENTER
                setTextColor(0xFFEAF2FF.toInt())
                background = surface(panel, 15, 0xFF25354B.toInt())
                setOnClickListener { action() }
            }
        header.addView(headerAction("⌕") { showSearch() },
            LinearLayout.LayoutParams(dp(43), dp(43)).apply { marginEnd = dp(9) })
        header.addView(headerAction("🔔") { showNotifications() },
            LinearLayout.LayoutParams(dp(43), dp(43)).apply { marginEnd = dp(9) })
        header.addView(headerAction("⚙") { showSettings() },
            LinearLayout.LayoutParams(dp(43), dp(43)))
        root.addView(header)

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(5), dp(18), dp(12))
            addView(label("Discover", 25f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("YOUR FEED", 9f, 0xFF78AFFF.toInt(), true).apply { letterSpacing = 0.16f })
        }
        root.addView(titleRow)

        val categoryScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(16), 0, dp(16), dp(15))
        }
        val categoryRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("All", "Following", "Latest", "Popular", "Playlists").forEach { option ->
            val selected = homeSort == option
            val chip = TextView(this).apply {
                text = option
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) Color.WHITE else 0xFFB7C5D8.toInt())
                background = surface(if (selected) 0xFF245DB7.toInt() else panel, 22,
                    if (selected) 0xFF5799FF.toInt() else 0xFF26364B.toInt())
                setPadding(dp(18), dp(10), dp(18), dp(10))
                setOnClickListener {
                    homeSort = option
                    when (option) {
                        "Following" -> { currentMode = "Following"; loadRemoteVideos(true) }
                        "All" -> { currentMode = "For You"; loadRemoteVideos(false) }
                        "Playlists" -> showPlaylistHub()
                        else -> { currentMode = "For You"; showFeed() }
                    }
                }
            }
            categoryRow.addView(chip, LinearLayout.LayoutParams(-2, dp(39)).apply { marginEnd = dp(8) })
        }
        categoryScroll.addView(categoryRow)
        root.addView(categoryScroll)

        val scroll = ScrollView(this).apply {
            setFillViewport(true)
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(20))
        }
        scroll.addView(content)

        val shorts = videos.filter { it.videoType.equals("short", true) }
            .distinctBy { it.thumbnailUrl?.takeIf { url -> url.isNotBlank() } ?: it.videoUrl }
        if (shorts.isNotEmpty()) {
            val shelfTitle = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(3), dp(2), dp(11))
                addView(label("▶  Shorts", 19f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("VIEW ALL  ›", 10f, 0xFF78AFFF.toInt(), true).apply {
                    setOnClickListener { showShortsScreen() }
                })
            }
            content.addView(shelfTitle)
            val shelfScroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(0, 0, 0, dp(20))
            }
            val shelf = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            shorts.take(12).forEachIndexed { index, post ->
                val tile = FrameLayout(this).apply {
                    background = surface(0xFF172337.toInt(), 18, 0xFF30445F.toInt())
                    clipToOutline = true
                    setOnClickListener {
                        preShortsVideos = videos
                        videos = shorts
                        showWatchScreen(index)
                    }
                }
                val poster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                tile.addView(poster, FrameLayout.LayoutParams(-1, -1))
                val shade = View(this).apply {
                    background = android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0x00000000, 0xE6000000.toInt())
                    )
                }
                tile.addView(shade, FrameLayout.LayoutParams(-1, -1))
                tile.addView(TextView(this).apply {
                    text = post.title
                    textSize = 11f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.BOTTOM
                    setPadding(dp(9), dp(5), dp(9), dp(9))
                }, FrameLayout.LayoutParams(-1, dp(64), Gravity.BOTTOM))
                tile.addView(TextView(this).apply {
                    text = "▶"
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = surface(0x99000000.toInt(), 30)
                }, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
                bindVideoPoster(post, poster)
                shelf.addView(tile, LinearLayout.LayoutParams(dp(128), dp(202)).apply { marginEnd = dp(11) })
            }
            shelfScroll.addView(shelf)
            content.addView(shelfScroll)
        }

        val regular = videos.filterNot { it.videoType.equals("short", true) }
        val displayed = when (homeSort) {
            "Popular" -> regular.sortedByDescending { it.likeCount }
            "Latest" -> regular.sortedByDescending {
                runCatching { java.time.Instant.parse(it.createdAt).toEpochMilli() }.getOrDefault(0L)
            }
            else -> regular
        }
        if (displayed.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = surface(panel, 24, 0xFF293B55.toInt())
                setPadding(dp(24), dp(36), dp(24), dp(34))
                addView(TextView(this@MainActivity).apply {
                    text = "✦"
                    textSize = 34f
                    gravity = Gravity.CENTER
                    setTextColor(0xFF78AFFF.toInt())
                })
                addView(label(if (shorts.isNotEmpty()) "Your Shorts are ready" else "Your next favourite starts here",
                    19f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(5)) })
                addView(label(
                    if (shorts.isNotEmpty()) "Short videos are waiting in the Shorts tab. Full-length uploads will appear here."
                    else "When creators publish videos, they will appear here. No demo content.",
                    13f, muted
                ).apply { gravity = Gravity.CENTER; setPadding(0, dp(3), 0, dp(18)) })
                addView(channelButton(if (shorts.isNotEmpty()) "Explore Shorts" else "Discover creators").apply {
                    setOnClickListener { if (shorts.isNotEmpty()) showShortsScreen() else discoverCreators() }
                }, LinearLayout.LayoutParams(-1, dp(47)))
            }
            content.addView(empty)
        } else {
            displayed.forEach { post ->
                val originalIndex = videos.indexOfFirst { !it.postId.isNullOrBlank() && it.postId == post.postId }
                    .let { if (it >= 0) it else videos.indexOf(post) }
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { if (originalIndex >= 0) showWatchScreen(originalIndex) }
                }
                val posterFrame = FrameLayout(this).apply {
                    background = surface(0xFF172337.toInt(), 18, 0xFF293D59.toInt())
                    clipToOutline = true
                }
                val poster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                posterFrame.addView(poster, FrameLayout.LayoutParams(-1, -1))
                val fallback = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(label("N", 39f, 0xFF76AFFF.toInt(), true).apply { gravity = Gravity.CENTER })
                    addView(label("JIKZO VIDEO", 9f, 0xFF9AAEC8.toInt(), true).apply {
                        gravity = Gravity.CENTER
                        letterSpacing = 0.18f
                    })
                }
                posterFrame.addView(fallback, FrameLayout.LayoutParams(-1, -1))
                bindVideoPoster(post, poster, fallback)
                val ratio = ((resources.displayMetrics.widthPixels / resources.displayMetrics.density - dp(32)) * 9f / 16f).toInt().coerceAtLeast(dp(155))
                item.addView(posterFrame, LinearLayout.LayoutParams(-1, ratio))
                val meta = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(12), dp(2), dp(20))
                }
                val avatar = TextView(this).apply {
                    text = post.creator.removePrefix("@").take(1).uppercase()
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    background = android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        intArrayOf(0xFF377DDC.toInt(), 0xFF1B3768.toInt())
                    ).apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
                }
                meta.addView(avatar, LinearLayout.LayoutParams(dp(43), dp(43)))
                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                    addView(label(post.title, 15f, Color.WHITE, true).apply {
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(label(post.creator + "  ·  " + post.likes + " likes", 12f, muted).apply {
                        setPadding(0, dp(5), 0, 0)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                meta.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                val more = label("⋮", 22f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(4), dp(4), dp(4))
                    setOnClickListener {
                        val options = arrayOf("Like", "Comments", "Share")
                        AlertDialog.Builder(this@MainActivity).setItems(options) { _, choice ->
                            when (choice) {
                                0 -> if (originalIndex >= 0) togglePostLike(originalIndex)
                                1 -> if (originalIndex >= 0) openComments(originalIndex)
                                2 -> {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, post.title + "\n" + post.videoUrl)
                                    }
                                    startActivity(Intent.createChooser(send, "Share video"))
                                }
                            }
                        }.show()
                    }
                }
                meta.addView(more)
                item.addView(meta)
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(54), 0, 0, dp(18))
                }
                fun feedAction(caption: String, onTap: () -> Unit): TextView =
                    label(caption, 11f, muted).apply {
                        setPadding(0, dp(2), dp(22), dp(3))
                        setOnClickListener { onTap() }
                    }
                actions.addView(feedAction(
                    if (post.postId != null && likedPostIds.contains(post.postId)) "♥  Liked" else "♡  Like"
                ) { if (originalIndex >= 0) togglePostLike(originalIndex) })
                actions.addView(feedAction("▤  Comments") { if (originalIndex >= 0) openComments(originalIndex) })
                actions.addView(feedAction("↗  Share") {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, post.title + "\n" + post.videoUrl)
                    }
                    startActivity(Intent.createChooser(send, "Share video"))
                })
                content.addView(item, LinearLayout.LayoutParams(-1, -2))
                content.addView(actions, LinearLayout.LayoutParams(-1, -2))
            }
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val navWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0D1522.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(7))
        }
        val divider = View(this).apply { setBackgroundColor(0xFF22334A.toInt()) }
        navWrap.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val navItems = listOf("⌂\nHome", "▣\nShorts", "♡\nFollowing", "＋\nCreate", "◉\nYou")
        navItems.forEachIndexed { index, value ->
            val selected = index == 0
            val cell = TextView(this).apply {
                text = value
                textSize = 11f
                gravity = Gravity.CENTER
                setLineSpacing(dp(2).toFloat(), 1f)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) 0xFF72AAFF.toInt() else 0xFF9AAAC0.toInt())
                setPadding(dp(3), dp(7), dp(3), dp(5))
                setOnClickListener {
                    when (index) {
                        0 -> { homeSort = "All"; showFeed() }
                        1 -> showShortsScreen()
                        2 -> showSubscriptions()
                        3 -> chooseVideo()
                        4 -> showProfile()
                    }
                }
            }
            nav.addView(cell, LinearLayout.LayoutParams(0, dp(51), 1f))
        }
        navWrap.addView(nav)
        root.addView(navWrap)
        setContentView(root)
    }

    private fun showNotifications() {
        isHomeFeed = false
        watchingVideo = false
        if (::player.isInitialized) player.pause()

        val userId = authPrefs.getString("user_id", null)
        val token = authPrefs.getString("access_token", null)
        val page = 0xFF080D17.toInt()
        val panel = 0xFF121B2A.toInt()
        val muted = 0xFF9AA9BC.toInt()
        val accent = 0xFF438DFF.toInt()
        window.statusBarColor = page
        window.navigationBarColor = page

        fun surface(fill: Int, radius: Int, stroke: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(fill)
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(null, Typeface.BOLD)
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(15))
        }
        toolbar.addView(label("‹", 32f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = surface(panel, 14, 0xFF263B59.toInt())
            setOnClickListener { showFeed() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(13) })
        toolbar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Notifications", 21f, Color.WHITE, true))
            addView(label("New uploads from creators you follow", 11f, muted).apply { setPadding(0, dp(3), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(label("↻", 23f, 0xFF8DBBFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(4), dp(6))
            setOnClickListener { showNotifications() }
        })
        root.addView(toolbar)

        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = surface(0xFF14243A.toInt(), 18, 0xFF29466C.toInt())
            setPadding(dp(17), dp(15), dp(17), dp(15))
        }
        summary.addView(label("YOUR ACTIVITY", 10f, 0xFF80B5FF.toInt(), true).apply { letterSpacing = 0.12f })
        val countLabel = label("Loading notifications…", 15f, Color.WHITE, true).apply { setPadding(0, dp(7), 0, 0) }
        summary.addView(countLabel)
        root.addView(summary, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(3), dp(16), dp(15))
        })

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        if (userId.isNullOrBlank() || token.isNullOrBlank()) {
            countLabel.text = "Sign in to see notifications"
            list.addView(label("Updates from creators you follow will appear here.", 14f, muted).apply {
                setPadding(dp(8), dp(20), dp(8), dp(20))
            })
            list.addView(TextView(this).apply {
                text = "SIGN IN"
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = surface(accent, 14)
                setPadding(dp(20), dp(13), dp(20), dp(13))
                setOnClickListener { showAccountDialog() }
            })
            return
        }

        list.addView(label("RECENT ACTIVITY", 10f, muted, true).apply {
            letterSpacing = 0.12f
            setPadding(dp(2), 0, 0, dp(11))
        })
        list.addView(label("Fetching your notifications…", 13f, muted))
        Thread {
            try {
                val rows = SupabaseClient.fetchNotifications(userId, token)
                val profiles = SupabaseClient.fetchCreatorProfiles(token)
                val names = mutableMapOf<String, String>()
                for (i in 0 until profiles.length()) {
                    val profile = profiles.getJSONObject(i)
                    names[profile.optString("id")] = profile.optString("display_name")
                        .ifBlank { profile.optString("username").ifBlank { "JIKZO creator" } }
                }
                val unread = (0 until rows.length()).count { rows.getJSONObject(it).isNull("read_at") }
                runOnUiThread {
                    countLabel.text = if (unread == 1) "1 unread notification" else "$unread unread notifications"
                    list.removeAllViews()
                    list.addView(label("RECENT ACTIVITY", 10f, muted, true).apply {
                        letterSpacing = 0.12f
                        setPadding(dp(2), 0, 0, dp(11))
                    })
                    if (rows.length() == 0) {
                        list.addView(label("You're all caught up", 18f, Color.WHITE, true).apply {
                            setPadding(dp(4), dp(24), dp(4), dp(7))
                        })
                        list.addView(label("When a creator you follow publishes a new public video, it will show up here.", 13f, muted))
                    } else {
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONObject(i)
                            val creatorId = row.optString("creator_id")
                            val notificationId = row.optString("id")
                            val read = !row.isNull("read_at")
                            val creatorName = names[creatorId] ?: "A creator you follow"
                            val item = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                background = surface(if (read) panel else 0xFF172A43.toInt(), 16,
                                    if (read) 0xFF24364D.toInt() else 0xFF315D91.toInt())
                                setPadding(dp(15), dp(13), dp(15), dp(13))
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    Thread {
                                        try { if (!read) SupabaseClient.markNotificationRead(notificationId, token) } catch (_: Exception) { }
                                        runOnUiThread { openCreatorProfile(creatorId) }
                                    }.start()
                                }
                            }
                            item.addView(label(if (read) creatorName else "●  $creatorName", 14f, if (read) Color.WHITE else 0xFF8DBBFF.toInt(), true))
                            item.addView(label("Uploaded: " + row.optString("video_title", "New video"), 13f, Color.WHITE).apply {
                                setPadding(0, dp(6), 0, dp(4))
                            })
                            item.addView(label("Tap to visit channel", 11f, muted))
                            list.addView(item, LinearLayout.LayoutParams(-1, -2).apply {
                                bottomMargin = dp(9)
                            })
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    countLabel.text = "Couldn't load notifications"
                    list.removeAllViews()
                    list.addView(label(e.message ?: "Please check your connection and try again.", 13f, muted).apply {
                        setPadding(dp(4), dp(15), dp(4), dp(12))
                    })
                    list.addView(TextView(this).apply {
                        text = "RETRY"
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        background = surface(accent, 12)
                        setPadding(dp(20), dp(12), dp(20), dp(12))
                        setOnClickListener { showNotifications() }
                    })
                }
            }
        }.start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showWatchScreen(index: Int) {
        isHomeFeed = false

        if (index !in videos.indices) return
        if (preShortsVideos == null) { showStandardWatchScreen(index); return }
        watchingVideo = true
        window.statusBarColor = 0xFF050811.toInt()
        window.navigationBarColor = 0xFF050811.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF050811.toInt())
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setBackgroundColor(0xFF080D17.toInt())
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xFF18263B.toInt())
                setStroke(dp(1), 0xFF304B70.toInt())
            }
            setOnClickListener { player.pause(); showFeed() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(13) })
        val playerBrand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("Shorts", 20f, Color.WHITE, true))
            addView(text("QUICK WATCH", 9f, 0xFF78AFFF.toInt(), true).apply { letterSpacing = 0.16f })
        }
        toolbar.addView(playerBrand, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(text(
            if (preShortsVideos != null) "SHORTS" else "NOW PLAYING",
            9f, 0xFF3EA6FF.toInt(), true
        ))
        root.addView(toolbar)
        pager = ViewPager2(this).apply { orientation = ViewPager2.ORIENTATION_VERTICAL; offscreenPageLimit = 1 }
        videoAdapter = VideoAdapter()
        pager.adapter = videoAdapter
        // Queue the current item and neighbours once; swiping seeks within the
        // playlist instead of tearing down and rebuilding each video stream.
        player.setMediaItems(videos.map { MediaItem.fromUri(it.videoUrl) }, index, 0L)
        player.prepare()
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                pager.post { attachPlayerToPage(position); playVideo(position) }
            }
        })
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        pager.post { pager.setCurrentItem(index, false); attachPlayerToPage(index); playVideo(index) }
    }

    private fun showStandardWatchScreen(index: Int) {
        isHomeFeed = false

        if (index !in videos.indices) return
        watchingVideo = true
        val post = videos[index]; val page = 0xFF0F0F0F.toInt(); val panel = 0xFF202020.toInt(); val muted = 0xFFAAAAAA.toInt()
        window.statusBarColor = page; window.navigationBarColor = page
        fun surface(color: Int, radius: Int, stroke: Int = 0) = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(radius).toFloat(); setColor(color); if (stroke != 0) setStroke(dp(1), stroke) }
        fun action(label: String) = TextView(this).apply { text = label; textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = surface(panel, 18, 0xFF383838.toInt()); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(page) }
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(16), dp(8)) }
        toolbar.addView(TextView(this).apply { text = "‹"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = surface(panel, 14); setOnClickListener { player.pause(); showFeed() } }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text("JIKZO VIDEO", 14f, Color.WHITE, true)); addView(text("WATCH", 9f, 0xFF3EA6FF.toInt(), true)) }
        toolbar.addView(brand, LinearLayout.LayoutParams(0, -2, 1f)); toolbar.addView(TextView(this).apply { text = "⋮"; textSize = 24f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setOnClickListener { showSettings() } }, LinearLayout.LayoutParams(dp(36), dp(42))); root.addView(toolbar)
        val scroll = ScrollView(this).apply { clipToPadding = false }; val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        val playerFrame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val playerView = PlayerView(this).apply { useController = true; controllerShowTimeoutMs = 3000; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING); player = this@MainActivity.player; setBackgroundColor(Color.BLACK) }
        playerFrame.addView(playerView, FrameLayout.LayoutParams(-1, -1)); content.addView(playerFrame, LinearLayout.LayoutParams(-1, dp(224)))
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(10)) }
        details.addView(text(post.title, 19f, Color.WHITE, true).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
        details.addView(text(post.creator + "  ·  " + post.likeCount + " likes", 12f, muted).apply { setPadding(0, dp(5), 0, dp(12)) })
        val creatorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(12)) }
        creatorRow.addView(TextView(this).apply { text = post.creator.removePrefix("@").take(1).uppercase(); textSize = 17f; gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE); background = surface(0xFF303030.toInt(), 28) }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(11) })
        val creatorInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text(post.creator, 14f, Color.WHITE, true)); addView(text("JIKZO creator", 11f, muted)) }; creatorRow.addView(creatorInfo, LinearLayout.LayoutParams(0, -2, 1f))
        creatorRow.addView(TextView(this).apply { text = "View channel"; textSize = 12f; setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = surface(0xFF286CCB.toInt(), 18); setPadding(dp(14), dp(10), dp(14), dp(10)); setOnClickListener { if (!post.creatorId.isNullOrBlank()) openCreatorProfile(post.creatorId) else Toast.makeText(this@MainActivity, "Creator profile unavailable.", Toast.LENGTH_SHORT).show() } }); details.addView(creatorRow)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val like = action(if (post.postId != null && likedPostIds.contains(post.postId)) "♥  Liked" else "♡  Like"); like.setOnClickListener { togglePostLike(index); like.text = if (post.postId != null && likedPostIds.contains(post.postId)) "♥  Liked" else "♡  Like" }; actions.addView(like, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(7) })
        val comments = action("▤  Comments"); comments.setOnClickListener { openComments(index) }; actions.addView(comments, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(7) })
        val applause = action("👏  Applaud")
        val applauseToken = authPrefs.getString("access_token", null)
        val applauseUser = authPrefs.getString("user_id", null)
        if (!post.postId.isNullOrBlank() && !applauseToken.isNullOrBlank() && !applauseUser.isNullOrBlank()) {
            if (applauseUser == post.creatorId) {
                applause.text = "👏  Your video"
                applause.isEnabled = false
            } else {
                Thread {
                    try {
                        if (SupabaseClient.hasApplaudedVideo(post.postId, applauseUser, applauseToken)) {
                            runOnUiThread { applause.text = "👏  Applauded"; applause.isEnabled = false }
                        }
                    } catch (_: Exception) { }
                }.start()
            }
        }
        applause.setOnClickListener {
            val token = authPrefs.getString("access_token", null)
            val user = authPrefs.getString("user_id", null)
            if (token.isNullOrBlank() || user.isNullOrBlank()) {
                AlertDialog.Builder(this).setTitle("Sign in to applaud")
                    .setMessage("Applause helps creators qualify for the JIKZO Creator Partner Program.")
                    .setPositiveButton("Sign in") { _, _ -> showAccountDialog() }
                    .setNegativeButton("Cancel", null).show()
            } else if (post.postId.isNullOrBlank() || post.creatorId.isNullOrBlank()) {
                Toast.makeText(this, "Applause is available on published JIKZO videos.", Toast.LENGTH_SHORT).show()
            } else if (user == post.creatorId) {
                Toast.makeText(this, "You cannot applaud your own video.", Toast.LENGTH_SHORT).show()
            } else {
                applause.isEnabled = false
                Thread {
                    try {
                        SupabaseClient.applaudVideo(post.postId, post.creatorId, user, token)
                        runOnUiThread {
                            applause.text = "👏  Applauded"
                            Toast.makeText(this, "Applause sent to the creator!", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            applause.isEnabled = true
                            Toast.makeText(this, "Couldn't applaud: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
        actions.addView(applause, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(7) })
        val share = action("↗  Share"); share.setOnClickListener { val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, post.title + "\n" + post.videoUrl) }; startActivity(Intent.createChooser(send, "Share video")) }; actions.addView(share, LinearLayout.LayoutParams(0, dp(42), 1f)); details.addView(actions); content.addView(details)
        val description = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = surface(panel, 16); setPadding(dp(14), dp(12), dp(14), dp(12)); addView(text("Description", 14f, Color.WHITE, true)); addView(text(if (post.description.isBlank()) "No description provided." else post.description, 13f, 0xFFD0D0D0.toInt())) }
        content.addView(description, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), dp(18)) }); content.addView(text("Up next", 18f, Color.WHITE, true).apply { setPadding(dp(16), dp(4), dp(16), dp(10)) })
        videos.indices.filter { it != index && !videos[it].videoType.equals("short", true) }.take(8).forEach { nextIndex ->
            val next = videos[nextIndex]; val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(7), dp(16), dp(7)); isClickable = true; isFocusable = true; setOnClickListener { showStandardWatchScreen(nextIndex) } }
            val thumb = FrameLayout(this).apply { setBackgroundColor(0xFF292929.toInt()); addView(TextView(this@MainActivity).apply { text = "N"; textSize = 23f; gravity = Gravity.CENTER; setTextColor(0xFF6BA6F4.toInt()) }, FrameLayout.LayoutParams(-1, -1)) }; row.addView(thumb, LinearLayout.LayoutParams(dp(132), dp(76)).apply { marginEnd = dp(12) })
            val meta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text(next.title, 14f, Color.WHITE, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }); addView(text(next.creator + "  ·  " + next.likeCount + " likes", 11f, muted)) }; row.addView(meta, LinearLayout.LayoutParams(0, -2, 1f)); content.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(content); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f)); setContentView(root)
        player.setMediaItem(MediaItem.fromUri(post.videoUrl)); player.prepare(); player.playWhenReady = autoplay
        if (!post.postId.isNullOrBlank() && recordedViewIds.add(post.postId)) { val token = authPrefs.getString("access_token", null); val userId = authPrefs.getString("user_id", null); Thread { try { SupabaseClient.recordVideoView(post.postId, userId, token) } catch (_: Exception) { recordedViewIds.remove(post.postId) } }.start() }
    }
    private fun showShortsScreen() {
        val shorts = videos.filter { it.videoType.equals("short", true) }
        if (shorts.isEmpty()) {
            AlertDialog.Builder(this).setTitle("JIKZO Shorts")
                .setMessage("Short-form videos will appear here as creators publish Shorts. Regular videos stay on Home.")
                .setPositiveButton("Back to Home") { _, _ -> showFeed() }.show()
            return
        }
        preShortsVideos = videos
        videos = shorts
        showWatchScreen(0)
    }


    // Loads creator uploads from the isolated JIKZO Video Supabase tables.
    private fun loadRemoteVideos(followingOnly: Boolean = false) {
        Thread {
            try {
                var token = authPrefs.getString("access_token", null)
                val userId = authPrefs.getString("user_id", null)
                // Refresh the session before authenticated feed requests. The synchronized
                // block prevents parallel feed loads from reusing a rotated refresh token.
                synchronized(authPrefs) {
                    val latestRefreshToken = authPrefs.getString("refresh_token", null)
                    if (!latestRefreshToken.isNullOrBlank()) {
                        try {
                            val refreshed = SupabaseClient.refreshSession(latestRefreshToken)
                            if (!refreshed.accessToken.isNullOrBlank()) {
                                token = refreshed.accessToken
                                authPrefs.edit()
                                    .putString("access_token", refreshed.accessToken)
                                    .putString("refresh_token", refreshed.refreshToken ?: latestRefreshToken)
                                    .commit()
                            }
                        } catch (_: Exception) {
                            // Keep the current access token; the feed request below will
                            // surface the actual API error if this session is no longer valid.
                        }
                    }
                }
                val followingIds = if (followingOnly && !token.isNullOrBlank() && !userId.isNullOrBlank())
                    SupabaseClient.fetchFollowingCreatorIds(userId, token) else emptySet()
                if (followingOnly && followingIds.isEmpty()) {
                    runOnUiThread {
                        videos = emptyList()
                        if (::videoAdapter.isInitialized && watchingVideo) videoAdapter.notifyDataSetChanged() else showFeed()
                        Toast.makeText(this, "You're not following creators yet. Discover creators from Profile.", Toast.LENGTH_LONG).show()
                    }
                    return@Thread
                }
                val rows = if (followingOnly && !token.isNullOrBlank())
                    SupabaseClient.fetchVideosFromCreators(followingIds, token)
                    else SupabaseClient.fetchPublicVideos(token)
                val profileRows = SupabaseClient.fetchCreatorProfiles(token)
                val creatorNames = mutableMapOf<String, String>()
                for (p in 0 until profileRows.length()) {
                    val profile = profileRows.getJSONObject(p)
                    creatorNames[profile.optString("id")] = "@" + profile.optString("username", "creator")
                }
                val likedIds = if (!token.isNullOrBlank() && !userId.isNullOrBlank())
                    SupabaseClient.fetchLikedPostIds(userId, token) else emptySet()
                val remote = mutableListOf<VideoPost>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val url = row.optString("video_url")
                    if (url.startsWith("https://")) {
                        val countArray = row.optJSONArray("nexora_video_likes")
                        val count = if (countArray != null && countArray.length() > 0)
                            countArray.getJSONObject(0).optInt("count", 0) else 0
                        val postId = row.optString("id")
                        remote.add(
                            VideoPost(
                                row.optString("title", "JIKZO video"),
                                "@Creator",
                                row.optString("description", ""),
                                url,
                                count.toString(),
                                postId,
                                count,
                                row.optString("user_id")
                            ).copy(
                                creator = creatorNames[row.optString("user_id")] ?: "@Creator",
                                thumbnailUrl = row.optString("thumbnail_url").takeIf { it.startsWith("https://") },
                                videoType = row.optString("video_type", "video"),
                                createdAt = row.optString("created_at", "")
                            )
                        )
                    }
                }
                runOnUiThread {
                    // Replace the feed with exactly what the backend returned.
                    // An empty response must stay empty; never fall back to demo clips.
                    videos = remote
                    likedPostIds = likedIds.toMutableSet()
                    if (::videoAdapter.isInitialized && watchingVideo && remote.isNotEmpty()) {
                        videoAdapter.notifyDataSetChanged()
                        player.setMediaItems(remote.map { MediaItem.fromUri(it.videoUrl) }, 0, 0L)
                        player.prepare()
                        pager.setCurrentItem(0, false)
                        playVideo(0)
                    } else {
                        showFeed()
                    }
                    if (remote.isNotEmpty()) {
                        Toast.makeText(this, "Loaded ${remote.size} uploaded JIKZO video(s).", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Online feed: ${e.message ?: "not available"}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }


    private fun togglePostLike(position: Int) {
        if (position !in videos.indices) return
        val post = videos[position]
        val postId = post.postId
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        if (postId.isNullOrBlank()) {
            Toast.makeText(this, "Likes are available on uploaded JIKZO videos.", Toast.LENGTH_SHORT).show()
            return
        }
        if (token.isNullOrBlank() || userId.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("Sign in to like")
                .setMessage("Sign in to save your likes to your JIKZO account.")
                .setPositiveButton("Sign in") { _, _ -> showAccountDialog() }
                .setNegativeButton("Cancel", null).show()
            return
        }
        val wasLiked = likedPostIds.contains(postId)
        val updatedLiked = !wasLiked
        if (updatedLiked) likedPostIds.add(postId) else likedPostIds.remove(postId)
        val updatedCount = (post.likeCount + if (updatedLiked) 1 else -1).coerceAtLeast(0)
        videos = videos.toMutableList().also { it[position] = post.copy(likeCount = updatedCount) }
        if (::videoAdapter.isInitialized) videoAdapter.notifyItemChanged(position)
        Thread {
            try {
                SupabaseClient.toggleLike(postId, userId, token, wasLiked)
            } catch (e: Exception) {
                runOnUiThread {
                    if (updatedLiked) likedPostIds.remove(postId) else likedPostIds.add(postId)
                    if (position in videos.indices && videos[position].postId == postId) {
                        videos = videos.toMutableList().also { it[position] = post }
                        if (::videoAdapter.isInitialized) videoAdapter.notifyItemChanged(position)
                    }
                    Toast.makeText(this, "Couldn't save like: ${e.message ?: "connection error"}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun openComments(position: Int) {
        if (position !in videos.indices) return
        val post = videos[position]
        val postId = post.postId
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        if (postId.isNullOrBlank()) {
            Toast.makeText(this, "Comments are available on creator uploads.", Toast.LENGTH_SHORT).show()
            return
        }
        if (token.isNullOrBlank() || userId.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("Sign in to comment")
                .setMessage("Sign in to read and post comments on JIKZO videos.")
                .setPositiveButton("Sign in") { _, _ -> showAccountDialog() }
                .setNegativeButton("Cancel", null).show()
            return
        }

        val dialog = Dialog(this)
        val page = 0xFF0F0F0F.toInt()
        val panel = 0xFF111D2E.toInt()
        val muted = 0xFF91A4BF.toInt()
        val accent = 0xFF4B91FF.toInt()
        fun surface(color: Int, radius: Int, stroke: Int = 0): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radius).toFloat()
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
            text(value, size, color, bold)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(12))
            setBackgroundColor(page)
        }
        val handle = View(this).apply {
            background = surface(0xFF52627A.toInt(), 8)
        }
        root.addView(handle, LinearLayout.LayoutParams(dp(42), dp(4)).apply {
            gravity = Gravity.CENTER
            bottomMargin = dp(14)
        })
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(label("Comments", 21f, Color.WHITE, true))
        heading.addView(label(post.title.take(54), 11f, muted))
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val close = TextView(this).apply {
            text = "✕"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = surface(panel, 20)
        }
        header.addView(close, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(header)
        val countLine = label("Loading conversation…", 12f, muted).apply {
            setPadding(0, dp(10), 0, dp(8))
        }
        root.addView(countLine)
        val listScroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val commentList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        listScroll.addView(commentList)
        root.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
            background = surface(page, 18, 0xFF263A56.toInt())
        }
        val input = EditText(this).apply {
            hint = "Add a thoughtful comment…"
            setHintTextColor(0xFF71839D.toInt())
            setTextColor(Color.WHITE)
            textSize = 14f
            minLines = 1
            maxLines = 4
            setPadding(dp(13), dp(10), dp(8), dp(10))
            background = null
        }
        composer.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        val send = TextView(this).apply {
            text = "Send  ↑"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = surface(accent, 18)
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        composer.addView(send, LinearLayout.LayoutParams(-2, -2).apply {
            setMargins(0, 0, dp(8), 0)
        })
        root.addView(composer)
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(-1, (resources.displayMetrics.heightPixels * 0.82f).toInt())
            setGravity(Gravity.BOTTOM)
        }
        close.setOnClickListener { dialog.dismiss() }

        var newestFirst = true
        var cachedRows = org.json.JSONArray()
        var profileMap = emptyMap<String, org.json.JSONObject>()
        lateinit var renderComments: () -> Unit
        lateinit var loadComments: () -> Unit
        renderComments = {
            commentList.removeAllViews()
            val ordered = (0 until cachedRows.length()).map { cachedRows.getJSONObject(it) }
                .let { if (newestFirst) it.reversed() else it }
            countLine.text = "${ordered.size} comments  ·  Newest first"
            if (ordered.isEmpty()) {
                val empty = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(18), dp(34), dp(18), dp(34))
                    addView(label("Start the conversation", 17f, Color.WHITE, true).apply { gravity = Gravity.CENTER })
                    addView(label("Be the first to share your thoughts on this video.", 12f, muted).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(6), 0, 0)
                    })
                }
                commentList.addView(empty)
            }
            ordered.forEach { row ->
                val id = row.optString("id")
                val authorId = row.optString("user_id")
                val profile = profileMap[authorId]
                val displayName = profile?.optString("display_name").orEmpty()
                    .ifBlank { "JIKZO creator" }
                val username = profile?.optString("username").orEmpty()
                val verified = profile?.optBoolean("is_verified", false) == true
                val body = row.optString("body")
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(10), 0, dp(10))
                }
                val avatar = TextView(this).apply {
                    text = displayName.trim().take(1).uppercase().ifBlank { "N" }
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = surface(0xFF29466D.toInt(), 28)
                }
                item.addView(avatar, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                    marginEnd = dp(11)
                })
                val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val nameRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                nameRow.addView(label(displayName, 13f, Color.WHITE, true))
                if (verified) nameRow.addView(label("  ✓", 13f, 0xFF55A5FF.toInt(), true))
                val handleText = if (username.isNotBlank()) "@$username" else "@${authorId.take(8)}"
                nameRow.addView(label("  $handleText", 10f, muted))
                details.addView(nameRow)
                details.addView(label(body, 14f, 0xFFE5ECF7.toInt()).apply {
                    setPadding(0, dp(5), 0, dp(5))
                })
                val time = row.optString("created_at").replace("T", " ").take(16)
                details.addView(label(time, 10f, muted))
                item.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                if (authorId == userId) {
                    item.setOnLongClickListener {
                        val actions = arrayOf("Edit comment", "Delete comment")
                        AlertDialog.Builder(this@MainActivity).setItems(actions) { _, which ->
                            if (which == 0) {
                                val editor = EditText(this@MainActivity).apply {
                                    setText(body)
                                    setTextColor(Color.WHITE)
                                    setPadding(dp(14), dp(10), dp(14), dp(10))
                                }
                                AlertDialog.Builder(this@MainActivity).setTitle("Edit comment")
                                    .setView(editor).setNegativeButton("Cancel", null)
                                    .setPositiveButton("Save") { _, _ ->
                                        val updated = editor.text.toString().trim()
                                        if (updated.isNotBlank() && updated.length <= 2000) Thread {
                                            try {
                                                SupabaseClient.updateComment(id, token, updated)
                                                runOnUiThread { loadComments() }
                                            } catch (e: Exception) {
                                                runOnUiThread { Toast.makeText(this@MainActivity, e.message ?: "Update failed", Toast.LENGTH_LONG).show() }
                                            }
                                        }.start()
                                    }.show()
                            } else {
                                AlertDialog.Builder(this@MainActivity).setTitle("Delete comment?")
                                    .setMessage("This comment will be removed.")
                                    .setNegativeButton("Cancel", null)
                                    .setPositiveButton("Delete") { _, _ ->
                                        Thread {
                                            try {
                                                SupabaseClient.deleteComment(id, token)
                                                runOnUiThread { loadComments() }
                                            } catch (e: Exception) {
                                                runOnUiThread { Toast.makeText(this@MainActivity, e.message ?: "Delete failed", Toast.LENGTH_LONG).show() }
                                            }
                                        }.start()
                                    }.show()
                            }
                        }.show()
                        true
                    }
                }
                commentList.addView(item)
                val divider = View(this).apply { setBackgroundColor(0xFF1D2A3D.toInt()) }
                commentList.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }
        loadComments = {
            countLine.text = "Refreshing comments…"
            Thread {
                try {
                    val rows = SupabaseClient.fetchComments(postId, token)
                    val ids = (0 until rows.length()).map { rows.getJSONObject(it).optString("user_id") }.toSet()
                    val profiles = SupabaseClient.fetchCommentProfiles(ids, token)
                    val map = (0 until profiles.length()).associate {
                        val p = profiles.getJSONObject(it)
                        p.optString("id") to p
                    }
                    runOnUiThread {
                        cachedRows = rows
                        profileMap = map
                        renderComments()
                    }
                } catch (e: Exception) {
                    runOnUiThread { countLine.text = "Couldn't load comments: ${e.message ?: "connection error"}" }
                }
            }.start()
        }
        send.setOnClickListener {
            val body = input.text.toString().trim()
            if (body.isBlank()) {
                input.error = "Write something first"
                return@setOnClickListener
            }
            if (body.length > 2000) {
                input.error = "Maximum 2,000 characters"
                return@setOnClickListener
            }
            send.isEnabled = false
            send.text = "Posting…"
            Thread {
                try {
                    SupabaseClient.addComment(postId, userId, token, body)
                    runOnUiThread {
                        input.text.clear()
                        send.isEnabled = true
                        send.text = "Send  ↑"
                        loadComments()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        send.isEnabled = true
                        send.text = "Send  ↑"
                        Toast.makeText(this, e.message ?: "Could not post comment", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
        countLine.setOnClickListener {
            newestFirst = !newestFirst
            countLine.text = if (newestFirst) "Newest first  ·  tap to switch" else "Oldest first  ·  tap to switch"
            renderComments()
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(-1, (resources.displayMetrics.heightPixels * 0.82f).toInt())
            setGravity(Gravity.BOTTOM)
        }
        loadComments()
    }

    private inner class VideoAdapter : RecyclerView.Adapter<VideoHolder>() {
        override fun getItemCount() = videos.size

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VideoHolder {
            val frame = FrameLayout(this@MainActivity).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -1)
                setBackgroundColor(Color.BLACK)
            }
            val playerView = PlayerView(this@MainActivity).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setShutterBackgroundColor(Color.BLACK)
            }
            frame.addView(playerView, FrameLayout.LayoutParams(-1, -1))
            return VideoHolder(frame, playerView)
        }

        override fun onBindViewHolder(holder: VideoHolder, position: Int) {
            val post = videos[position]
            // A recycled page must never keep a stale player surface. The visible
            // page is attached again from onViewAttachedToWindow below.
            holder.playerView.player = null
            while (holder.frame.childCount > 1) holder.frame.removeViewAt(1)

            val info = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(20))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadii = floatArrayOf(dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), 0f, 0f, 0f, 0f)
                    setColor(0xDD101010.toInt())
                }
            }
            info.addView(text("JIKZO CREATOR", 9f, 0xFF3EA6FF.toInt(), true).apply { letterSpacing = 0.16f })
            val creatorLabel = text(post.creator + "  · View channel", 14f, Color.WHITE, true).apply {
                setPadding(0, dp(4), 0, dp(5))
                setOnClickListener { post.creatorId?.let { openCreatorProfile(it) } ?: discoverCreators() }
            }
            info.addView(creatorLabel)
            info.addView(text(post.title, 16f, Color.WHITE, true))
            if (post.description.isNotBlank()) info.addView(text(post.description, 12f, 0xFFD0D9E7.toInt()).apply { setPadding(0, dp(4), 0, 0) })
            val infoParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
            infoParams.setMargins(dp(10), 0, dp(82), dp(12))
            holder.frame.addView(info, infoParams)

            val actions = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(5), dp(8), dp(5), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(24).toFloat()
                    setColor(0x77000000)
                    setStroke(dp(1), 0x446B9AD6)
                }
            }
            val postKey = post.postId
            val isLiked = postKey != null && likedPostIds.contains(postKey)
            val likeLabel = if (postKey == null) post.likes else post.likeCount.toString()
            val like = actionText(if (isLiked) "♥\n$likeLabel" else "♡\n$likeLabel",
                if (isLiked) 0xFFFF5D8F.toInt() else Color.WHITE)
            like.setOnClickListener { togglePostLike(position) }
            actions.addView(like)
            val comment = actionText("●\nComment", Color.WHITE)
            comment.setOnClickListener { openComments(position) }
            actions.addView(comment)
            val share = actionText("↗\nShare", Color.WHITE)
            share.setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Watch ${post.title} on JIKZO Video.")
                }
                startActivity(Intent.createChooser(send, "Share video"))
            }
            actions.addView(share)
            val actionParams = FrameLayout.LayoutParams(70, -2, Gravity.RIGHT or Gravity.CENTER_VERTICAL)
            actionParams.setMargins(0, 0, 4, 34)
            holder.frame.addView(actions, actionParams)

            holder.playerView.setOnClickListener {
                if (player.isPlaying) player.pause() else player.play()
            }
        }

        override fun onViewAttachedToWindow(holder: VideoHolder) {
            super.onViewAttachedToWindow(holder)
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION && position == pager.currentItem) {
                holder.playerView.player = player
            }
        }

        override fun onViewDetachedFromWindow(holder: VideoHolder) {
            if (holder.playerView.player === player) holder.playerView.player = null
            super.onViewDetachedFromWindow(holder)
        }
    }

    private class VideoHolder(val frame: FrameLayout, val playerView: PlayerView) :
        RecyclerView.ViewHolder(frame)

    private fun actionText(label: String, color: Int) = TextView(this).apply {
        text = label
        textSize = 11f
        gravity = Gravity.CENTER
        setTypeface(null, Typeface.BOLD)
        setTextColor(color)
        setPadding(dp(4), dp(12), dp(4), dp(12))
        isClickable = true
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(0x33111F33)
        }
    }

    private fun attachPlayerToPage(position: Int) {
        if (!::pager.isInitialized) return
        val recycler = pager.getChildAt(0) as? RecyclerView ?: return
        val holder = recycler.findViewHolderForAdapterPosition(position) as? VideoHolder ?: return
        // A single ExoPlayer must be attached only to the currently visible page.
        holder.playerView.player = player
    }

    private val recordedViewIds = mutableSetOf<String>()

    private fun playVideo(position: Int) {
        if (!::player.isInitialized || position !in videos.indices) return
        val post = videos[position]
        val isShortsPlayback = preShortsVideos != null
        val shouldAutoplay = autoplay || isShortsPlayback
        if (shouldAutoplay && !post.postId.isNullOrBlank() && recordedViewIds.add(post.postId)) {
            val token = authPrefs.getString("access_token", null)
            val userId = authPrefs.getString("user_id", null)
            Thread {
                try { SupabaseClient.recordVideoView(post.postId, userId, token) }
                catch (_: Exception) { recordedViewIds.remove(post.postId) }
            }.start()
        }
        attachPlayerToPage(position)
        // The playlist is prepared when the watch screen opens. Moving between
        // pages only seeks to a queued item, avoiding a full source reset each time.
        player.playWhenReady = shouldAutoplay
        if (player.currentMediaItemIndex != position) player.seekTo(position, 0L)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    private fun chooseVideo() {
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        if (token.isNullOrBlank() || userId.isNullOrBlank()) {
            AlertDialog.Builder(this)
                .setTitle("Sign in to upload")
                .setMessage("Create or sign in to your JIKZO account before publishing a video.")
                .setPositiveButton("Sign in") { _, _ -> showAccountDialog() }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, 100)
        } catch (_: Exception) {
            Toast.makeText(this, "Video picker is unavailable on this device.", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmVideoDetails(uri: Uri) {
        val titleInput = EditText(this).apply {
            hint = "Give your video a title"
            setSingleLine(true)
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF888888.toInt())
            setPadding(dp(14), 0, dp(14), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(0xFF242424.toInt())
                setStroke(dp(1), 0xFF2A3B55.toInt())
            }
        }
        val descriptionInput = EditText(this).apply {
            hint = "Tell viewers what this video is about"
            minLines = 3
            maxLines = 5
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF888888.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(0xFF242424.toInt())
                setStroke(dp(1), 0xFF2A3B55.toInt())
            }
        }
        val typeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            val shortOption = RadioButton(this@MainActivity).apply { id = View.generateViewId(); text = "Short"; setTextColor(Color.WHITE); textSize = 14f }
            val videoOption = RadioButton(this@MainActivity).apply { id = View.generateViewId(); text = "Long video"; setTextColor(Color.WHITE); textSize = 14f }
            addView(shortOption); addView(videoOption); check(videoOption.id)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(text("VIDEO TITLE", 10f, 0xFF9CBFFF.toInt(), true).apply { letterSpacing = 0.12f })
            addView(titleInput, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(8) })
            addView(text("DESCRIPTION", 10f, 0xFF9CBFFF.toInt(), true).apply {
                letterSpacing = 0.12f
                setPadding(0, dp(17), 0, 0)
            })
            addView(descriptionInput, LinearLayout.LayoutParams(-1, dp(112)).apply { topMargin = dp(8) })
            addView(text("VIDEO FORMAT", 10f, 0xFF9CBFFF.toInt(), true).apply { letterSpacing = 0.12f; setPadding(0, dp(15), 0, 0) })
            addView(typeGroup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(text("JIKZO creates a thumbnail from your video automatically.", 11f, 0xFF91A3BC.toInt()).apply { setPadding(0, dp(8), 0, 0) })
            addView(text("MP4, WebM or MOV  ·  Maximum 50 MB", 11f, 0xFF91A3BC.toInt()).apply {
                setPadding(0, dp(14), 0, 0)
            })
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Publish a video")
            .setView(form)
            .setPositiveButton("Upload", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = titleInput.text.toString().trim()
                if (title.isBlank()) {
                    titleInput.error = "Enter a video title"
                    return@setOnClickListener
                }
                dialog.dismiss()
                val videoType = if (typeGroup.checkedRadioButtonId == typeGroup.getChildAt(0).id) "short" else "video"
                uploadSelectedVideo(uri, title, descriptionInput.text.toString().trim(), videoType)
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(0xFF1F1F1F.toInt())
            setStroke(dp(1), 0xFF383838.toInt())
        })
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(0xFF3EA6FF.toInt())
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(0xFFAAAAAA.toInt())
    }

    private fun createVideoThumbnail(uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val frameTimeUs = duration.coerceAtLeast(1L) * 1000L / 3L
            val bitmap = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val width = 640
            val height = (width.toFloat() * bitmap.height / bitmap.width).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
            val bytes = ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                out.toByteArray()
            }
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            bytes
        } catch (_: Exception) { null }
        finally { try { retriever.release() } catch (_: Exception) { } }
    }

    private fun uploadSelectedVideo(uri: Uri, title: String, description: String, videoType: String) {
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        if (token.isNullOrBlank() || userId.isNullOrBlank()) {
            Toast.makeText(this, "Please sign in again before uploading.", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Uploading video… keep JIKZO Video open.", Toast.LENGTH_LONG).show()
        Thread {
            try {
                val thumbnailBytes = createVideoThumbnail(uri)
                SupabaseClient.uploadVideo(contentResolver, uri, userId, token, title, description, videoType, thumbnailBytes)
                runOnUiThread {
                    Toast.makeText(this, "Video published! Refreshing feed…", Toast.LENGTH_LONG).show()
                    loadRemoteVideos()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Upload failed")
                        .setMessage(e.message ?: "Could not upload this video. Check your connection and sign-in.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    @Deprecated("Legacy callback kept for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        if (requestCode == 100) {
            try { contentResolver.takePersistableUriPermission(uri, data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            confirmVideoDetails(uri)
        } else if (requestCode == 101 || requestCode == 102) {
            val userId = authPrefs.getString("user_id", null)
            val token = authPrefs.getString("access_token", null)
            if (userId.isNullOrBlank() || token.isNullOrBlank()) {
                Toast.makeText(this, "Sign in again to update your channel images.", Toast.LENGTH_LONG).show()
                return
            }
            val kind = if (requestCode == 101) "avatar" else "cover"
            Toast.makeText(this, "Uploading $kind…", Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val url = SupabaseClient.uploadCreatorImage(contentResolver, uri, userId, token, kind)
                    if (kind == "avatar") SupabaseClient.updateCreatorImages(userId, token, avatarUrl = url)
                    else SupabaseClient.updateCreatorImages(userId, token, coverUrl = url)
                    runOnUiThread {
                        Toast.makeText(this, if (kind == "avatar") "Profile picture updated." else "Cover photo updated.", Toast.LENGTH_SHORT).show()
                        openCreatorProfile(userId)
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Image upload failed: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }

    private fun pickCreatorImage(requestCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, requestCode)
    }

    private fun showSubscriptions() {
        isHomeFeed = false
        watchingVideo = false
        if (::player.isInitialized) player.pause()

        val userId = authPrefs.getString("user_id", null)
        val token = authPrefs.getString("access_token", null)
        val page = 0xFF080D17.toInt()
        val panel = 0xFF121B2A.toInt()
        val muted = 0xFF9AA9BC.toInt()
        val accent = 0xFF438DFF.toInt()
        window.statusBarColor = page
        window.navigationBarColor = page

        fun surface(fill: Int, radius: Int, stroke: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(fill)
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(null, Typeface.BOLD)
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(15))
        }
        val back = label("‹", 32f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = surface(panel, 14, 0xFF263B59.toInt())
            setOnClickListener { showFeed() }
        }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(13) })
        toolbar.addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Subscriptions", 21f, Color.WHITE, true))
            addView(label("Creators you follow", 11f, muted).apply { setPadding(0, dp(3), 0, 0) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(label("↻", 23f, 0xFF8DBBFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(4), dp(6))
            setOnClickListener { showSubscriptions() }
        })
        root.addView(toolbar)

        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = surface(0xFF14243A.toInt(), 18, 0xFF29466C.toInt())
            setPadding(dp(17), dp(16), dp(17), dp(16))
        }
        summary.addView(label("YOUR CREATOR LIST", 10f, 0xFF80B5FF.toInt(), true).apply { letterSpacing = 0.12f })
        val countLabel = label("Loading subscriptions…", 16f, Color.WHITE, true).apply { setPadding(0, dp(7), 0, 0) }
        summary.addView(countLabel)
        summary.addView(label("New videos from these channels appear in your Following feed.", 11f, muted).apply { setPadding(0, dp(5), 0, 0) })
        root.addView(summary, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(3), dp(16), dp(15))
        })

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        if (userId.isNullOrBlank() || token.isNullOrBlank()) {
            countLabel.text = "Sign in to manage subscriptions"
            list.addView(label("Your followed creators will appear here after you sign in.", 14f, muted).apply {
                setPadding(dp(8), dp(20), dp(8), dp(20))
            })
            list.addView(TextView(this).apply {
                text = "SIGN IN"
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = surface(accent, 14)
                setPadding(dp(20), dp(13), dp(20), dp(13))
                setOnClickListener { showAccountDialog() }
            })
            return
        }

        list.addView(label("FOLLOWED CHANNELS", 10f, muted, true).apply {
            letterSpacing = 0.12f
            setPadding(dp(2), 0, 0, dp(11))
        })
        list.addView(label("Fetching your creators…", 13f, muted))
        Thread {
            try {
                val followedIds = SupabaseClient.fetchFollowingCreatorIds(userId, token)
                val profiles = SupabaseClient.fetchCreatorProfiles(token)
                val counts = SupabaseClient.fetchFollowerCounts(token)
                val creators = mutableListOf<org.json.JSONObject>()
                for (i in 0 until profiles.length()) {
                    val profile = profiles.getJSONObject(i)
                    if (followedIds.contains(profile.optString("id"))) creators.add(profile)
                }
                runOnUiThread {
                    countLabel.text = "${creators.size} ${if (creators.size == 1) "creator" else "creators"} followed"
                    list.removeAllViews()
                    list.addView(label("FOLLOWED CHANNELS", 10f, muted, true).apply {
                        letterSpacing = 0.12f
                        setPadding(dp(2), 0, 0, dp(11))
                    })
                    if (creators.isEmpty()) {
                        val empty = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            background = surface(panel, 20, 0xFF263B59.toInt())
                            setPadding(dp(22), dp(28), dp(22), dp(28))
                        }
                        empty.addView(label("♡", 38f, 0xFF75AFFF.toInt(), true).apply { gravity = Gravity.CENTER })
                        empty.addView(label("No subscriptions yet", 17f, Color.WHITE, true).apply {
                            gravity = Gravity.CENTER
                            setPadding(0, dp(9), 0, dp(5))
                        })
                        empty.addView(label("Discover creators and follow the channels you enjoy. They'll be listed here.", 12f, muted).apply {
                            gravity = Gravity.CENTER
                            textAlignment = View.TEXT_ALIGNMENT_CENTER
                        })
                        val discover = TextView(this).apply {
                            text = "DISCOVER CREATORS"
                            textSize = 11f
                            gravity = Gravity.CENTER
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.WHITE)
                            background = surface(accent, 14)
                            setPadding(dp(18), dp(13), dp(18), dp(13))
                            setOnClickListener { discoverCreators() }
                        }
                        empty.addView(discover, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
                        list.addView(empty)
                    } else {
                        creators.forEachIndexed { index, profile ->
                            val id = profile.optString("id")
                            val name = profile.optString("display_name").ifBlank { profile.optString("username", "Creator") }
                            val username = profile.optString("username", "creator")
                            val card = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = surface(panel, 17, 0xFF263B59.toInt())
                                setPadding(dp(12), dp(12), dp(12), dp(12))
                            }
                            val avatarFrame = FrameLayout(this)
                            val avatarFallback = TextView(this).apply {
                                text = name.take(1).uppercase()
                                textSize = 17f
                                gravity = Gravity.CENTER
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(Color.WHITE)
                                background = surface(0xFF2865B8.toInt(), 40)
                            }
                            avatarFrame.addView(avatarFallback, FrameLayout.LayoutParams(dp(48), dp(48)))
                            val avatar = ImageView(this).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                background = surface(0xFF2865B8.toInt(), 40)
                                clipToOutline = true
                            }
                            avatarFrame.addView(avatar, FrameLayout.LayoutParams(dp(48), dp(48)))
                            loadCreatorAvatar(profile.optString("avatar_url"), avatar, avatarFallback)
                            card.addView(avatarFrame, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(11) })

                            val details = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(label(name, 14f, Color.WHITE, true).apply { maxLines = 1 })
                                addView(label("@$username", 11f, 0xFF8FB8F5.toInt()).apply { setPadding(0, dp(3), 0, 0) })
                                addView(label("\${counts[id] ?: 0} followers", 10f, muted).apply { setPadding(0, dp(4), 0, 0) })
                                setOnClickListener { openCreatorProfile(id) }
                            }
                            card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                            val unfollow = TextView(this).apply {
                                text = "Following ✓"
                                textSize = 10f
                                gravity = Gravity.CENTER
                                setTypeface(null, Typeface.BOLD)
                                setTextColor(0xFFB8D0F0.toInt())
                                background = surface(0xFF1B3555.toInt(), 12, 0xFF365B88.toInt())
                                setPadding(dp(10), dp(10), dp(10), dp(10))
                                setOnClickListener {
                                    isEnabled = false
                                    text = "…"
                                    Thread {
                                        try {
                                            SupabaseClient.toggleFollow(id, userId, token, true)
                                            runOnUiThread {
                                                Toast.makeText(this@MainActivity, "Unfollowed $name", Toast.LENGTH_SHORT).show()
                                                showSubscriptions()
                                            }
                                        } catch (e: Exception) {
                                            runOnUiThread {
                                                isEnabled = true
                                                text = "Following ✓"
                                                Toast.makeText(this@MainActivity, "Couldn't unfollow: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }.start()
                                }
                            }
                            card.addView(unfollow, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
                            card.setOnClickListener { openCreatorProfile(id) }
                            list.addView(card)
                            if (index < creators.lastIndex) {
                                list.addView(View(this).apply { setBackgroundColor(Color.TRANSPARENT) },
                                    LinearLayout.LayoutParams(1, dp(9)))
                            }
                        }
                    }
                    val discoverMore = TextView(this).apply {
                        text = "＋  DISCOVER MORE CREATORS"
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(0xFF9FC6FF.toInt())
                        background = surface(0xFF14243A.toInt(), 14, 0xFF29466C.toInt())
                        setPadding(dp(16), dp(14), dp(16), dp(14))
                        setOnClickListener { discoverCreators() }
                    }
                    list.addView(discoverMore, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
                }
            } catch (e: Exception) {
                runOnUiThread {
                    countLabel.text = "Couldn't load subscriptions"
                    list.removeAllViews()
                    list.addView(label("Subscriptions couldn't be loaded. Check your connection and try again.", 13f, muted))
                    list.addView(TextView(this).apply {
                        text = "TRY AGAIN"
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        background = surface(accent, 13)
                        setPadding(dp(18), dp(12), dp(18), dp(12))
                        setOnClickListener { showSubscriptions() }
                    })
                }
            }
        }.start()
    }

    private fun showProfile() {
        val userId = authPrefs.getString("user_id", null)
        val email = authPrefs.getString("email", null)
        if (!userId.isNullOrBlank() && !email.isNullOrBlank()) {
            // Profile in the bottom navigation opens the signed-in creator's actual channel.
            openCreatorProfile(userId)
        } else {
            showAccountDialog()
        }
    }


    private fun showSearch() {
        val queryInput = EditText(this).apply {
            hint = "Search videos or creators"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this).setTitle("Search JIKZO Video")
            .setView(queryInput)
            .setPositiveButton("Search") { _, _ ->
                val query = queryInput.text.toString().trim()
                if (query.length < 2) {
                    Toast.makeText(this, "Enter at least 2 characters.", Toast.LENGTH_SHORT).show()
                } else performSearch(query)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun performSearch(query: String) {
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        Toast.makeText(this, "Searching JIKZO…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val videoRows = SupabaseClient.searchPublicVideos(query, token)
                val searchLikedIds = if (!token.isNullOrBlank() && !userId.isNullOrBlank())
                    SupabaseClient.fetchLikedPostIds(userId, token) else emptySet()
                val creatorRows = SupabaseClient.searchCreatorProfiles(query, token)
                val profiles = SupabaseClient.fetchCreatorProfiles(token)
                val creatorNames = mutableMapOf<String, String>()
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    creatorNames[p.optString("id")] = "@" + p.optString("username", "creator")
                }
                val foundVideos = mutableListOf<VideoPost>()
                for (i in 0 until videoRows.length()) {
                    val row = videoRows.getJSONObject(i)
                    val url = row.optString("video_url")
                    if (url.startsWith("https://")) {
                        val likes = row.optJSONArray("nexora_video_likes")
                        val count = if (likes != null && likes.length() > 0) likes.getJSONObject(0).optInt("count", 0) else 0
                        val creatorId = row.optString("user_id")
                        foundVideos.add(VideoPost(
                            row.optString("title", "JIKZO video"),
                            creatorNames[creatorId] ?: "@Creator",
                            row.optString("description", ""), url, count.toString(),
                            row.optString("id"), count, creatorId,
                            row.optString("thumbnail_url").takeIf { it.startsWith("https://") },
                            row.optString("video_type", "video")
                        ))
                    }
                }
                val entries = mutableListOf<String>()
                val targets = mutableListOf<Pair<String, Int>>()
                for (i in 0 until creatorRows.length()) {
                    val p = creatorRows.getJSONObject(i)
                    entries.add("CREATOR  ·  " + p.optString("display_name") + "  ·  @" + p.optString("username"))
                    targets.add(Pair("creator", i))
                }
                for (i in foundVideos.indices) {
                    entries.add("VIDEO  ·  " + foundVideos[i].title + "  ·  " + foundVideos[i].creator)
                    targets.add(Pair("video", i))
                }
                runOnUiThread {
                    if (entries.isEmpty()) {
                        AlertDialog.Builder(this).setTitle("Search results")
                            .setMessage("No videos or creators matched “$query”.")
                            .setPositiveButton("OK", null).show()
                    } else {
                        AlertDialog.Builder(this).setTitle("Results for “$query”")
                            .setItems(entries.toTypedArray()) { _, which ->
                                val target = targets[which]
                                if (target.first == "creator") {
                                    openCreatorProfile(creatorRows.getJSONObject(target.second).optString("id"))
                                } else {
                                    preSearchVideos = videos
                                    preSearchLikedPostIds = likedPostIds.toSet()
                                    videos = foundVideos
                                    likedPostIds = searchLikedIds.toMutableSet()
                                    showWatchScreen(target.second)
                                }
                            }.setNegativeButton("Close", null).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Search unavailable")
                        .setMessage(e.message ?: "Could not search right now.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun showAbout() {
        AlertDialog.Builder(this).setTitle("JIKZO Video")
            .setMessage("A YouTube + Shorts experience by JB Creation. Version 1.0")
            .setPositiveButton("Close", null).show()
    }

    private fun discoverCreators() {
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        Thread {
            try {
                val profiles = SupabaseClient.fetchCreatorProfiles(token)
                val counts = SupabaseClient.fetchFollowerCounts(token)
                val followed = if (!token.isNullOrBlank() && !userId.isNullOrBlank())
                    SupabaseClient.fetchFollowingCreatorIds(userId, token) else emptySet()
                val creators = mutableListOf<org.json.JSONObject>()
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    if (p.optString("id") != userId) creators.add(p)
                }
                runOnUiThread {
                    val dialog = Dialog(this)
                    val navy = 0xFF0B1422.toInt()
                    val panel = 0xFF142238.toInt()
                    val muted = 0xFF9FB1C9.toInt()
                    fun shape(color: Int, radius: Int, stroke: Int = 0) =
                        android.graphics.drawable.GradientDrawable().apply {
                            setColor(color); cornerRadius = dp(radius).toFloat()
                            if (stroke != 0) setStroke(dp(1), stroke)
                        }
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = shape(navy, 24, 0xFF2B4260.toInt())
                        setPadding(dp(20), dp(20), dp(20), dp(16))
                    }
                    val heading = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(TextView(this@MainActivity).apply {
                                text = "Discover creators"; textSize = 21f
                                setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
                            })
                            addView(TextView(this@MainActivity).apply {
                                text = "Find people and channels to follow"; textSize = 12f
                                setTextColor(muted); setPadding(0, dp(4), 0, 0)
                            })
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(TextView(this@MainActivity).apply {
                            text = "✦"; textSize = 23f; setTextColor(0xFF70AFFF.toInt())
                        })
                    }
                    card.addView(heading)
                    val list = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(17), 0, dp(8))
                    }
                    if (creators.isEmpty()) {
                        list.addView(TextView(this).apply {
                            text = "No other creator profiles yet. Invite people to join JIKZO Video!"
                            textSize = 14f; setTextColor(muted)
                            setPadding(dp(14), dp(18), dp(14), dp(18))
                            background = shape(panel, 16)
                        })
                    } else {
                        creators.forEachIndexed { index, profile ->
                            val id = profile.optString("id")
                            val name = profile.optString("display_name").ifBlank { profile.optString("username", "Creator") }
                            val username = profile.optString("username", "creator")
                            val isFollowing = followed.contains(id)
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = shape(panel, 16, 0xFF263D5B.toInt())
                                setPadding(dp(12), dp(12), dp(12), dp(12))
                                isClickable = true; isFocusable = true
                                setOnClickListener {
                                    dialog.dismiss()
                                    openCreatorProfile(id)
                                }
                            }
                            val avatar = TextView(this).apply {
                                text = name.take(1).uppercase()
                                textSize = 18f; gravity = Gravity.CENTER
                                setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
                                background = shape(0xFF2865B8.toInt(), 30)
                            }
                            row.addView(avatar, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(12) })
                            val details = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(TextView(this@MainActivity).apply {
                                    text = name; textSize = 15f; setTextColor(Color.WHITE)
                                    setTypeface(null, Typeface.BOLD); maxLines = 1
                                })
                                addView(TextView(this@MainActivity).apply {
                                    text = "@$username"; textSize = 12f; setTextColor(0xFF8FB8F5.toInt())
                                    setPadding(0, dp(2), 0, 0)
                                })
                                addView(TextView(this@MainActivity).apply {
                                    text = "${counts[id] ?: 0} followers"; textSize = 11f
                                    setTextColor(muted); setPadding(0, dp(4), 0, 0)
                                })
                            }
                            row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                            row.addView(TextView(this).apply {
                                text = if (isFollowing) "FOLLOWING" else "VIEW"
                                textSize = 9f; setTypeface(null, Typeface.BOLD)
                                setTextColor(if (isFollowing) 0xFF9FB1C9.toInt() else 0xFF80B5FF.toInt())
                            })
                            list.addView(row)
                            if (index < creators.lastIndex) {
                                list.addView(View(this).apply { setBackgroundColor(Color.TRANSPARENT) },
                                    LinearLayout.LayoutParams(1, dp(8)))
                            }
                        }
                    }
                    val scroll = ScrollView(this).apply {
                        isFillViewport = false
                        addView(list)
                    }
                    card.addView(scroll, LinearLayout.LayoutParams(-1, dp(280)))
                    val close = TextView(this).apply {
                        text = "DONE"; textSize = 12f; gravity = Gravity.CENTER
                        setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
                        background = shape(0xFF2865B8.toInt(), 14)
                        setPadding(dp(18), dp(13), dp(18), dp(13))
                        setOnClickListener { dialog.dismiss() }
                    }
                    card.addView(close, LinearLayout.LayoutParams(-1, dp(46)))
                    dialog.setContentView(card)
                    dialog.window?.let { w ->
                        w.setBackgroundDrawableResource(android.R.color.transparent)
                        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                        w.setDimAmount(0.58f)
                        w.setLayout((resources.displayMetrics.widthPixels - dp(36)).coerceAtLeast(dp(280)),
                            android.view.WindowManager.LayoutParams.WRAP_CONTENT)
                    }
                    dialog.show()
                    dialog.window?.setLayout((resources.displayMetrics.widthPixels - dp(36)).coerceAtLeast(dp(280)),
                        android.view.WindowManager.LayoutParams.WRAP_CONTENT)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Creators unavailable: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun openCreatorProfile(creatorId: String) {
        val token = authPrefs.getString("access_token", null)
        val userId = authPrefs.getString("user_id", null)
        Thread {
            try {
                val profiles = SupabaseClient.fetchCreatorProfiles(token)
                var profile: org.json.JSONObject? = null
                for (i in 0 until profiles.length()) {
                    val item = profiles.getJSONObject(i)
                    if (item.optString("id") == creatorId) profile = item
                }
                val creator = profile ?: throw IllegalStateException("Creator not found.")
                val counts = SupabaseClient.fetchFollowerCounts(token)
                val following = !token.isNullOrBlank() && !userId.isNullOrBlank() &&
                    SupabaseClient.fetchFollowingCreatorIds(userId, token).contains(creatorId)
                val posts = SupabaseClient.fetchCreatorVideos(creatorId, token)
                // Community and view analytics are optional add-ons. A missing optional
                // migration must never prevent the main profile/channel from opening.
                val communityPosts = try {
                    SupabaseClient.fetchCommunityPosts(creatorId, token)
                } catch (_: Exception) {
                    org.json.JSONArray()
                }
                val isOwner = creatorId == userId
                val isVerified = profile?.optBoolean("is_verified", false) == true
                val viewCount = if (isOwner && !token.isNullOrBlank()) {
                    try { SupabaseClient.fetchCreatorViewCount(creatorId, token) } catch (_: Exception) { 0 }
                } else 0
                runOnUiThread { showCreatorChannel(creator, posts, communityPosts, counts[creatorId] ?: 0, viewCount, following, isOwner, isVerified) }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Creator profile: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun showCreatorChannel(profile: org.json.JSONObject, posts: org.json.JSONArray, communityPosts: org.json.JSONArray, followerCount: Int, viewCount: Int, initiallyFollowing: Boolean, isOwner: Boolean, isVerified: Boolean) {
        isHomeFeed = false

        val creatorId = profile.optString("id")
        val videoCount = posts.length()
        var following = initiallyFollowing
        var selectedTab = "Home"
        var sortMode = "Latest"
        val username = profile.optString("username", "creator")
        val displayName = profile.optString("display_name").ifBlank { username }
        val bio = profile.optString("bio")
        val pageColor = 0xFF080D17.toInt()
        val panelColor = 0xFF121B2A.toInt()
        fun profilePanel(fill: Int, radius: Int, stroke: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(fill)
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pageColor) }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(0xFF0D1522.toInt())
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = profilePanel(panelColor, 14, 0xFF383838.toInt())
            setOnClickListener { showFeed(); loadRemoteVideos() }
        }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(13) })
        val profileBrand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("Channel", 18f, Color.WHITE, true))
            addView(text("JIKZO VIDEO", 10f, 0xFFAAAAAA.toInt(), true))
        }
        toolbar.addView(profileBrand, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(text("⋮", 23f, 0xFFCCCCCC.toInt()))
        root.addView(toolbar)

        val scroll = android.widget.ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(26))
        }
        // Channel banner: keep the branded gradient as fallback, with uploaded
        // cover art behind a dark overlay so creator details remain readable.
        val banner = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1C3E6B.toInt(), 0xFF15243A.toInt(), 0xFF121B2A.toInt())
            ).apply { cornerRadius = dp(24).toFloat(); setStroke(dp(1), 0xFF34577F.toInt()) }
            clipToOutline = true
        }
        val coverImage = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        banner.addView(coverImage, FrameLayout.LayoutParams(-1, -1))
        loadCreatorAvatar(profile.optString("cover_url"), coverImage)
        val bannerShade = View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x55203050, 0xCC08111F.toInt(), 0xF2080D17.toInt())
            )
        }
        banner.addView(bannerShade, FrameLayout.LayoutParams(-1, -1))
        val bannerContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(18), dp(17), dp(18))
        }
        val identity = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatarFrame = FrameLayout(this).apply {
            background = profilePanel(0xFF2858B5.toInt(), 50, 0xFFB6D8FF.toInt())
            clipToOutline = true
        }
        val avatarFallback = TextView(this).apply {
            text = displayName.take(1).uppercase(); textSize = 27f; setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        }
        avatarFrame.addView(avatarFallback, FrameLayout.LayoutParams(-1, -1))
        val avatarImage = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        avatarFrame.addView(avatarImage, FrameLayout.LayoutParams(-1, -1))
        val avatarUrl = profile.optString("avatar_url")
        loadCreatorAvatar(avatarUrl, avatarImage, avatarFallback)
        avatarFrame.isClickable = true
        avatarFrame.isFocusable = true
        avatarFrame.contentDescription = "View profile picture"
        avatarFrame.setOnClickListener {
            if (avatarUrl.isNotBlank()) showProfilePictureViewer(avatarUrl)
            else Toast.makeText(this, "No profile picture uploaded yet.", Toast.LENGTH_SHORT).show()
        }
        identity.addView(avatarFrame, LinearLayout.LayoutParams(dp(76), dp(76)))
        val names = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(16, 0, 0, 0)
            val displayNameRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            displayNameRow.addView(text(displayName, 23f, Color.WHITE, true))
            if (isVerified) {
                val verified = TextView(this@MainActivity).apply {
                    text = "✓"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = profilePanel(0xFF2388FF.toInt(), 20, 0xFF9ACBFF.toInt())
                    contentDescription = "Official verified JIKZO creator"
                }
                displayNameRow.addView(verified, LinearLayout.LayoutParams(dp(23), dp(23)).apply {
                    marginStart = dp(8)
                })
                displayNameRow.addView(text("OFFICIAL", 9f, 0xFF3EA6FF.toInt(), true).apply {
                    letterSpacing = 0.08f
                    setPadding(dp(6), 0, 0, 0)
                })
            }
            addView(displayNameRow)
            addView(text("@$username", 14f, 0xFFBBBBBB.toInt()))
            addView(text("$followerCount followers  ·  $videoCount videos", 13f, 0xFFBDBDBD.toInt(), true))
        }
        identity.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        bannerContent.addView(identity)
        bannerContent.addView(text(if (bio.isBlank()) "Welcome to my JIKZO Video channel." else bio, 13f, 0xFFD0D9E7.toInt()).apply {
            setPadding(0, dp(16), 0, dp(4))
        })
        banner.addView(bannerContent, FrameLayout.LayoutParams(-1, -2))
        content.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        if (isOwner) {
            val analytics = channelButton("▥  Channel analytics")
            analytics.setOnClickListener {
                showChannelAnalytics(displayName, username, posts, videoCount, followerCount, viewCount)
            }
            val edit = channelButton("✎  Edit channel")
            edit.setOnClickListener { editCreatorProfile(profile) }
            actions.addView(analytics, LinearLayout.LayoutParams(0, 48, 1f).apply { marginEnd = 6 })
            actions.addView(edit, LinearLayout.LayoutParams(0, 48, 1f).apply { marginStart = 6 })
        } else {
            val follow = channelButton(if (following) "Following  ✓" else "＋  Follow")
            follow.setOnClickListener {
                val access = authPrefs.getString("access_token", null)
                val me = authPrefs.getString("user_id", null)
                if (access.isNullOrBlank() || me.isNullOrBlank()) {
                    AlertDialog.Builder(this).setTitle("Sign in to follow")
                        .setMessage("Sign in to follow creators and see their videos in your Following feed.")
                        .setPositiveButton("Sign in") { _, _ -> showAccountDialog() }.setNegativeButton("Cancel", null).show()
                    return@setOnClickListener
                }
                follow.isEnabled = false
                Thread {
                    try {
                        SupabaseClient.toggleFollow(creatorId, me, access, following)
                        following = !following
                        runOnUiThread {
                            follow.text = if (following) "Following  ✓" else "＋  Follow"
                            follow.isEnabled = true
                            Toast.makeText(this, if (following) "You're now following $displayName" else "Unfollowed $displayName", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        runOnUiThread { follow.isEnabled = true; Toast.makeText(this, "Follow failed: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show() }
                    }
                }.start()
            }
            actions.addView(follow, LinearLayout.LayoutParams(-1, 48))
        }
        content.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        if (isOwner) {
            val rewards = channelButton("✦  Creator monetization & rewards")
            rewards.background = profilePanel(0xFF163B68.toInt(), 15, 0xFF3E83D5.toInt())
            rewards.setOnClickListener { showCreatorMonetization(creatorId, displayName, username) }
            content.addView(rewards, LinearLayout.LayoutParams(-1, dp(49)).apply { bottomMargin = dp(12) })
        }
        val community = channelButton("♧  Community updates")
        community.background = profilePanel(panelColor, 15, 0xFF383838.toInt())
        community.setTextColor(0xFFE5E5E5.toInt())
        community.setOnClickListener { showCommunityPosts(creatorId, communityPosts, isOwner) }
        content.addView(community, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(16) })

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val gridArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderGrid() {
            tabs.removeAllViews()
            listOf("Home", "Videos", "Shorts", "Posts").forEach { tab ->
                val item = text(tab, 13f, if (selectedTab == tab) 0xFF3EA6FF.toInt() else 0xFFAAAAAA.toInt(), selectedTab == tab)
                item.gravity = Gravity.CENTER
                item.setPadding(dp(5), dp(13), dp(5), dp(12))
                if (selectedTab == tab) item.setBackgroundColor(0x221F6FD0)
                item.setOnClickListener { selectedTab = tab; renderGrid() }
                tabs.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
            }
            gridArea.removeAllViews()
            val sortRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("Latest", "Popular", "Oldest").forEach { mode ->
                val chip = TextView(this).apply {
                    text = mode; textSize = 12f; gravity = Gravity.CENTER
                    setTextColor(if (sortMode == mode) 0xFF101010.toInt() else 0xFFE5E5E5.toInt())
                    background = profilePanel(if (sortMode == mode) 0xFF3EA6FF.toInt() else panelColor, 20,
                        if (sortMode == mode) 0 else 0xFF383838.toInt())
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    setOnClickListener { sortMode = mode; renderGrid() }
                }
                sortRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 8 })
            }
            gridArea.addView(sortRow)
            val allCreatorPosts = (0 until posts.length()).map { posts.getJSONObject(it) }
            val tabPosts = when (selectedTab) {
                "Videos" -> allCreatorPosts.filter { !it.optString("video_type", "video").equals("short", true) }
                "Shorts" -> allCreatorPosts.filter { it.optString("video_type", "video").equals("short", true) }
                else -> allCreatorPosts
            }
            val sorted = tabPosts.toMutableList()
            if (sortMode == "Popular") sorted.sortByDescending {
                val a = it.optJSONArray("nexora_video_likes")
                if (a != null && a.length() > 0) a.getJSONObject(0).optInt("count", 0) else 0
            }
            if (sortMode == "Oldest") sorted.reverse()
            if (selectedTab == "Posts") {
                val openPosts = channelButton("Open community posts")
                openPosts.setOnClickListener { showCommunityPosts(creatorId, communityPosts, isOwner) }
                gridArea.addView(openPosts, LinearLayout.LayoutParams(-1, 44))
                gridArea.addView(text("${communityPosts.length()} community posts", 13f, 0xFFBBBBBB.toInt()))
                return
            }
            if (sorted.isEmpty()) {
                val emptyMessage = when (selectedTab) {
                    "Shorts" -> "No Shorts uploaded yet."
                    "Videos" -> "No regular videos uploaded yet."
                    "Posts" -> "No community posts yet."
                    else -> "No videos uploaded yet."
                }
                gridArea.addView(text(emptyMessage, 14f, 0xFFBBBBBB.toInt()))
                return
            }
            var index = 0
            while (index < sorted.size) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (column in 0..1) {
                    if (index >= sorted.size) break
                    val post = sorted[index++]
                    val tile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(5), dp(7), dp(5), dp(12))
                        setOnClickListener {
                            val playable = sorted.mapNotNull { item ->
                                val url = item.optString("video_url")
                                if (!url.startsWith("https://")) null else {
                                    val likeRows = item.optJSONArray("nexora_video_likes")
                                    val likeCount = if (likeRows != null && likeRows.length() > 0)
                                        likeRows.getJSONObject(0).optInt("count", 0) else 0
                                    VideoPost(
                                        title = item.optString("title", "JIKZO video"),
                                        creator = "@$username",
                                        description = item.optString("description", ""),
                                        videoUrl = url,
                                        likes = likeCount.toString(),
                                        postId = item.optString("id"),
                                        likeCount = likeCount,
                                        creatorId = creatorId,
                                        thumbnailUrl = item.optString("thumbnail_url").takeIf { it.startsWith("https://") },
                                        videoType = item.optString("video_type", "video"),
                                        createdAt = item.optString("created_at", "")
                                    )
                                }
                            }
                            val startIndex = playable.indexOfFirst { it.postId == post.optString("id") }
                            if (startIndex >= 0) {
                                if (post.optString("video_type", "video").equals("short", true)) {
                                    preShortsVideos = playable
                                    videos = playable.filter { it.videoType.equals("short", true) }
                                    val shortIndex = videos.indexOfFirst { it.postId == post.optString("id") }
                                    showWatchScreen(shortIndex.coerceAtLeast(0))
                                } else {
                                    preShortsVideos = null
                                    videos = playable
                                    showWatchScreen(startIndex)
                                }
                            } else {
                                Toast.makeText(this@MainActivity, "This video isn't available to play.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    val thumb = FrameLayout(this).apply {
                        background = profilePanel(0xFF242424.toInt(), 15, 0xFF383838.toInt())
                        clipToOutline = true
                    }
                    val thumbUrl = post.optString("thumbnail_url")
                    if (thumbUrl.startsWith("https://")) {
                        val preview = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                        thumb.addView(preview, FrameLayout.LayoutParams(-1, -1))
                        Thread {
                            try {
                                val bmp = java.net.URL(thumbUrl).openStream().use { BitmapFactory.decodeStream(it) }
                                if (bmp != null) runOnUiThread { preview.setImageBitmap(bmp) }
                            } catch (_: Exception) { }
                        }.start()
                    } else {
                        thumb.addView(text("N", 30f, 0xFF5D91D4.toInt(), true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                    }
                    val typeLabel = if (post.optString("video_type").equals("short", true)) "SHORT" else "VIDEO"
                    thumb.addView(text(typeLabel, 9f, Color.WHITE, true).apply {
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        background = profilePanel(0xCC000000.toInt(), 8)
                    }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(7), dp(7), 0) })
                    thumb.addView(text(post.optString("title", "JIKZO video"), 11f, Color.WHITE, true).apply {
                        setPadding(dp(9), dp(5), dp(9), dp(8))
                        setBackgroundColor(0x99000000.toInt())
                    }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    tile.addView(thumb, LinearLayout.LayoutParams(-1, dp(132)))
                    val likes = post.optJSONArray("nexora_video_likes")
                    val count = if (likes != null && likes.length() > 0) likes.getJSONObject(0).optInt("count", 0) else 0
                    tile.addView(text("$count likes  ·  Video", 11f, 0xFFBBBBBB.toInt()))
                    row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f))
                }
                if (row.childCount == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                gridArea.addView(row)
            }
        }
        content.addView(tabs)
        content.addView(gridArea)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        renderGrid()
    }


    private fun showCommunityPosts(creatorId: String, cachedPosts: org.json.JSONArray, isOwner: Boolean) {
        val token = authPrefs.getString("access_token", null)
        fun display(posts: org.json.JSONArray) {
            val entries = Array(posts.length()) { i ->
                val p = posts.getJSONObject(i)
                p.optString("body") + "\n" + p.optString("created_at").replace("T", " ").take(16)
            }
            val builder = AlertDialog.Builder(this).setTitle("Community")
                .setItems(entries) { _, which ->
                    AlertDialog.Builder(this).setTitle("Community post")
                        .setMessage(entries[which]).setPositiveButton("Close", null).show()
                }.setNegativeButton("Close", null)
            if (isOwner) builder.setNeutralButton("Write a post") { _, _ -> composeCommunityPost(creatorId) }
            if (posts.length() == 0) builder.setMessage("No community posts yet.")
            builder.show()
        }
        if (token.isNullOrBlank()) {
            display(cachedPosts)
            return
        }
        Thread {
            try {
                val fresh = SupabaseClient.fetchCommunityPosts(creatorId, token)
                runOnUiThread { display(fresh) }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Community could not load: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                    display(cachedPosts)
                }
            }
        }.start()
    }

    private fun composeCommunityPost(creatorId: String) {
        val token = authPrefs.getString("access_token", null)
        if (token.isNullOrBlank()) {
            showAccountDialog()
            return
        }
        val editor = EditText(this).apply {
            hint = "Share an update with your community"
            minLines = 4
            maxLines = 8
            setPadding(24, 16, 24, 16)
        }
        val dialog = AlertDialog.Builder(this).setTitle("Create community post")
            .setView(editor).setPositiveButton("Publish", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val body = editor.text.toString().trim()
                if (body.isBlank()) { editor.error = "Write something first"; return@setOnClickListener }
                val userId = authPrefs.getString("user_id", null)
                if (userId != creatorId) { Toast.makeText(this, "Only the channel owner can publish here.", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                Thread {
                    try {
                        SupabaseClient.addCommunityPost(creatorId, token, body)
                        runOnUiThread {
                            dialog.dismiss()
                            Toast.makeText(this, "Community post published.", Toast.LENGTH_SHORT).show()
                            openCreatorProfile(creatorId)
                        }
                    } catch (e: Exception) {
                        runOnUiThread { Toast.makeText(this, "Post failed: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show() }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    private fun showCreatorMonetization(creatorId: String, displayName: String, username: String) {
        val token = authPrefs.getString("access_token", null)
        if (token.isNullOrBlank() || authPrefs.getString("user_id", null) != creatorId) {
            Toast.makeText(this, "Sign in to manage your creator rewards.", Toast.LENGTH_SHORT).show()
            return
        }
        val page = 0xFF080D17.toInt()
        val panel = 0xFF121B2A.toInt()
        val muted = 0xFF9AA9BC.toInt()
        fun panelBackground() = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(17).toFloat()
            setColor(panel)
            setStroke(dp(1), 0xFF263B58.toInt())
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(page) }
        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        toolbar.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = panelBackground(); setOnClickListener { openCreatorProfile(creatorId) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(13) })
        toolbar.addView(text("CREATOR STUDIO\nMonetization & rewards", 19f, Color.WHITE, true))
        root.addView(toolbar)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(17), dp(5), dp(17), dp(28)) }
        content.addView(text(displayName, 21f, Color.WHITE, true))
        content.addView(text("@$username  ·  JIKZO Creator Partner Program", 12f, muted).apply { setPadding(0, dp(4), 0, dp(16)) })
        val status = text("Loading your eligibility…", 13f, 0xFFD8E7FA.toInt())
        val metrics = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        content.addView(metrics)
        val rules = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBackground()
            setPadding(dp(15), dp(15), dp(15), dp(15))
            addView(text("HOW TO QUALIFY", 10f, 0xFF91A9C9.toInt(), true))
            addView(text("Route A: 1,000 subscribers.\nOR\nRoute B: 500 subscribers plus 1,000,000 total views OR 1,000,000 unique signed-in viewers.\n\nBoth routes also require applause on at least 10 different public videos during the previous 30 days.", 13f, 0xFFD0D9E7.toInt()).apply { setPadding(0, dp(9), 0, 0) })
        }
        content.addView(rules, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(12) })
        val apply = channelButton("Apply to become a JIKZO Creator Partner").apply { isEnabled = false; alpha = 0.55f }
        content.addView(apply, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(10) })
        val review = channelButton("Owner review dashboard").apply { visibility = View.GONE }
        content.addView(review, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        Thread {
            try {
                val eligibility = SupabaseClient.fetchMyCreatorEligibility(token)
                val application = SupabaseClient.fetchMyCreatorApplication(token)
                val isAdmin = SupabaseClient.isMonetizationAdmin(token)
                runOnUiThread {
                    val subscribers = eligibility.optLong("subscriber_count")
                    val views = eligibility.optLong("total_views")
                    val unique = eligibility.optLong("unique_viewers")
                    val applauded = eligibility.optLong("applauded_videos_30d")
                    val eligible = eligibility.optBoolean("eligible")
                    val route = when {
                        eligibility.optBoolean("route_a_qualified") -> "Route A — 1,000 subscribers"
                        eligibility.optBoolean("route_b_qualified") -> "Route B — audience threshold met"
                        else -> "Audience threshold not met yet"
                    }
                    status.text = if (eligible) "You meet the audience and applause requirements." else "Keep growing — your progress is shown below."
                    metrics.removeAllViews()
                    listOf(
                        "Subscribers" to subscribers.toString(),
                        "Total video views" to String.format("%,d", views),
                        "Unique signed-in viewers" to String.format("%,d", unique),
                        "Different videos applauded (last 30 days)" to "$applauded / 10",
                        "Qualification route" to route
                    ).forEach { item ->
                        val card = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            background = panelBackground()
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            addView(text(item.first, 11f, muted, true))
                            addView(text(item.second, 17f, Color.WHITE, true).apply { setPadding(0, dp(4), 0, 0) })
                        }
                        metrics.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    }
                    val appStatus = application?.optString("status").orEmpty()
                    when (appStatus) {
                        "pending" -> { apply.text = "Application submitted — awaiting review"; apply.isEnabled = false; apply.alpha = 0.65f }
                        "approved" -> { apply.text = "Creator Partner application approved"; apply.isEnabled = false; apply.alpha = 0.65f }
                        "suspended" -> { apply.text = "Creator Partner status suspended"; apply.isEnabled = false; apply.alpha = 0.65f }
                        else -> {
                            apply.text = if (appStatus == "rejected") "Reapply for Creator Partner" else "Apply to become a JIKZO Creator Partner"
                            apply.isEnabled = eligible
                            apply.alpha = if (eligible) 1f else 0.55f
                        }
                    }
                    apply.setOnClickListener {
                        apply.isEnabled = false
                        Thread {
                            try {
                                SupabaseClient.applyForCreatorMonetization(token)
                                runOnUiThread {
                                    apply.text = "Application submitted — awaiting review"
                                    Toast.makeText(this, "Your application was submitted.", Toast.LENGTH_LONG).show()
                                }
                            } catch (e: Exception) {
                                runOnUiThread {
                                    apply.isEnabled = eligible
                                    Toast.makeText(this, "Application failed: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                                }
                            }
                        }.start()
                    }
                    if (isAdmin) {
                        review.visibility = View.VISIBLE
                        review.setOnClickListener { showCreatorApplicationReview(creatorId, displayName, username) }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Couldn't load eligibility. The JIKZO rewards SQL migration may not be installed yet."
                    Toast.makeText(this, e.message ?: "Creator eligibility unavailable", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun showCreatorApplicationReview(creatorId: String, displayName: String, username: String) {
        val token = authPrefs.getString("access_token", null) ?: return
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF080D17.toInt()) }
        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        toolbar.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setOnClickListener { showCreatorMonetization(creatorId, displayName, username) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        toolbar.addView(text("CREATOR APPLICATIONS", 16f, Color.WHITE, true).apply { setPadding(dp(12), 0, 0, 0) })
        root.addView(toolbar)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(content) })
        setContentView(root)
        fun loadApplications() {
            content.removeAllViews()
            content.addView(text("Loading pending applications…", 13f, 0xFFB8C7DA.toInt()))
            Thread {
                try {
                    val rows = SupabaseClient.fetchPendingCreatorApplications(token)
                    runOnUiThread {
                        content.removeAllViews()
                        if (rows.length() == 0) content.addView(text("No pending creator applications.", 14f, 0xFFB8C7DA.toInt()))
                        for (i in 0 until rows.length()) {
                            val item = rows.getJSONObject(i)
                            val applicationId = item.optString("id")
                            val applicantId = item.optString("creator_id")
                            val route = item.optString("qualification_route").replace('_', ' ')
                            val card = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                background = android.graphics.drawable.GradientDrawable().apply {
                                    cornerRadius = dp(16).toFloat(); setColor(0xFF121B2A.toInt()); setStroke(dp(1), 0xFF263B58.toInt())
                                }
                                setPadding(dp(14), dp(13), dp(14), dp(13))
                                addView(text("Pending Creator Partner application", 14f, Color.WHITE, true))
                                addView(text("Creator ID: " + applicantId.take(8) + "…", 11f, 0xFF9AA9BC.toInt()).apply { setPadding(0, dp(5), 0, 0) })
                                addView(text("Qualification: $route", 12f, 0xFFD0D9E7.toInt()).apply { setPadding(0, dp(4), 0, dp(10)) })
                                val buttons = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                                fun addDecision(label: String, decision: String) {
                                    val button = channelButton(label)
                                    button.setOnClickListener {
                                        val note = EditText(this@MainActivity).apply { hint = "Optional note to creator" }
                                        AlertDialog.Builder(this@MainActivity).setTitle("$label application").setView(note)
                                            .setNegativeButton("Cancel", null)
                                            .setPositiveButton("Confirm") { _, _ ->
                                                Thread {
                                                    try {
                                                        SupabaseClient.reviewCreatorApplication(applicationId, decision, note.text.toString(), token)
                                                        runOnUiThread { Toast.makeText(this@MainActivity, "Application $decision.", Toast.LENGTH_SHORT).show(); loadApplications() }
                                                    } catch (e: Exception) {
                                                        runOnUiThread { Toast.makeText(this@MainActivity, e.message ?: "Review failed", Toast.LENGTH_LONG).show() }
                                                    }
                                                }.start()
                                            }.show()
                                    }
                                    buttons.addView(button, LinearLayout.LayoutParams(0, dp(43), 1f).apply { marginEnd = dp(6) })
                                }
                                addDecision("Approve", "approved")
                                addDecision("Reject", "rejected")
                                addView(buttons)
                            }
                            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        content.removeAllViews()
                        content.addView(text("Could not load applications. Check that this account has the JIKZO monetization admin grant.", 13f, 0xFFFFB4A8.toInt()))
                        content.addView(text(e.message ?: "Review access unavailable", 11f, 0xFF9AA9BC.toInt()))
                    }
                }
            }.start()
        }
        loadApplications()
    }

    private fun channelButton(label: String): TextView = TextView(this).apply {
        text = label; textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD); setBackgroundColor(0xFF303030.toInt()); isClickable = true
    }

    private fun showChannelAnalytics(
        displayName: String,
        username: String,
        posts: org.json.JSONArray,
        videoCount: Int,
        followerCount: Int,
        viewCount: Int
    ) {
        val bg = 0xFF0F0F0F.toInt()
        val panel = 0xFF111D2E.toInt()
        fun card(label: String, value: String, note: String): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(14), dp(15), dp(14))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(17).toFloat()
                    setColor(panel)
                    setStroke(dp(1), 0xFF263B58.toInt())
                }
                addView(text(label.uppercase(), 10f, 0xFF91A9C9.toInt(), true))
                addView(text(value, 25f, Color.WHITE, true).apply { setPadding(0, dp(6), 0, dp(3)) })
                addView(text(note, 11f, 0xFFAAAAAA.toInt()))
            }
        }
        var totalLikes = 0
        val recent = mutableListOf<Pair<String, Int>>()
        for (i in 0 until posts.length()) {
            val post = posts.optJSONObject(i) ?: continue
            val likes = post.optJSONArray("nexora_video_likes")
            val count = if (likes != null && likes.length() > 0) likes.optJSONObject(0)?.optInt("count", 0) ?: 0 else 0
            totalLikes += count
            recent.add(Pair(post.optString("title", "Untitled video"), count))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(12))
            setBackgroundColor(bg)
        }
        root.addView(text("CREATOR STUDIO  /  ANALYTICS", 10f, 0xFF8FB9F5.toInt(), true).apply { letterSpacing = 0.1f })
        root.addView(text(displayName, 23f, Color.WHITE, true).apply { setPadding(0, dp(7), 0, dp(2)) })
        root.addView(text("@$username  ·  Channel performance", 12f, 0xFFAAAAAA.toInt()).apply { setPadding(0, 0, 0, dp(16)) })
        val grid = android.widget.GridLayout(this).apply { columnCount = 2; useDefaultMargins = false }
        val metrics = listOf(
            card("Followers", followerCount.toString(), "People following your channel"),
            card("Published", videoCount.toString(), "Public videos and Shorts"),
            card("Total likes", totalLikes.toString(), "Likes across loaded uploads"),
            card("Video plays", viewCount.toString(), "Recorded plays in JIKZO")
        )
        metrics.forEachIndexed { index, metric ->
            val params = android.widget.GridLayout.LayoutParams().apply {
                width = 0
                height = -2
                columnSpec = android.widget.GridLayout.spec(index % 2, 1f)
                rowSpec = android.widget.GridLayout.spec(index / 2)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            grid.addView(metric, params)
        }
        root.addView(grid)
        root.addView(text("RECENT UPLOADS", 10f, 0xFF91A9C9.toInt(), true).apply {
            letterSpacing = 0.1f
            setPadding(0, dp(20), 0, dp(9))
        })
        if (recent.isEmpty()) {
            root.addView(text("Your video performance will appear here after you publish.", 13f, 0xFFAAAAAA.toInt()))
        } else {
            recent.take(5).forEachIndexed { index, item ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(11), dp(12), dp(11))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(0xFF0D1726.toInt())
                    }
                    addView(text((index + 1).toString().padStart(2, '0'), 11f, 0xFF7FADEB.toInt(), true))
                    addView(text(item.first, 13f, Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(10), 0, dp(8), 0) },
                        LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text("♥  " + item.second, 12f, 0xFFB9CBE2.toInt(), true))
                }
                root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }
        val scroll = ScrollView(this).apply { addView(root) }
        val dialog = AlertDialog.Builder(this).setView(scroll).setPositiveButton("Done", null).create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(bg)
            setStroke(dp(1), 0xFF263B58.toInt())
        })
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(0xFF91BFFF.toInt())
    }

    private fun editCreatorProfile(profile: org.json.JSONObject) {
        val bg = 0xFF0F0F0F.toInt()
        val panel = 0xFF0D1726.toInt()
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            return EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                setTextColor(Color.WHITE)
                setHintTextColor(0xFF888888.toInt())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                if (multiline) { minLines = 3; maxLines = 5 } else setSingleLine(true)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(13).toFloat()
                    setColor(panel)
                    setStroke(dp(1), 0xFF2A3B55.toInt())
                }
            }
        }
        val username = field("Username", profile.optString("username"))
        val display = field("Channel display name", profile.optString("display_name"))
        val bio = field("Tell viewers about your channel", profile.optString("bio"), true)
        val avatarPick = channelButton("＋  Change profile picture")
        val coverPick = channelButton("▧  Change cover photo")
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(text("CHANNEL ART", 10f, 0xFF91B9F0.toInt(), true).apply { letterSpacing = 0.1f })
            addView(avatarPick, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(9) })
            addView(coverPick, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
            addView(text("CHANNEL IDENTITY", 10f, 0xFF91B9F0.toInt(), true).apply { setPadding(0, dp(17), 0, 0) })
            addView(username, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
            addView(text("DISPLAY NAME", 10f, 0xFF91B9F0.toInt(), true).apply { setPadding(0, dp(16), 0, 0) })
            addView(display, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
            addView(text("CHANNEL DESCRIPTION", 10f, 0xFF91B9F0.toInt(), true).apply { setPadding(0, dp(16), 0, 0) })
            addView(bio, LinearLayout.LayoutParams(-1, dp(112)).apply { topMargin = dp(8) })
            addView(text("Your username must be 3–24 characters: letters, numbers or underscores.", 11f, 0xFF91A3BC.toInt()).apply { setPadding(0, dp(12), 0, 0) })
        }
        avatarPick.setOnClickListener { pickCreatorImage(101) }
        coverPick.setOnClickListener { pickCreatorImage(102) }
        val dialog = AlertDialog.Builder(this).setTitle("Customize your channel").setView(form)
            .setPositiveButton("Save changes", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val u = username.text.toString().trim().lowercase()
                val d = display.text.toString().trim()
                if (!u.matches(Regex("[a-z0-9_]{3,24}"))) { username.error = "Use 3–24 letters, numbers or _"; return@setOnClickListener }
                if (d.isBlank()) { display.error = "Enter a channel name"; return@setOnClickListener }
                val access = authPrefs.getString("access_token", null)
                val id = authPrefs.getString("user_id", null)
                if (access.isNullOrBlank() || id.isNullOrBlank()) return@setOnClickListener
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                Thread {
                    try {
                        SupabaseClient.updateCreatorProfile(id, access, u, d, bio.text.toString().trim())
                        runOnUiThread {
                            dialog.dismiss()
                            Toast.makeText(this, "Channel updated.", Toast.LENGTH_SHORT).show()
                            openCreatorProfile(id)
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            Toast.makeText(this, "Could not update channel: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(bg)
            setStroke(dp(1), 0xFF263B58.toInt())
        })
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(0xFF91BFFF.toInt())
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(0xFFAAAAAA.toInt())
    }

    private fun loadCreatorFeed(creatorId: String) {
        val token = authPrefs.getString("access_token", null)
        Thread {
            try {
                val rows = SupabaseClient.fetchCreatorVideos(creatorId, token)
                val profiles = SupabaseClient.fetchCreatorProfiles(token)
                var name = "@Creator"
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    if (p.optString("id") == creatorId) name = "@" + p.optString("username")
                }
                val result = mutableListOf<VideoPost>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val url = row.optString("video_url")
                    if (url.startsWith("https://")) {
                        val likes = row.optJSONArray("nexora_video_likes")
                        val count = if (likes != null && likes.length() > 0) likes.getJSONObject(0).optInt("count", 0) else 0
                        result.add(VideoPost(row.optString("title"), name, row.optString("description"), url, count.toString(), row.optString("id"), count, creatorId, row.optString("thumbnail_url").takeIf { it.startsWith("https://") }, row.optString("video_type", "video")))
                    }
                }
                runOnUiThread {
                    videos = result
                    videoAdapter.notifyDataSetChanged()
                    pager.setCurrentItem(0, false)
                    if (result.isNotEmpty()) playVideo(0) else Toast.makeText(this, "This creator hasn't uploaded videos yet.", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Creator videos: " + (e.message ?: "Try again"), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun showAccountDialog() {
        isHomeFeed = false

        var createAccount = false
        var passwordVisible = false

        val page = 0xFF070B14.toInt()
        val panel = 0xFF101A2B.toInt()
        val fieldColor = 0xFF0B1422.toInt()
        val muted = 0xFF9AABC2.toInt()
        val accent = 0xFF438DFF.toInt()

        fun surface(color: Int, radius: Int, stroke: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(radius).toFloat()
                setColor(color)
                if (stroke != 0) setStroke(dp(1), stroke)
            }

        val root = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF101F39.toInt(), page, 0xFF080D18.toInt())
            )
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(20), dp(24), dp(30))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "‹  Back"
            textSize = 14f
            setTextColor(0xFFB8D3FF.toInt())
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(16), dp(10))
            setOnClickListener { showFeed() }
        }
        topBar.addView(back, LinearLayout.LayoutParams(0, dp(44), 1f))
        topBar.addView(text("SECURE ACCOUNT", 10f, 0xFF7894BA.toInt(), true).apply {
            letterSpacing = 0.13f
            gravity = Gravity.CENTER_VERTICAL
        })
        content.addView(topBar, LinearLayout.LayoutParams(-1, dp(48)))

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(26), dp(12), dp(24))
        }
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val mark = TextView(this).apply {
            text = "JB"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF61B2FF.toInt(), 0xFF2456D8.toInt())
            ).apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(17).toFloat()
                setStroke(dp(1), 0xFF8AC8FF.toInt())
            }
            elevation = dp(8).toFloat()
        }
        brandRow.addView(mark, LinearLayout.LayoutParams(dp(54), dp(54)))
        val brandWords = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), 0, 0, 0)
            addView(text("JIKZO", 23f, Color.WHITE, true))
            addView(text("VIDEO  •  JB CREATION", 9f, 0xFF8EACD5.toInt(), true).apply {
                letterSpacing = 0.15f
            })
        }
        brandRow.addView(brandWords)
        hero.addView(brandRow)
        hero.addView(text("Your world. Your creators.", 23f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(27), 0, dp(8))
        })
        hero.addView(text("One JIKZO account brings your video community together.", 13f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(5), 0, dp(5), 0)
        })
        content.addView(hero, LinearLayout.LayoutParams(-1, -2))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(21), dp(22), dp(21), dp(21))
            background = surface(panel, 24, 0xFF263B59.toInt())
            elevation = dp(8).toFloat()
        }

        val heading = text("Welcome back", 22f, Color.WHITE, true)
        card.addView(heading)
        val subheading = text(
            "Sign in with the JIKZO account you already use.",
            13f, muted
        ).apply { setPadding(0, dp(7), 0, dp(21)) }
        card.addView(subheading)

        fun addFieldLabel(value: String): TextView {
            val label = text(value, 10f, 0xFFB9CBE3.toInt(), true).apply {
                letterSpacing = 0.10f
                setPadding(dp(1), dp(5), 0, dp(8))
            }
            card.addView(label)
            return label
        }

        fun makeField(hintText: String, type: Int): EditText =
            EditText(this).apply {
                hint = hintText
                setHintTextColor(0xFF71839D.toInt())
                setTextColor(Color.WHITE)
                textSize = 15f
                inputType = type
                setSingleLine(true)
                setPadding(dp(15), 0, dp(15), 0)
                background = surface(fieldColor, 14, 0xFF2A405F.toInt())
            }

        addFieldLabel("EMAIL ADDRESS")
        val emailInput = makeField(
            "name@example.com",
            android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        ).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
        }
        card.addView(emailInput, LinearLayout.LayoutParams(-1, dp(56)))

        val displayNameLabel = addFieldLabel("DISPLAY NAME").apply { visibility = View.GONE }
        val displayNameInput = makeField(
            "How people see you",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        ).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
            visibility = View.GONE
        }
        card.addView(displayNameInput, LinearLayout.LayoutParams(-1, dp(56)).apply {
            topMargin = dp(7)
        })

        val usernameLabel = addFieldLabel("USERNAME").apply { visibility = View.GONE }
        val usernameInput = makeField(
            "Choose a unique username",
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        ).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
            setTextColor(0xFF8FC2FF.toInt())
            visibility = View.GONE
        }
        card.addView(usernameInput, LinearLayout.LayoutParams(-1, dp(56)).apply {
            topMargin = dp(7)
        })

        addFieldLabel("PASSWORD")
        val passwordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = surface(fieldColor, 14, 0xFF2A405F.toInt())
        }
        val passwordInput = EditText(this).apply {
            hint = "Enter your password"
            setHintTextColor(0xFF71839D.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setPadding(dp(15), 0, dp(6), 0)
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        passwordRow.addView(passwordInput, LinearLayout.LayoutParams(0, -1, 1f))
        val eye = TextView(this).apply {
            text = "SHOW"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF78B6FF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(15), 0)
            setOnClickListener {
                passwordVisible = !passwordVisible
                passwordInput.transformationMethod = if (passwordVisible)
                    android.text.method.HideReturnsTransformationMethod.getInstance()
                else android.text.method.PasswordTransformationMethod.getInstance()
                passwordInput.setSelection(passwordInput.text.length)
                text = if (passwordVisible) "HIDE" else "SHOW"
            }
        }
        passwordRow.addView(eye, LinearLayout.LayoutParams(-2, -1))
        card.addView(passwordRow, LinearLayout.LayoutParams(-1, dp(56)))

        val primary = TextView(this).apply {
            text = "Sign in"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF398DFF.toInt(), 0xFF245DDA.toInt())
            ).apply { cornerRadius = dp(15).toFloat() }
            elevation = dp(3).toFloat()
            setOnClickListener {
                submitAuth(
                    emailInput.text.toString().trim(),
                    passwordInput.text.toString(),
                    createAccount,
                    usernameInput.text.toString().trim(),
                    displayNameInput.text.toString().trim()
                )
            }
        }
        card.addView(primary, LinearLayout.LayoutParams(-1, dp(55)).apply {
            topMargin = dp(22)
        })

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(2))
        }
        val switchPrompt = text("New to JIKZO? ", 13f, muted)
        val switchAction = text("Create account", 13f, 0xFF78B6FF.toInt(), true)
        switchAction.setOnClickListener {
            createAccount = !createAccount
            heading.text = if (createAccount) "Create your account" else "Welcome back"
            subheading.text = if (createAccount)
                "Create your JIKZO account to publish and follow creators."
            else "Sign in with the JIKZO account you already use."
            primary.text = if (createAccount) "Create account" else "Sign in"
            displayNameLabel.visibility = if (createAccount) View.VISIBLE else View.GONE
            displayNameInput.visibility = if (createAccount) View.VISIBLE else View.GONE
            usernameLabel.visibility = if (createAccount) View.VISIBLE else View.GONE
            usernameInput.visibility = if (createAccount) View.VISIBLE else View.GONE
            switchPrompt.text = if (createAccount) "Already a member? " else "New to JIKZO? "
            switchAction.text = if (createAccount) "Sign in" else "Create account"
        }
        switchRow.addView(switchPrompt)
        switchRow.addView(switchAction)
        card.addView(switchRow)

        content.addView(card, LinearLayout.LayoutParams(-1, -2))
        content.addView(text(
            "Your existing JIKZO / JIKZO account works here. No second account needed.",
            12f, 0xFF8297B5.toInt()
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(20), dp(12), 0)
        })
        scroll.addView(content)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun submitAuth(
        email: String,
        password: String,
        createAccount: Boolean,
        username: String = "",
        displayName: String = ""
    ) {
        if (email.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() || password.length < 6) {
            Toast.makeText(this, "Enter a valid email and a password of at least 6 characters.", Toast.LENGTH_LONG).show()
            return
        }
        if (createAccount) {
            if (!username.matches(Regex("[A-Za-z0-9_]{3,20}"))) {
                Toast.makeText(this, "Username must be 3–20 characters: letters, numbers or underscores.", Toast.LENGTH_LONG).show()
                return
            }
            if (displayName.isBlank() || displayName.length > 40) {
                Toast.makeText(this, "Enter a display name (up to 40 characters).", Toast.LENGTH_LONG).show()
                return
            }
        }
        Toast.makeText(this, if (createAccount) "Creating account…" else "Signing in…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val result = if (createAccount) SupabaseClient.signUp(email, password)
                    else SupabaseClient.signIn(email, password)
                if (!result.accessToken.isNullOrBlank()) {
                    val signedInUserId = result.userId
                    if (!signedInUserId.isNullOrBlank()) {
                        if (createAccount) {
                            SupabaseClient.updateNewCreatorIdentity(
                                signedInUserId, result.accessToken, username, displayName
                            )
                        } else {
                            val pendingUsername = authPrefs.getString("pending_username", null)
                            val pendingDisplayName = authPrefs.getString("pending_display_name", null)
                            if (!pendingUsername.isNullOrBlank() && !pendingDisplayName.isNullOrBlank()) {
                                SupabaseClient.updateNewCreatorIdentity(
                                    signedInUserId, result.accessToken, pendingUsername, pendingDisplayName
                                )
                                authPrefs.edit().remove("pending_username")
                                    .remove("pending_display_name").apply()
                            }
                        }
                    }
                    runOnUiThread {
                        authPrefs.edit()
                            .putString("access_token", result.accessToken)
                            .putString("refresh_token", result.refreshToken)
                            .putString("user_id", result.userId)
                            .putString("email", result.email ?: email)
                            .apply()
                        Toast.makeText(this, "Welcome to JIKZO Video!", Toast.LENGTH_LONG).show()
                        if (!signedInUserId.isNullOrBlank()) openCreatorProfile(signedInUserId)
                    }
                } else if (createAccount) {
                    authPrefs.edit()
                        .putString("pending_username", username)
                        .putString("pending_display_name", displayName)
                        .apply()
                    runOnUiThread {
                        AlertDialog.Builder(this)
                            .setTitle("Check your email")
                            .setMessage("Your account was created. Confirm your email, then return here and sign in. Your chosen username and display name will be saved when you sign in on this device.")
                            .setPositiveButton("OK", null).show()
                    }
                } else {
                    runOnUiThread {
                        Toast.makeText(this, "Sign-in did not return a session. Check email confirmation in Supabase.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Account connection")
                        .setMessage(e.message ?: "Could not connect. Check your internet and Supabase Auth settings.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun showSettings() {
        isHomeFeed = false

        val page = 0xFF080D17.toInt()
        val panel = 0xFF121B2A.toInt()
        val muted = 0xFF9AA9BC.toInt()
        val accent = 0xFF438DFF.toInt()
        window.statusBarColor = page
        window.navigationBarColor = page
        fun surface(fill: Int, radius: Int, stroke: Int = 0) =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(fill)
                if (stroke != 0) setStroke(dp(1), stroke)
            }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(17), dp(12), dp(18), dp(13))
        }
        toolbar.addView(TextView(this).apply {
            text = "‹"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = surface(panel, 15, 0xFF293B55.toInt())
            setOnClickListener { showFeed() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(14) })
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("PREFERENCES", 9f, 0xFF78AFFF.toInt(), true).apply { letterSpacing = 0.18f })
            addView(text("Settings", 23f, Color.WHITE, true))
        }
        toolbar.addView(heading)
        root.addView(toolbar)

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(17), dp(5), dp(17), dp(30))
        }
        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF19345A.toInt(), 0xFF121B2A.toInt())
            ).apply {
                cornerRadius = dp(23).toFloat()
                setStroke(dp(1), 0xFF315681.toInt())
            }
            setPadding(dp(19), dp(19), dp(19), dp(19))
            addView(text("MAKE JIKZO YOURS", 10f, 0xFF9CC6FF.toInt(), true).apply {
                letterSpacing = 0.14f
            })
            addView(text("Your viewing, your way.", 20f, Color.WHITE, true).apply {
                setPadding(0, dp(7), 0, dp(5))
            })
            addView(text("Control playback, data usage and your account from one place.",
                12f, 0xFFC2D1E4.toInt()))
        }
        content.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(17) })

        fun section(title: String, subtitle: String? = null) {
            content.addView(text(title, 16f, Color.WHITE, true).apply {
                setPadding(dp(2), dp(13), 0, dp(5))
            })
            if (!subtitle.isNullOrBlank()) content.addView(text(subtitle, 12f, muted).apply {
                setPadding(dp(2), 0, 0, dp(10))
            })
        }
        fun settingRow(title: String, subtitle: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = surface(panel, 17, 0xFF26384F.toInt())
                setPadding(dp(15), dp(13), dp(12), dp(13))
            }
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 14f, Color.WHITE, true))
                addView(text(subtitle, 11f, muted).apply { setPadding(0, dp(4), 0, 0) })
            }
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(android.widget.Switch(this).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, value -> onChanged(value) }
                buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }

        section("Playback", "Choose how videos behave on this device.")
        settingRow("Autoplay videos", "Continue to the next video automatically.", autoplay) {
            autoplay = it
            prefs.edit().putBoolean("autoplay", it).apply()
            if (it && ::player.isInitialized) player.play() else if (::player.isInitialized) player.pause()
        }
        settingRow("Loop current video", "Repeat the video when it finishes.", loopVideo) {
            loopVideo = it
            prefs.edit().putBoolean("loop_video", it).apply()
            applyPlaybackPreferences()
        }
        settingRow("Data saver", "Limit playback quality to 480p when supported.", dataSaver) {
            dataSaver = it
            prefs.edit().putBoolean("data_saver", it).apply()
            applyPlaybackPreferences()
        }

        section("Discover", "Free YouTube playlists — no API key or billing account.")
        val playlistButton = channelButton("▶  Manage free video playlists")
        playlistButton.background = surface(panel, 16, 0xFF304A6B.toInt())
        playlistButton.setTextColor(0xFFE8F1FF.toInt())
        playlistButton.setOnClickListener { showPlaylistHub() }
        content.addView(playlistButton, LinearLayout.LayoutParams(-1, dp(51)).apply { bottomMargin = dp(9) })

        section("Account", "Manage your JIKZO identity.")
        val account = channelButton("Manage account  ›").apply {
            background = surface(panel, 16, 0xFF26384F.toInt())
            setOnClickListener { showAccountDialog() }
        }
        content.addView(account, LinearLayout.LayoutParams(-1, dp(51)).apply { bottomMargin = dp(9) })

        section("About JIKZO")
        val about = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = surface(panel, 18, 0xFF26384F.toInt())
            setPadding(dp(16), dp(15), dp(16), dp(15))
            addView(text("JIKZO Video", 16f, Color.WHITE, true))
            addView(text("JB Creation  ·  Your world. Your creators.", 12f, 0xFF9FC5F8.toInt()).apply {
                setPadding(0, dp(4), 0, dp(8))
            })
            addView(text("Only videos published by creators appear in your feed. No demo clips are mixed in.",
                11f, muted))
        }
        content.addView(about, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun savedPlaylists(): org.json.JSONArray {
        return try { org.json.JSONArray(prefs.getString("youtube_playlists", "[]") ?: "[]") }
        catch (_: Exception) { org.json.JSONArray() }
    }

    private fun savePlaylist(title: String, rawUrl: String) {
        val id = Regex("(?:[?&]list=|youtu\\.be/)([A-Za-z0-9_-]+)").find(rawUrl)?.groupValues?.getOrNull(1)
            ?: rawUrl.trim().takeIf { it.matches(Regex("[A-Za-z0-9_-]{10,}")) }
        if (id.isNullOrBlank()) {
            Toast.makeText(this, "Paste a valid public YouTube playlist URL or playlist ID.", Toast.LENGTH_LONG).show()
            return
        }
        val items = savedPlaylists()
        if ((0 until items.length()).any { items.optJSONObject(it)?.optString("id") == id }) {
            Toast.makeText(this, "That playlist is already saved.", Toast.LENGTH_SHORT).show()
            return
        }
        items.put(org.json.JSONObject().put("id", id).put("title", title.ifBlank { "YouTube playlist" }))
        prefs.edit().putString("youtube_playlists", items.toString()).apply()
        showPlaylistHub()
    }

    private fun showPlaylistHub() {
        isHomeFeed = false
        if (::player.isInitialized) player.pause()
        val page = 0xFF080D17.toInt()
        val panel = 0xFF121B2A.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(Color.WHITE)
            setOnClickListener { showFeed() }
        }, LinearLayout.LayoutParams(dp(42), dp(48)))
        top.addView(text("FREE VIDEO PLAYLISTS", 17f, Color.WHITE, true))
        root.addView(top)
        root.addView(text("Add a public YouTube playlist once. Its videos stream from YouTube inside JIKZO; they are not copied to JIKZO storage.",
            12f, 0xFF9AA9BC.toInt()).apply { setPadding(0, dp(8), 0, dp(16)) })
        val add = channelButton("＋  Add playlist link").apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(15).toFloat(); setColor(0xFF245DB7.toInt())
            }
            setTextColor(Color.WHITE)
            setOnClickListener {
                val fields = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), 0)
                }
                val name = EditText(this@MainActivity).apply {
                    hint = "Category / playlist name (e.g. Anime)"
                    setTextColor(Color.WHITE); setHintTextColor(0xFF888888.toInt())
                }
                val url = EditText(this@MainActivity).apply {
                    hint = "Paste YouTube playlist URL"
                    setTextColor(Color.WHITE); setHintTextColor(0xFF888888.toInt())
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                }
                fields.addView(name); fields.addView(url)
                AlertDialog.Builder(this@MainActivity).setTitle("Add a playlist")
                    .setMessage("Use a public playlist with embedding enabled.")
                    .setView(fields)
                    .setPositiveButton("Save") { _, _ -> savePlaylist(name.text.toString().trim(), url.text.toString().trim()) }
                    .setNegativeButton("Cancel", null).show()
            }
        }
        root.addView(add, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(14) })
        val list = savedPlaylists()
        if (list.length() == 0) {
            root.addView(text("Your playlist library is empty.", 16f, Color.WHITE, true).apply {
                setPadding(0, dp(24), 0, dp(5))
            })
            root.addView(text("Add an official anime, gaming or entertainment playlist to get started. You only add the playlist link, not every video.",
                12f, 0xFF9AA9BC.toInt()))
        } else {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val title = item.optString("title", "YouTube playlist")
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(15).toFloat(); setColor(panel); setStroke(dp(1), 0xFF293B55.toInt())
                    }
                    setPadding(dp(14), dp(12), dp(10), dp(12))
                }
                val label = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(title, 15f, Color.WHITE, true))
                    addView(text("YouTube playlist", 11f, 0xFF9AA9BC.toInt()))
                }
                row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(TextView(this).apply {
                    text = "▶ WATCH"; textSize = 11f; setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFF78AFFF.toInt()); setPadding(dp(10), dp(10), dp(10), dp(10))
                    setOnClickListener { showPlaylistPlayer(title, id) }
                })
                row.addView(TextView(this).apply {
                    text = "✕"; textSize = 17f; setTextColor(0xFFFF8C8C.toInt())
                    setPadding(dp(10), dp(8), dp(6), dp(8))
                    setOnClickListener {
                        val updated = org.json.JSONArray()
                        for (j in 0 until list.length()) if (j != i) updated.put(list.getJSONObject(j))
                        prefs.edit().putString("youtube_playlists", updated.toString()).apply()
                        showPlaylistHub()
                    }
                })
                root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
            }
        }
        setContentView(root)
    }

    private fun showPlaylistPlayer(title: String, playlistId: String) {
        isHomeFeed = false
        if (::player.isInitialized) player.pause()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF080D17.toInt()) }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(10), dp(15), dp(10))
        }
        bar.addView(TextView(this).apply {
            text = "‹"; textSize = 30f; setTextColor(Color.WHITE)
            setOnClickListener { showPlaylistHub() }
        }, LinearLayout.LayoutParams(dp(42), dp(48)))
        bar.addView(text(title, 17f, Color.WHITE, true))
        root.addView(bar)
        val web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadsImagesAutomatically = true
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            val cookies = CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            cookies.setAcceptThirdPartyCookies(this, true)
            // Load the YouTube player as the top-level page. This avoids iframe
            // sizing/origin problems that can leave the playlist visible but inert.
            loadUrl("https://www.youtube-nocookie.com/embed/videoseries?list=$playlistId&playsinline=1&rel=0")
        }
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun applyPlaybackPreferences() {
        if (!::player.isInitialized) return
        player.repeatMode = if (loopVideo) ExoPlayer.REPEAT_MODE_ONE else ExoPlayer.REPEAT_MODE_OFF
        val builder = player.trackSelectionParameters.buildUpon()
        if (dataSaver) builder.setMaxVideoSize(480, 854)
        else builder.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
        player.trackSelectionParameters = builder.build()
    }

    override fun onPause() {
        super.onPause()
        if (::player.isInitialized) {
            // Remember the user's actual playback state. Do not restart a video
            // that they deliberately paused before leaving the app.
            resumePlaybackOnForeground = player.playWhenReady &&
                player.playbackState != Player.STATE_ENDED
            player.pause()
        }
    }

    override fun onResume() {
        super.onResume()
        if (resumePlaybackOnForeground && ::pager.isInitialized && ::player.isInitialized) {
            resumePlaybackOnForeground = false
            pager.post {
                attachPlayerToPage(pager.currentItem)
                player.play()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Only leave the app when the user is already on the Home feed.
        // Every secondary full-screen destination returns to Home instead.
        if (!isHomeFeed || watchingVideo) {
            if (::player.isInitialized) player.pause()
            watchingVideo = false
            showFeed()
            return
        }
        super.onBackPressed()
    }

    override fun onDestroy() {
        if (::player.isInitialized) player.release()
        super.onDestroy()
    }
}
