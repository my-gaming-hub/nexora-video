package com.nexora.video

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private val pageBackground = Color.rgb(7, 10, 20)
    private val surface = Color.rgb(17, 23, 40)
    private val blue = Color.rgb(45, 130, 255)
    private lateinit var feed: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    private fun makeText(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding(0, 6, 0, 6)
        }

    private fun showHome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pageBackground)
            setPadding(18, 18, 18, 10)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(makeText("NEXORA", 25f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(makeText("VIDEO  •  JB", 12f, blue, true))
        root.addView(header)
        root.addView(makeText("Discover. Watch. Create.", 14f, Color.LTGRAY))

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("For You", "Following", "Shorts").forEach { label ->
            val button = Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                setBackgroundColor(surface)
                setOnClickListener {
                    message(label, "The $label feed will be connected when the video backend is added.")
                }
            }
            tabs.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(3, 8, 3, 12)
            })
        }
        root.addView(tabs)

        val scroll = ScrollView(this)
        feed = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(feed)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        addCard("Welcome to Nexora Video",
            "Your new home for videos and short clips.", "NEXORA VIDEO • INTRO")
        addCard("Built for creators",
            "Long-form videos and vertical shorts in one place.", "CREATOR SPOTLIGHT")
        addCard("What's coming",
            "Accounts, channels, uploads, likes, comments and subscriptions.", "ROADMAP")

        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf("Home", "Shorts", "Create", "Profile").forEach { label ->
            val button = Button(this).apply {
                text = label
                setTextColor(if (label == "Home") blue else Color.WHITE)
                setBackgroundColor(pageBackground)
                setOnClickListener {
                    val detail = when (label) {
                        "Create" -> "Video recording and upload tools are planned for the next stage."
                        "Profile" -> "Creator profiles and channels will be added with accounts."
                        else -> "$label is part of the Nexora Video app."
                    }
                    message(label, detail)
                }
            }
            navigation.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(navigation)
        setContentView(root)
    }

    private fun addCard(title: String, description: String, tag: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surface)
            setPadding(14, 14, 14, 14)
        }
        val preview = TextView(this).apply {
            text = "▶\n\n$tag"
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(25, 42, 72))
            minHeight = 155
        }
        card.addView(preview, LinearLayout.LayoutParams(-1, -2))
        card.addView(makeText(title, 18f, Color.WHITE, true))
        card.addView(makeText(description, 13f, Color.LTGRAY))
        feed.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, 8, 0, 12)
        })
    }

    private fun message(title: String, detail: String) {
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(detail)
            .setPositiveButton("OK", null)
            .show()
    }
}
