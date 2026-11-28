package com.reelcounter

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var countView: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(60, 60, 60, 60)
        }
        val title = TextView(this).apply { text = "Today's reels"; textSize = 18f; gravity = Gravity.CENTER }
        countView = TextView(this).apply { textSize = 64f; gravity = Gravity.CENTER }
        val help = TextView(this).apply {
            textSize = 14f; gravity = Gravity.CENTER
            text = "1) Open App settings > ⋮ > Allow restricted settings\n" +
                "2) Turn on Reel Counter in Accessibility\n" +
                "3) Open Instagram Reels. Drag the bubble anywhere; long-press it to reset."
        }
        val a11y = Button(this).apply {
            text = "Open Accessibility settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val info = Button(this).apply {
            text = "Open App info (restricted settings)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")))
            }
        }
        listOf(title, countView, help, a11y, info).forEach { root.addView(it) }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val p = getSharedPreferences(ReelCounterService.PREFS, MODE_PRIVATE)
        val c = if (p.getString(ReelCounterService.KEY_DATE, "") == ReelCounterService.today())
            p.getInt(ReelCounterService.KEY_COUNT, 0) else 0
        countView.text = c.toString()
    }
}
