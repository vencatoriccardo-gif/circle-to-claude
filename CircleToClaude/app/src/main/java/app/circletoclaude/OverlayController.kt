package app.circletoclaude

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * The full-screen layer shown after the screenshot: circle something,
 * get Claude's answer in a bottom panel, ask follow-ups.
 */
class OverlayController(
    private val service: Context,
    private val screenshot: Bitmap,
    private val onClosed: () -> Unit,
) {
    private val ctx = ContextThemeWrapper(service, android.R.style.Theme_DeviceDefault_DayNight)
    private val wm = service.getSystemService(WindowManager::class.java)
    private val prefs = Prefs(service)
    private val main = Handler(Looper.getMainLooper())

    private val history = mutableListOf<JSONObject>()
    private var crop: Bitmap? = null
    private var generation = 0
    private var busy = false
    private var closed = false

    private var shownAt = 0L

    // Ignore a Back press in the first moment after opening (a stray key event
    // from the Home long-press could otherwise close the overlay at once).
    private val root = OverlayRoot(ctx) {
        if (SystemClock.uptimeMillis() - shownAt > 1500) dismiss("Back button") else toast("(ignored an early Back)")
    }
    private val selection = SelectionView(ctx, screenshot) { onSelected(it) }
    private val panel: View = LayoutInflater.from(ctx).inflate(R.layout.overlay_panel, root, false)
    private val transcript: TextView = panel.findViewById(R.id.transcript)
    private val scroll: ScrollView = panel.findViewById(R.id.scroll)
    private val progress: ProgressBar = panel.findViewById(R.id.progress)
    private val input: EditText = panel.findViewById(R.id.input)
    private val sendBtn: ImageButton = panel.findViewById(R.id.send)
    private val closeBtn = ImageButton(ctx)
    private val panelBasePadding = panel.paddingBottom

    init {
        root.addView(selection, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        panel.visibility = View.GONE
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        closeBtn.setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
        closeBtn.setBackgroundResource(R.drawable.close_bg)
        closeBtn.setColorFilter(Color.WHITE)
        closeBtn.contentDescription = "Close"
        closeBtn.setOnClickListener { dismiss("close button") }
        val size = dp(44)
        root.addView(
            closeBtn,
            FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
                marginEnd = dp(16)
                topMargin = dp(16)
            },
        )

        // Keep things clear of the status bar, navigation bar and keyboard.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            selection.topInset = bars.top
            (closeBtn.layoutParams as FrameLayout.LayoutParams).topMargin = bars.top + dp(12)
            closeBtn.requestLayout()
            panel.setPadding(
                panel.paddingLeft,
                panel.paddingTop,
                panel.paddingRight,
                panelBasePadding + maxOf(bars.bottom, ime.bottom),
            )
            insets
        }

        sendBtn.setOnClickListener { submitInput() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitInput()
                true
            } else false
        }
        panel.findViewById<Button>(R.id.copy).setOnClickListener { copyLastAnswer() }
        panel.findViewById<Button>(R.id.open_app).setOnClickListener { openInClaudeApp() }
    }

    fun show() {
        val lp = WindowManager.LayoutParams(
            MATCH_PARENT,
            MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        shownAt = SystemClock.uptimeMillis()
        wm.addView(root, lp)
        // Some phones (e.g. Realme/ColorOS after the Home long-press) remove overlay
        // windows on their own. If that happens, put the overlay back.
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (closed || reattachCount >= 3) return
                reattachCount++
                toast("(screen was closed by the system, reopening)")
                main.postDelayed({
                    if (!closed && root.parent == null) {
                        runCatching { wm.addView(root, lp) }.onFailure { dismiss("system: ${it.message}") }
                    }
                }, 250)
            }
        })
        root.requestFocus()
    }

    private var reattachCount = 0

    private fun toast(msg: String) = Toast.makeText(service, msg, Toast.LENGTH_LONG).show()

    fun dismiss(reason: String = "other") {
        if (closed) return
        closed = true
        // Debug help: say why it closed if that happens within 5 s of opening.
        if (SystemClock.uptimeMillis() - shownAt < 5000) toast("Circle to Claude closed: $reason")
        hideKeyboard()
        runCatching { wm.removeView(root) }
        onClosed()
    }

    // ---- Selection & asking -------------------------------------------------

    private fun onSelected(r: Rect) {
        crop = Bitmap.createBitmap(screenshot, r.left, r.top, r.width(), r.height())
        generation++
        busy = false
        history.clear()
        transcript.text = ""
        setLoading(false)

        if (prefs.apiKey.isBlank()) {
            // No API key: hand the circled part straight to the Claude app.
            openInClaudeApp()
            return
        }
        panel.visibility = View.VISIBLE
        ask(prefs.prompt, showQuestion = false)
    }

    private fun submitInput() {
        val q = input.text.toString().trim()
        if (q.isEmpty() || busy) return
        input.setText("")
        hideKeyboard()
        if (prefs.apiKey.isBlank()) {
            openInClaudeApp(q)
            return
        }
        ask(q, showQuestion = true)
    }

    private fun ask(question: String, showQuestion: Boolean) {
        val img = crop ?: return
        if (busy) return
        busy = true
        setLoading(true)

        val content = JSONArray()
        if (history.isEmpty()) content.put(ClaudeClient.imageBlock(img))
        content.put(JSONObject().put("type", "text").put("text", question))
        history.add(JSONObject().put("role", "user").put("content", content))
        if (showQuestion) appendTranscript(question, isQuestion = true)

        val gen = generation
        val snapshot = history.toList()
        val key = prefs.apiKey
        val model = prefs.model

        Thread {
            val result = runCatching { ClaudeClient.send(key, model, snapshot) }
            main.post {
                if (closed || gen != generation) return@post
                busy = false
                setLoading(false)
                result
                    .onSuccess { text ->
                        history.add(JSONObject().put("role", "assistant").put("content", text))
                        appendTranscript(text, isQuestion = false)
                    }
                    .onFailure { err ->
                        history.removeAt(history.lastIndex)
                        appendTranscript("⚠ " + (err.message ?: err.toString()), isQuestion = false)
                    }
            }
        }.start()
    }

    // ---- UI helpers ---------------------------------------------------------

    private fun setLoading(loading: Boolean) {
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        sendBtn.isEnabled = !loading
    }

    private fun appendTranscript(text: String, isQuestion: Boolean) {
        val sb = SpannableStringBuilder(transcript.text)
        if (sb.isNotEmpty()) sb.append("\n\n")
        val start = sb.length
        if (isQuestion) {
            sb.append("› ").append(text)
            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            sb.append(cleanMarkdown(text))
        }
        transcript.text = sb
        scroll.post { scroll.smoothScrollTo(0, transcript.bottom) }
    }

    private fun cleanMarkdown(s: String): String = s
        .replace("**", "")
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("(?m)^\\s*[-*]\\s+"), "• ")

    private fun copyLastAnswer() {
        val last = history.lastOrNull { it.optString("role") == "assistant" }?.optString("content")
        if (last.isNullOrBlank()) return
        val cm = service.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Claude", cleanMarkdown(last)))
        Toast.makeText(service, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun hideKeyboard() {
        val imm = service.getSystemService(InputMethodManager::class.java)
        imm.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    // ---- Hand-off to the Claude app ----------------------------------------

    private fun openInClaudeApp(question: String? = null) {
        val img = crop ?: return
        try {
            val dir = File(service.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "circle_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(service, "${service.packageName}.fileprovider", file)

            val text = question ?: input.text.toString().trim().ifEmpty { null }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                if (text != null) putExtra(Intent.EXTRA_TEXT, text)
                clipData = ClipData.newRawUri("circle", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            dismiss("sent to Claude app")
            try {
                service.startActivity(Intent(send).setPackage(CLAUDE_PACKAGE))
            } catch (e: ActivityNotFoundException) {
                // Claude app not installed: let the user pick an app.
                service.startActivity(
                    Intent.createChooser(send, "Send to…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } catch (e: Exception) {
            Toast.makeText(service, "Couldn't share: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val CLAUDE_PACKAGE = "com.anthropic.claude"
    }
}

/** Root layout that closes the overlay on the Back button. */
private class OverlayRoot(context: Context, private val onBack: () -> Unit) : FrameLayout(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
