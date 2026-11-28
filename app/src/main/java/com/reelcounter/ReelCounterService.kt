package com.reelcounter

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReelCounterService : AccessibilityService() {

    companion object {
        const val IG = "com.instagram.android"
        const val PREFS = "reel_prefs"
        const val KEY_COUNT = "count"
        const val KEY_DATE = "date"
        const val SETTLE_MS = 600L          // reel must stay put this long to count
        const val SEEN_LIMIT = 300          // remembered reels (prevents re-counting on swipe-back)
        fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private var bubble: TextView? = null
    private var attached = false
    private lateinit var params: WindowManager.LayoutParams

    private var count = 0
    private var lastKey: String? = null
    private val seen = LinkedHashSet<String>()
    private val imePackages = HashSet<String>()

    private val settle = Runnable { evaluate() }

    override fun onServiceConnected() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        loadCount()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .enabledInputMethodList.forEach { imePackages.add(it.packageName) }
        buildBubble()
    }

    private fun loadCount() {
        if (prefs.getString(KEY_DATE, "") != today()) {
            count = 0
            prefs.edit().putString(KEY_DATE, today()).putInt(KEY_COUNT, 0).apply()
        } else count = prefs.getInt(KEY_COUNT, 0)
    }

    private fun saveCount() {
        prefs.edit().putString(KEY_DATE, today()).putInt(KEY_COUNT, count).apply()
    }

    // ---------- overlay ----------
    private fun buildBubble() {
        val tv = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(36, 20, 36, 20)
            background = GradientDrawable().apply {
                cornerRadius = 100f
                setColor(0xCC000000.toInt())
            }
        }
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", 40)
            y = prefs.getInt("y", 300)
        }
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                params.x -= dx.toInt(); params.y -= dy.toInt()
                if (attached) wm.updateViewLayout(tv, params)
                prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                count = 0; seen.clear(); lastKey = null
                saveCount(); render()
                Toast.makeText(this@ReelCounterService, "Counter reset", Toast.LENGTH_SHORT).show()
            }
        })
        tv.setOnTouchListener { _, ev -> gd.onTouchEvent(ev) }
        bubble = tv
        render()
    }

    private fun render() { bubble?.text = "Reels: $count" }

    private fun showBubble() {
        val b = bubble ?: return
        if (!attached) { try { wm.addView(b, params); attached = true } catch (_: Exception) {} }
    }

    private fun hideBubble() {
        val b = bubble ?: return
        if (attached) { try { wm.removeView(b) } catch (_: Exception) {}; attached = false }
    }

    // ---------- events ----------
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg == IG) {
            showBubble()
            if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                true) {
                handler.removeCallbacks(settle)
                handler.postDelayed(settle, SETTLE_MS)
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            pkg != "com.android.systemui" && pkg != packageName && pkg !in imePackages) {
            hideBubble()
            handler.removeCallbacks(settle)
            lastKey = null
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() { hideBubble(); super.onDestroy() }

    // ---------- reel detection ----------
    private fun evaluate() {
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != IG) return
        if (prefs.getString(KEY_DATE, "") != today()) { count = 0; seen.clear(); saveCount(); render() }

        val pager = findPager(root)
        if (pager == null) { lastKey = null; return }   // not on the Reels screen

        val pagerRect = Rect().also { pager.getBoundsInScreen(it) }
        if (pagerRect.height() <= 0) return

        // pick the page that fills the pager; must be (almost) fully settled
        var best: AccessibilityNodeInfo? = null
        var bestVisible = 0
        for (i in 0 until pager.childCount) {
            val c = pager.getChild(i) ?: continue
            val r = Rect(); c.getBoundsInScreen(r)
            if (!r.intersect(pagerRect)) continue
            if (r.height() > bestVisible) { bestVisible = r.height(); best = c }
        }
        if (best == null || bestVisible < pagerRect.height() * 0.85) return

        val key = buildKey(best)
        if (key.isEmpty() || key == lastKey) return     // same reel / half-swipe that bounced back
        lastKey = key

        if (!seen.add(key)) return                      // swiped back to an already counted reel: no change
        if (seen.size > SEEN_LIMIT) seen.remove(seen.first())
        count++
        saveCount(); render()
    }

    private fun findPager(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val id = node.viewIdResourceName ?: ""
        if (id.endsWith("clips_viewer_view_pager") ||
            (id.contains("clips_viewer") && node.isScrollable && node.childCount > 0)) return node
        for (i in 0 until node.childCount) {
            findPager(node.getChild(i))?.let { return it }
        }
        return null
    }

    private fun buildKey(page: AccessibilityNodeInfo): String {
        val preferred = StringBuilder()
        val all = StringBuilder()
        var visited = 0
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 14 || visited > 120) return
            visited++
            val id = n.viewIdResourceName ?: ""
            val t = (n.text ?: n.contentDescription)?.toString()
            if (!t.isNullOrBlank()) {
                all.append(t).append('|')
                if (id.contains("username") || id.contains("caption") ||
                    id.contains("author") || id.contains("audio")) preferred.append(t).append('|')
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(page, 0)
        val s = if (preferred.isNotEmpty()) preferred.toString() else all.toString()
        return if (s.isBlank()) "" else s.take(300)
    }
}
