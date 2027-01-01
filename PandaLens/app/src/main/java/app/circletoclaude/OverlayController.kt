package app.circletoclaude

import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * The full-screen layer shown after the screenshot: circle something, then ask
 * about it by voice or in writing. The answer comes in the panel (with an API
 * key) or in the Claude app (without one).
 */
class OverlayController(
    private val service: Context,
    private val screenshot: Bitmap,
    private val host: OverlayHost,
    private val onClosed: () -> Unit,
) {
    private val ctx = themed(service)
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
        if (SystemClock.uptimeMillis() - shownAt > 1500) dismiss("Back button")
    }
    private val selection = SelectionView(ctx, screenshot, ::onDrawStart, ::onSelected)

    private val top: View = LayoutInflater.from(ctx).inflate(R.layout.overlay_top, root, false)
    private val hint: View = top.findViewById(R.id.hint)

    private val panel: View = LayoutInflater.from(ctx).inflate(R.layout.overlay_panel, root, false)
    private val sheet: View = panel.findViewById(R.id.sheet)
    private val peek: View = panel.findViewById(R.id.peek)
    private val head: View = panel.findViewById(R.id.head)
    private val thumb: ImageView = panel.findViewById(R.id.thumb)
    private val note: TextView = panel.findViewById(R.id.note)
    private val scroll: MaxHeightScrollView = panel.findViewById(R.id.scroll)
    private val chat: LinearLayout = panel.findViewById(R.id.chat)
    private val chips: View = panel.findViewById(R.id.chips)
    private val input: EditText = panel.findViewById(R.id.input)
    private val talk: View = panel.findViewById(R.id.talk)
    private val talkIcon: ImageView = panel.findViewById(R.id.talk_icon)
    private val talkText: TextView = panel.findViewById(R.id.talk_text)
    private val wave: VoiceWaveView = panel.findViewById(R.id.wave)
    private val send: View = panel.findViewById(R.id.send)
    private val sheetBottom = sheet.paddingBottom

    /** What was already typed before you started talking: speech is added after it. */
    private var typedBefore = ""
    private var keyboardOpen = false
    private var answered = false

    private val voice = VoiceInput(
        service,
        object : VoiceInput.Events {
            override fun onPartial(text: String) = showSpeech(text)
            override fun onLevel(level: Float) = wave.setLevel(level)
            override fun onFinished(text: String?, problem: String?) {
                showListening(false)
                if (text == null) {
                    say(problem ?: "Non ho capito. Riprova.")
                    return
                }
                showSpeech(text)
                submit()
            }
        },
    )

    init {
        root.addView(selection, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        panel.visibility = View.GONE
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        // Keep things clear of the status bar, navigation bar and keyboard.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            top.setPadding(top.paddingLeft, bars.top + dp(12), top.paddingRight, dp(12))
            sheet.setPadding(
                sheet.paddingLeft,
                sheet.paddingTop,
                sheet.paddingRight,
                sheetBottom + maxOf(bars.bottom, ime.bottom),
            )
            // With the keyboard open there's less room: shorten the conversation, never the buttons.
            keyboardOpen = ime.bottom > bars.bottom
            val room = root.height - bars.top - ime.bottom - dp(330)
            scroll.maxHeight = if (keyboardOpen && root.height > 0) {
                room.coerceIn(dp(72), scroll.normalMax)
            } else {
                scroll.normalMax
            }
            showChips()
            insets
        }

        thumb.clipToOutline = true
        // Enter sends, but long questions still wrap onto more lines.
        input.setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submit()
                true
            } else false
        }
        input.setOnKeyListener { _, keyCode, event -> // Enter on a physical keyboard
            if (keyCode == KeyEvent.KEYCODE_ENTER && !event.isShiftPressed) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) submit()
                true
            } else false
        }
        send.setOnClickListener { submit() }
        talk.setOnClickListener { toggleVoice() }
        talk.contentDescription = TALK_LABEL
        send.contentDescription = "Invia a Claude"
        top.findViewById<View>(R.id.close).setOnClickListener { dismiss("close button") }
        panel.findViewById<Button>(R.id.copy).setOnClickListener { copyLastAnswer() }
        panel.findViewById<Button>(R.id.open_app).setOnClickListener { openInClaudeApp() }
    }

    fun show() {
        shownAt = SystemClock.uptimeMillis()
        host.attach(root) { dismiss("window lost") }
        root.requestFocus()

        hint.alpha = 0f
        hint.translationY = -dp(24).toFloat()
        hint.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
    }

    fun dismiss(reason: String = "other") {
        if (closed) return
        closed = true
        Log.i(TAG, "closed: $reason")
        voice.cancel()
        hideKeyboard()
        host.detach(root)
        onClosed()
    }

    // ---- Circling -----------------------------------------------------------

    private fun onDrawStart() {
        Log.i(TAG, "drawing")
        hint.animate().alpha(0f).setDuration(120).withEndAction { hint.visibility = View.INVISIBLE }.start()
        if (voice.listening) {
            voice.cancel()
            showListening(false)
        }
        hideKeyboard()
    }

    private fun onSelected(r: Rect) {
        val part = Bitmap.createBitmap(screenshot, r.left, r.top, r.width(), r.height())
        crop = part
        generation++
        busy = false
        history.clear()
        chat.removeAllViews()
        scroll.visibility = View.GONE
        answered = false
        showChips()
        head.visibility = View.VISIBLE
        thumb.setImageBitmap(part)
        note.text = DEFAULT_NOTE
        setBusy(false)
        openPanel()
    }

    private fun openPanel() {
        if (panel.visibility == View.VISIBLE) return
        panel.visibility = View.VISIBLE
        sheet.translationY = dp(320).toFloat()
        sheet.animate().translationY(0f).setDuration(280).setInterpolator(DecelerateInterpolator(1.6f)).start()
        // Then the panda pops up from behind it.
        peek.alpha = 0f
        peek.scaleX = 0.7f
        peek.scaleY = 0.7f
        peek.pivotX = dp(60).toFloat()
        peek.pivotY = dp(69).toFloat()
        peek.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(200).setDuration(260)
            .setInterpolator(OvershootInterpolator()).start()
    }

    // ---- Talking ------------------------------------------------------------

    private fun toggleVoice() {
        if (busy) return
        if (voice.listening) {
            voice.finish()
            return
        }
        if (!VoiceInput.hasPermission(service)) {
            // Android can only ask from a normal screen, and this layer would cover the question.
            dismiss("needs microphone")
            service.startActivity(
                Intent(service, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_ASK_MIC, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        hideKeyboard()
        typedBefore = input.text.toString().trim()
        showListening(true)
        voice.start()
    }

    private fun showSpeech(text: String) {
        input.setText(if (typedBefore.isEmpty()) text else "$typedBefore $text")
        input.setSelection(input.text.length)
    }

    private fun showListening(on: Boolean) {
        talk.setBackgroundResource(if (on) R.drawable.btn_listen else R.drawable.btn_tonal)
        val ink = ctx.getColor(if (on) R.color.coral_t else R.color.on_lav_c)
        talkIcon.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_mic)
        talkIcon.imageTintList = ColorStateList.valueOf(ink)
        talkText.setTextColor(ink)
        talkText.text = if (on) "Fatto" else TALK_LABEL
        talk.contentDescription = if (on) "Ho finito di parlare" else TALK_LABEL
        wave.visibility = if (on) View.VISIBLE else View.GONE
        wave.setLevel(0f)
        send.isEnabled = !on
        send.alpha = if (on) 0.4f else 1f
        input.hint = if (on) "Ti ascolto…" else "Scrivi la tua domanda…"
        note.text = if (on) "Ti ascolto. Quando finisci, parte da sola." else DEFAULT_NOTE
    }

    /** Shows a problem where you're looking: next to the preview, or as a message during a chat. */
    private fun say(problem: String) {
        if (head.visibility == View.VISIBLE) {
            note.text = problem
        } else {
            Toast.makeText(service, problem, Toast.LENGTH_LONG).show()
        }
    }

    // ---- Asking -------------------------------------------------------------

    private fun submit() {
        if (busy || voice.listening) return
        val q = input.text.toString().trim()
        if (prefs.apiKey.isBlank()) {
            openInClaudeApp()
            return
        }
        if (q.isEmpty() && history.isNotEmpty()) return
        input.setText("")
        hideKeyboard()
        ask(q.ifEmpty { prefs.prompt })
    }

    private fun ask(question: String) {
        val img = crop ?: return
        setBusy(true)
        head.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        answered = false
        showChips()

        val content = JSONArray()
        if (history.isEmpty()) content.put(ClaudeClient.imageBlock(img))
        content.put(JSONObject().put("type", "text").put("text", question))
        history.add(JSONObject().put("role", "user").put("content", content))
        addBubble(question, Bubble.ME)
        val reply = addBubble("Ci penso…", Bubble.CLAUDE)

        val gen = generation
        val snapshot = history.toList()
        val key = prefs.apiKey
        val model = prefs.model

        Thread {
            val result = runCatching { ClaudeClient.send(key, model, snapshot) }
            main.post {
                if (closed || gen != generation) return@post
                setBusy(false)
                result
                    .onSuccess { text ->
                        history.add(JSONObject().put("role", "assistant").put("content", text))
                        reply.text = cleanMarkdown(text)
                        answered = true
                        showChips()
                        // Show the answer from its first line, even when it's long.
                        scroll.post { scroll.smoothScrollTo(0, reply.top) }
                    }
                    .onFailure { err ->
                        history.removeAt(history.lastIndex)
                        reply.text = err.message ?: err.toString()
                        paint(reply, Bubble.PROBLEM)
                        scroll.post { scroll.smoothScrollTo(0, chat.bottom) }
                    }
            }
        }.start()
    }

    private fun showChips() {
        chips.visibility = if (answered && !keyboardOpen) View.VISIBLE else View.GONE
    }

    private enum class Bubble { ME, CLAUDE, PROBLEM }

    private fun addBubble(text: String, kind: Bubble): TextView {
        val view = TextView(ctx).apply {
            this.text = text
            textSize = 16f
            setLineSpacing(0f, 1.15f)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            setTextIsSelectable(kind != Bubble.ME)
        }
        paint(view, kind)
        chat.addView(
            view,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = if (kind == Bubble.ME) Gravity.END else Gravity.START
                topMargin = if (chat.childCount == 0) 0 else dp(8)
                if (kind == Bubble.ME) marginStart = dp(48) else marginEnd = dp(24)
            },
        )
        scroll.post { scroll.smoothScrollTo(0, chat.bottom) }
        return view
    }

    private fun paint(view: TextView, kind: Bubble) {
        when (kind) {
            Bubble.ME -> {
                view.setBackgroundResource(R.drawable.bubble_me)
                view.setTextColor(ctx.getColor(R.color.on_primary))
            }
            Bubble.CLAUDE -> {
                view.setBackgroundResource(R.drawable.bubble_ai)
                view.backgroundTintList = ColorStateList.valueOf(ctx.getColor(R.color.c0))
                view.setTextColor(ctx.getColor(R.color.ink))
            }
            Bubble.PROBLEM -> {
                view.setBackgroundResource(R.drawable.bubble_ai)
                view.backgroundTintList = ColorStateList.valueOf(ctx.getColor(R.color.coral_b))
                view.setTextColor(ctx.getColor(R.color.coral_t))
            }
        }
    }

    private fun setBusy(on: Boolean) {
        busy = on
        send.isEnabled = !on
        talk.isEnabled = !on
        send.alpha = if (on) 0.4f else 1f
        talk.alpha = if (on) 0.4f else 1f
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
        Toast.makeText(service, "Copiato", Toast.LENGTH_SHORT).show()
    }

    private fun hideKeyboard() {
        val imm = service.getSystemService(InputMethodManager::class.java)
        imm.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    // ---- Hand-off to the Claude app ----------------------------------------

    private fun openInClaudeApp() {
        val img = crop ?: return
        try {
            val dir = File(service.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "circle_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(service, "${service.packageName}.fileprovider", file)

            val text = input.text.toString().trim()
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                if (text.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, text)
                clipData = ClipData.newRawUri("circle", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            dismiss("sent to Claude app")
            try {
                service.startActivity(Intent(share).setPackage(CLAUDE_PACKAGE))
            } catch (e: ActivityNotFoundException) {
                // Claude app not installed: let the user pick an app.
                service.startActivity(
                    Intent.createChooser(share, "Invia a…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        } catch (e: Exception) {
            Toast.makeText(service, "Non riesco a inviare: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        /** Our theme, light or dark as the phone is now (a background service can be left behind). */
        private fun themed(context: Context): Context {
            val themed = ContextThemeWrapper(context, R.style.Theme_PandaLens)
            val night = when (context.getSystemService(UiModeManager::class.java).nightMode) {
                UiModeManager.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES
                UiModeManager.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO
                else -> return themed
            }
            themed.applyOverrideConfiguration(Configuration().apply { uiMode = night })
            return themed
        }

        const val CLAUDE_PACKAGE = "com.anthropic.claude"
        private const val TAG = "PandaLens"
        private const val TALK_LABEL = "Parla"
        private const val DEFAULT_NOTE = "Parla, scrivi o invia e basta."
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
