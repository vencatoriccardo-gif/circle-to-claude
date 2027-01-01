package app.circletoclaude

import android.Manifest
import android.app.Activity
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi

/** Setup screen: three steps with their state, then the optional API key. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        fitToScreen()
        prefs = Prefs(this)

        paintWordmark(findViewById(R.id.word2))

        val apiKey = findViewById<EditText>(R.id.api_key)
        val model = findViewById<EditText>(R.id.model)
        val prompt = findViewById<EditText>(R.id.prompt)
        apiKey.setText(prefs.apiKey)
        model.setText(prefs.model)
        prompt.setText(prefs.prompt)

        findViewById<Button>(R.id.enable).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<Button>(R.id.assistant).setOnClickListener { openAssistantSettings() }
        findViewById<Button>(R.id.mic).setOnClickListener { askMicrophone() }
        findViewById<Button>(R.id.app_info).setOnClickListener { openAppInfo() }

        if (Build.VERSION.SDK_INT >= 33) {
            findViewById<View>(R.id.restricted).visibility = View.VISIBLE
            findViewById<Button>(R.id.add_tile).apply {
                visibility = View.VISIBLE
                setOnClickListener { requestTile() }
            }
        }

        findViewById<Button>(R.id.save).setOnClickListener {
            prefs.apiKey = apiKey.text.toString()
            prefs.model = model.text.toString()
            prefs.prompt = prompt.text.toString()
            model.setText(prefs.model)
            prompt.setText(prefs.prompt)
            toast("Salvato")
        }

        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** "Parla" was tapped without the microphone permission: ask for it right away. */
    private fun handle(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_ASK_MIC, false) && !VoiceInput.hasPermission(this)) askMicrophone()
    }

    override fun onResume() {
        super.onResume()
        val on = CircleService.isEnabled(this)
        val home = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
        val mic = VoiceInput.hasPermission(this)
        showStep(R.id.badge1, R.id.enable, 1, on)
        showStep(R.id.badge2, R.id.assistant, 2, home)
        showStep(R.id.badge3, R.id.mic, 3, mic)
        findViewById<Button>(R.id.assistant).text = if (home) "Cambia assistente" else "Scegli l’assistente"
        findViewById<Button>(R.id.mic).text = if (mic) "Gestisci il permesso" else "Consenti il microfono"
        when {
            !on -> showStatus("Manca poco", "Comincia dal passo 1.", R.color.coral_b, R.color.coral_t)
            !home -> showStatus("Manca poco", "Ora mettila sul tasto Home: passo 2.", R.color.amber_b, R.color.amber_t)
            !mic -> showStatus(
                "Funziona", "Per le domande a voce manca solo il microfono: passo 3.",
                R.color.amber_b, R.color.amber_t,
            )
            else -> showStatus(
                "Tutto pronto", "Tieni premuto Home e cerchia quello che ti serve.",
                R.color.sage_b, R.color.sage_t,
            )
        }
    }

    private fun showStatus(title: String, text: String, background: Int, ink: Int) {
        findViewById<View>(R.id.status_card).backgroundTintList = ColorStateList.valueOf(getColor(background))
        findViewById<TextView>(R.id.status_title).apply {
            this.text = title
            setTextColor(getColor(ink))
        }
        findViewById<TextView>(R.id.status_text).apply {
            this.text = text
            setTextColor(getColor(ink))
        }
    }

    /** A finished step gets a green check and a quieter button. */
    private fun showStep(badgeId: Int, buttonId: Int, number: Int, done: Boolean) {
        findViewById<TextView>(badgeId).apply {
            text = if (done) "✓" else number.toString()
            contentDescription = if (done) "Passo $number fatto" else "Passo $number"
            backgroundTintList = ColorStateList.valueOf(getColor(if (done) R.color.sage_b else R.color.c0))
            setTextColor(getColor(if (done) R.color.sage_t else R.color.ink))
        }
        findViewById<Button>(buttonId).apply {
            setBackgroundResource(if (done) R.drawable.btn_outline else R.drawable.btn_primary)
            setTextColor(getColor(if (done) R.color.primary else R.color.on_primary))
        }
    }

    /** Draws behind the system bars, so the header color reaches the top of the screen. */
    private fun fitToScreen() {
        window.setDecorFitsSystemWindows(false)
        val page = findViewById<View>(R.id.page)
        val topStrip = findViewById<View>(R.id.top_strip)
        page.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsets.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            topStrip.layoutParams = topStrip.layoutParams.apply { height = bars.top }
            insets
        }
    }

    private fun paintWordmark(view: TextView) {
        view.paint.shader = LinearGradient(
            0f, 0f, view.paint.measureText(view.text.toString()), 0f,
            getColor(R.color.teal_a), getColor(R.color.lav_a), Shader.TileMode.CLAMP,
        )
    }

    private fun openAssistantSettings() {
        for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) {
            try {
                startActivity(Intent(action))
                return
            } catch (e: ActivityNotFoundException) {
                // try the next screen
            }
        }
        toast("Apri Impostazioni → App → App predefinite → Assistente digitale")
    }

    private fun askMicrophone() {
        if (VoiceInput.hasPermission(this)) {
            openAppInfo()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MIC || grantResults.isEmpty()) return
        if (VoiceInput.hasPermission(this)) {
            toast("Fatto. Tieni premuto Home e prova il tasto Parla.")
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            // Refused for good: Android won't ask again, only its settings page can change it.
            toast("Apri Autorizzazioni → Microfono e consentilo.")
            openAppInfo()
        }
    }

    private fun openAppInfo() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    @RequiresApi(33)
    private fun requestTile() {
        val sbm = getSystemService(StatusBarManager::class.java)
        sbm.requestAddTileService(
            ComponentName(this, CircleTileService::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_tile),
            mainExecutor,
        ) { result ->
            toast(
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Riquadro aggiunto"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Il riquadro c’è già"
                    else -> "Non aggiunto. Puoi farlo modificando le impostazioni rapide."
                },
            )
        }
    }

    companion object {
        const val EXTRA_ASK_MIC = "ask_mic"
        private const val REQUEST_MIC = 1
    }
}
