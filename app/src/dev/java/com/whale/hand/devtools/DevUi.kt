package com.whale.hand.devtools

import android.content.Context
import android.graphics.Typeface
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

object DevUi {

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun page(activity: AppCompatActivity): LinearLayout {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 24))
        }
        val scroll = ScrollView(activity)
        scroll.addView(root)
        activity.setContentView(scroll)
        return root
    }

    fun title(activity: AppCompatActivity, parent: LinearLayout, text: String) {
        parent.addView(TextView(activity).apply {
            this.text = text
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(activity, 6), 0, dp(activity, 10))
        })
    }

    fun section(activity: AppCompatActivity, parent: LinearLayout, text: String) {
        parent.addView(TextView(activity).apply {
            this.text = text
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(activity, 16), 0, dp(activity, 6))
        })
    }

    fun row(activity: AppCompatActivity, parent: LinearLayout, title: String, caption: String, onClick: (() -> Unit)?) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12))
            setBackgroundResource(com.whale.hand.R.drawable.bg_drawer_item)
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }
        box.addView(TextView(activity).apply { text = title; textSize = 15f })
        box.addView(TextView(activity).apply {
            text = caption
            textSize = 12f
            setPadding(0, dp(activity, 2), 0, 0)
        })
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(activity, 8)
        parent.addView(box, lp)
    }

    fun text(activity: AppCompatActivity, parent: LinearLayout, content: String, size: Float = 13f) {
        parent.addView(TextView(activity).apply {
            text = content
            textSize = size
            setTextIsSelectable(true)
            setPadding(0, dp(activity, 2), 0, dp(activity, 2))
        })
    }

    fun button(activity: AppCompatActivity, parent: LinearLayout, label: String, onClick: () -> Unit): android.widget.Button {
        val b = Button(activity).apply {
            text = label
            setOnClickListener { onClick() }
        }
        parent.addView(b)
        return b
    }
}
