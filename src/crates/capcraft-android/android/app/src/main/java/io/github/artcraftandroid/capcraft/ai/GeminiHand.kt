package io.github.artcraftandroid.capcraft.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Has one photo made in the Gemini app for the user: writes the words, presses Send, waits, presses
 * what saves the picture, and comes back. Always the same steps in the same order; no model decides
 * anything. A button it does not know, it asks the user to show, once.
 *
 * It reads and presses nothing outside Gemini, works only between [begin] and the picture, and shows
 * a Stop button all the while. The idea of an app that lends a hand through Android's accessibility
 * service, always in sight and always stoppable, is Freedive's (Larry Wang, MIT); no code of it is here.
 */
class GeminiHand : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var pill: View? = null
    private var words: TextView? = null
    private var show: TextView? = null
    private var layer: View? = null
    private val windowsOf get() = getSystemService(WindowManager::class.java)

    override fun onServiceConnected() {
        Hand.service = this
        Hand.connected = true
        Hand.said = ""
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        halt()
        if (Hand.service === this) { Hand.service = null; Hand.connected = false }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        halt()
        scope.cancel()
        if (Hand.service === this) { Hand.service = null; Hand.connected = false }
        super.onDestroy()
    }

    fun begin(task: HandTask) {
        halt()
        Hand.said = ""
        job = scope.launch {
            try {
                if (work(task)) {
                    Hand.finished()
                    Hand.said = ""
                    packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it) }
                } else {
                    Hand.said = AiText.handStopped
                }
            } finally {
                hide()
            }
        }
    }

    fun halt() {
        if (job?.isActive == true) Hand.said = AiText.handStopped
        job?.cancel()
        job = null
        hide()
    }

    // ── the steps ──

    private suspend fun work(task: HandTask): Boolean {
        say(AiText.handWrites)
        val field = until(45_000) { gemini()?.let(::fieldOf) }
        val written = field != null && write(task.prompt)
        // the words are on the clipboard as well, for the user to paste
        val send = if (written) AiText.handShowSend else AiText.handShowField
        // a photo joined takes a while to go up, and Send waits for it
        val known = Hand.signs(this, "send").firstOrNull()
        val button = if (written) until(30_000) { look()?.let { s -> known?.let { find(it, s.spots, s.width, s.height) } ?: guessSend(s.spots) } } else null
        if (button != null) press(button) else Hand.learn(this, "send", listOf(shown(send) ?: return false))

        say(AiText.handWaits)
        return save(task)
    }

    /** Waits for the picture and saves it; true once it is on the phone. */
    private suspend fun save(task: HandTask): Boolean {
        val sent = SystemClock.elapsedRealtime()
        suspend fun came() = withContext(Dispatchers.IO) { newPictures(this@GeminiHand, task.since, task.taken).isNotEmpty() }
        val steps = Hand.signs(this, "save")
        var before: List<Spot>? = null
        var still = 0
        // ready is: the button there, and a screen that no longer moves
        fun ready(button: (Look) -> Spot?): Spot? {
            val s = look()
            still = if (s != null && s.spots == before) still + 1 else 0
            before = s?.spots
            return s?.let(button)?.takeIf { still >= 3 && SystemClock.elapsedRealtime() - sent > 6_000 }
        }
        val first = steps.firstOrNull()?.let { sign ->
            until(300_000, 1000) { if (came()) return true else ready { find(sign, it.spots, it.width, it.height) } }
        }
        if (first != null) {
            say(AiText.handSaves)
            press(first)
            for (sign in steps.drop(1)) {
                val next = until(12_000) { if (came()) return true else look()?.let { find(sign, it.spots, it.width, it.height) } } ?: break
                press(next)
            }
            if (until(20_000, 1000) { if (came()) true else null } == true) return true
        }
        // what it does not know, it is shown, and keeps once it worked
        val learned = mutableListOf<Sign>()
        repeat(4) { n ->
            learned += (
                if (n == 0) shown(AiText.handShowSave, ::came) { ready { guessSave(it.spots) } }
                else shown(AiText.handShowNext, ::came)
            ) ?: return came()
            if (until(9_000, 1000) { if (came()) true else null } == true) {
                Hand.learn(this, "save", learned)
                return true
            }
        }
        return false
    }

    private suspend fun write(prompt: String): Boolean {
        fun there() = gemini()?.let(::fieldOf)?.text?.toString().orEmpty().filterNot(Char::isWhitespace).contains(prompt.filterNot(Char::isWhitespace).take(60))
        delay(800)
        if (there()) return true
        gemini()?.let(::fieldOf)?.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt) },
        )
        return until(3_000) { if (there()) true else null } == true
    }

    /**
     * Asks the user to show a button, and presses it for them; null when a picture came in the
     * meantime. One that [guess] finds first is pressed without waiting to be shown.
     */
    private suspend fun shown(ask: String, came: suspend () -> Boolean = { false }, guess: () -> Spot? = { null }): Sign? {
        var message = ask
        while (true) {
            val pointed = CompletableDeferred<Pair<Int, Int>>()
            say(message) { point(pointed) }
            // as long as it takes: a picture can be long to come, and Stop is there
            while (!pointed.isCompleted) {
                if (came()) return null
                val spot = if (layer == null) guess() else null
                val s = if (spot != null) look() else null
                if (spot != null && s != null) {
                    say(AiText.handSaves)
                    press(spot)
                    return Sign.of(spot, s.width, s.height)
                }
                delay(700)
            }
            val (x, y) = pointed.await()
            val s = look()
            val spot = s?.let { spotAt(it.spots, x, y) }
            if (spot == null) { message = AiText.handNothing + " " + ask; continue }
            press(spot)
            say(AiText.handWaits)
            return Sign.of(spot, s.width, s.height)
        }
    }

    // ── the screen ──

    private class Look(val spots: List<Spot>, val width: Int, val height: Int)

    /** Gemini's window, when that is what is in front. */
    private fun gemini(): AccessibilityNodeInfo? = rootInActiveWindow?.takeIf { it.packageName?.toString() in GEMINI }

    private fun all(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        val left = ArrayDeque(listOf(root))
        var seen = 0
        while (left.isNotEmpty() && seen++ < 4000) {
            val node = left.removeFirst()
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(left::add)
        }
    }

    private fun fieldOf(root: AccessibilityNodeInfo) = all(root).filter { it.isEditable && it.isVisibleToUser && !it.isPassword }.maxByOrNull { Rect().apply(it::getBoundsInScreen).bottom }

    private fun look(): Look? {
        val root = gemini() ?: return null
        val spots = all(root).filter { it.isClickable && it.isEnabled && it.isVisibleToUser && !it.isEditable }.map(::spot).toList()
        val screen = resources.displayMetrics
        return Look(spots, screen.widthPixels, screen.heightPixels)
    }

    private fun spot(node: AccessibilityNodeInfo): Spot {
        val r = Rect().apply(node::getBoundsInScreen)
        fun said(n: AccessibilityNodeInfo) = (n.contentDescription ?: n.text)?.toString()?.trim().orEmpty()
        val label = said(node).ifEmpty { (0 until node.childCount).mapNotNull { node.getChild(it) }.map(::said).firstOrNull { it.isNotEmpty() }.orEmpty() }
        return Spot(node.viewIdResourceName.orEmpty(), label.take(80), node.className?.toString().orEmpty(), r.left, r.top, r.right, r.bottom)
    }

    /** Presses it where it now is, and only if it is still Gemini's. */
    private fun press(spot: Spot) {
        val root = gemini() ?: return
        val node = all(root).firstOrNull { it.isClickable && it.isEnabled && spot(it) == spot }
        if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        val tap = Path().apply { moveTo((spot.left + spot.right) / 2f, (spot.top + spot.bottom) / 2f) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(tap, 0, 60)).build(), null, null)
    }

    /** Looks until there is something, for so long at most. */
    private suspend inline fun <T> until(ms: Long, every: Long = 600, look: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            look()?.let { return it }
            delay(every)
        }
        return null
    }

    // ── what the user sees ──

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun button(text: String, back: Int, fore: Int, press: () -> Unit) = TextView(this).apply {
        this.text = text
        setTextColor(fore)
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(back); cornerRadius = dp(18).toFloat() }
        setOnClickListener { press() }
    }

    /** The line at the top of the screen; [point] adds the button to show it something. */
    private fun say(text: String, point: (() -> Unit)? = null) {
        Hand.said = text
        if (pill == null) {
            val bar = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply { setColor(Color.rgb(32, 32, 32)); cornerRadius = dp(22).toFloat(); setStroke(dp(1), ACCENT) }
            }
            words = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f }
            bar.addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            show = button(AiText.handShow, ACCENT, Color.BLACK) {}
            bar.addView(show, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
            bar.addView(
                button(AiText.handStop, Color.rgb(229, 72, 77), Color.WHITE) { halt() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) },
            )
            val at = params(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON).apply {
                width = resources.displayMetrics.widthPixels - dp(24)
                height = WindowManager.LayoutParams.WRAP_CONTENT
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(40)
            }
            runCatching { windowsOf.addView(bar, at) }.onSuccess { pill = bar }
        }
        words?.text = text
        show?.visibility = if (point == null) View.GONE else View.VISIBLE
        show?.setOnClickListener { point?.invoke() }
    }

    /** Takes the next touch, wherever it is, as the button meant. */
    @SuppressLint("ClickableViewAccessibility")
    private fun point(pointed: CompletableDeferred<Pair<Int, Int>>) {
        if (layer != null) return
        words?.text = AiText.handTouch
        show?.visibility = View.GONE
        val glass = View(this).apply {
            setBackgroundColor(Color.argb(60, 199, 244, 62))
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    unglaze()
                    pointed.complete(e.rawX.toInt() to e.rawY.toInt())
                }
                true
            }
        }
        val at = params(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        runCatching { windowsOf.addView(glass, at) }.onSuccess { layer = glass }
        // the line, and its Stop, stay above it
        pill?.let { bar -> val p = bar.layoutParams; runCatching { windowsOf.removeViewImmediate(bar); windowsOf.addView(bar, p) } }
    }

    private fun params(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT,
    )

    private fun unglaze() {
        layer?.let { runCatching { windowsOf.removeViewImmediate(it) } }
        layer = null
    }

    private fun hide() {
        unglaze()
        pill?.let { runCatching { windowsOf.removeViewImmediate(it) } }
        pill = null
        words = null
        show = null
    }

    private companion object {
        /** Gemini, and the Google app, which draws its screens on many phones. */
        val GEMINI = setOf("com.google.android.apps.bard", "com.google.android.googlequicksearchbox")
        val ACCENT = Color.rgb(199, 244, 62)
    }
}
