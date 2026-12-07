package com.example.taskertorch

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE) }

    private lateinit var ringtoneName: TextView
    private lateinit var statusText: TextView
    private lateinit var fixPermissionsButton: Button
    private lateinit var allowFullScreenButton: Button
    private lateinit var allowOverlayButton: Button
    private lateinit var allowBackgroundLocationButton: Button
    private lateinit var tvCard: TvCard
    private lateinit var captionCard: CaptionCard
    private var testSpeaker: MarathiSpeaker? = null

    // "Test sound" plays the chosen ringtone for 3 seconds.
    private var testPlayer: MediaPlayer? = null
    private val testHandler = Handler(Looper.getMainLooper())
    private val stopTestRunnable = Runnable { stopTest() }

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStatus() }

    private val pickRingtone = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = result.data?.let {
                IntentCompat.getParcelableExtra(
                    it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java
                )
            }
            prefs.edit().putString(Prefs.RINGTONE_URI, picked?.toString() ?: "").apply()
            showRingtoneName()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.textStatus)
        fixPermissionsButton = findViewById(R.id.buttonFixPermissions)
        allowFullScreenButton = findViewById(R.id.buttonAllowFullScreen)
        allowOverlayButton = findViewById(R.id.buttonAllowOverlay)
        allowBackgroundLocationButton = findViewById(R.id.buttonAllowBackgroundLocation)
        ringtoneName = findViewById(R.id.textRingtoneName)

        bindSetupStatus()
        bindAllowedSender()
        bindTorch()
        bindRing()
        bindLocation()
        bindCalls()
        bindPayments()
        tvCard = TvCard(this, prefs)
        tvCard.bind()
        ChannelsCard(this).bind()
        captionCard = CaptionCard(this)
        captionCard.bind()
        bindTheme()

        showRingtoneName()

        requestMissing()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        captionCard.onResume()
    }

    override fun onPause() {
        stopTest()
        captionCard.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        tvCard.destroy()
        testSpeaker?.shutdown()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Setup status

    private fun bindSetupStatus() {
        fixPermissionsButton.setOnClickListener { requestMissing() }
        allowBackgroundLocationButton.setOnClickListener {
            when {
                // Step 1: normal "precise location" permission.
                !isGranted(Manifest.permission.ACCESS_FINE_LOCATION) -> requestMissing()
                // Step 2 on Android 11+: only the app's settings page can grant "all the time".
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    Toast.makeText(
                        this,
                        "Open Permissions > Location > Allow all the time",
                        Toast.LENGTH_LONG
                    ).show()
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    )
                }
                // Android 10 shows a normal pop-up.
                else -> requestPermissions.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
        }
        allowFullScreenButton.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
        allowOverlayButton.setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        findViewById<Button>(R.id.buttonAppSettings).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun neededPermissions(): List<Pair<String, String>> {
        val list = mutableListOf(
            Manifest.permission.RECEIVE_SMS to "Receive SMS",
            Manifest.permission.SEND_SMS to "Send reply SMS",
            Manifest.permission.CALL_PHONE to "Phone (make calls)",
            Manifest.permission.CAMERA to "Camera (flashlight)",
            Manifest.permission.READ_CONTACTS to "Contacts (show caller name)",
            Manifest.permission.ACCESS_FINE_LOCATION to "Location (precise)"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS to "Notifications")
        }
        return list
    }

    private fun missingPermissions(): List<String> =
        neededPermissions().map { it.first }.filter { !isGranted(it) }

    /** Asks for every missing permission. Coarse location must be asked together with precise. */
    private fun requestMissing() {
        val missing = missingPermissions().toMutableList()
        if (Manifest.permission.ACCESS_FINE_LOCATION in missing) {
            missing.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (missing.isNotEmpty()) requestPermissions.launch(missing.toTypedArray())
    }

    private fun fullScreenAllowed(): Boolean =
        Build.VERSION.SDK_INT < 34 ||
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .canUseFullScreenIntent()

    private fun refreshStatus() {
        val lines = neededPermissions().map { (permission, label) ->
            (if (isGranted(permission)) "✔  " else "✘  ") + label
        }.toMutableList()
        val fullScreenOk = fullScreenAllowed()
        if (Build.VERSION.SDK_INT >= 34) {
            lines.add((if (fullScreenOk) "✔  " else "✘  ") + "Lock-screen call screen")
        }
        val overlayOk = Settings.canDrawOverlays(this)
        lines.add((if (overlayOk) "✔  " else "✘  ") + "Show over other apps (call screen)")
        val backgroundLocationOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            isGranted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        lines.add((if (backgroundLocationOk) "✔  " else "✘  ") + "Location all the time (for location reply)")
        statusText.text = lines.joinToString("\n")

        fixPermissionsButton.visibility =
            if (missingPermissions().isNotEmpty()) View.VISIBLE else View.GONE
        allowFullScreenButton.visibility = if (fullScreenOk) View.GONE else View.VISIBLE
        allowOverlayButton.visibility = if (overlayOk) View.GONE else View.VISIBLE
        allowBackgroundLocationButton.visibility =
            if (backgroundLocationOk) View.GONE else View.VISIBLE
    }

    // ---------------------------------------------------------------- Location

    private fun bindLocation() {
        val keywordInput = findViewById<EditText>(R.id.editLocationKeyword)
        val locationSwitch = findViewById<MaterialSwitch>(R.id.switchLocationProfile)

        keywordInput.setText(prefs.getString(Prefs.LOCATION_KEYWORD, "location"))
        locationSwitch.isChecked = prefs.getBoolean(Prefs.LOCATION_ENABLED, false)

        // Saved as you type, like the ring word.
        keywordInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.LOCATION_KEYWORD, it.toString().trim()).apply()
        }
        locationSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.LOCATION_ENABLED, isChecked).apply()
        }
    }

    // ---------------------------------------------------------------- Calls

    private fun bindCalls() {
        val callSwitch = findViewById<MaterialSwitch>(R.id.switchCallSms)
        callSwitch.isChecked = prefs.getBoolean(Prefs.CALL_SMS_ENABLED, false)

        // Allowed caller: required for calling. Shows an error while it is empty and calling is on.
        val callerLayout = findViewById<TextInputLayout>(R.id.inputAllowedCaller)
        val callerInput = findViewById<EditText>(R.id.editAllowedCaller)
        fun showCallerError() {
            val missing = callSwitch.isChecked && callerInput.text.isNullOrBlank()
            callerLayout.error = if (missing) "Required: calls are ignored until you enter a number" else null
        }
        callerInput.setText(prefs.getString(Prefs.ALLOWED_CALLER, ""))
        callerInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.ALLOWED_CALLER, it.toString().trim()).apply()
            showCallerError()
        }
        callSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.CALL_SMS_ENABLED, isChecked).apply()
            showCallerError()
        }
        showCallerError()

        val internationalSwitch = findViewById<MaterialSwitch>(R.id.switchCallInternational)
        internationalSwitch.isChecked = prefs.getBoolean(Prefs.CALL_ALLOW_INTERNATIONAL, false)
        internationalSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.CALL_ALLOW_INTERNATIONAL, isChecked).apply()
        }
    }

    // ---------------------------------------------------------------- Allowed sender

    private fun bindAllowedSender() {
        val input = findViewById<EditText>(R.id.editAllowedSender)
        input.setText(prefs.getString(Prefs.ALLOWED_SENDER, ""))
        input.doAfterTextChanged {
            prefs.edit().putString(Prefs.ALLOWED_SENDER, it.toString().trim()).apply()
        }
    }

    // ---------------------------------------------------------------- Torch (unchanged)

    private fun bindTorch() {
        val keywordInput = findViewById<EditText>(R.id.editKeyword)
        val profileSwitch = findViewById<MaterialSwitch>(R.id.switchTorchProfile)

        keywordInput.setText(prefs.getString("trigger_keyword", "torch"))
        profileSwitch.isChecked = prefs.getBoolean("profile_torch_enabled", false)

        profileSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit()
                .putBoolean("profile_torch_enabled", isChecked)
                .putString("trigger_keyword", keywordInput.text.toString().trim())
                .apply()
        }
    }

    // ---------------------------------------------------------------- Ring

    private fun bindRing() {
        val ringKeywordInput = findViewById<EditText>(R.id.editRingKeyword)
        val ringSwitch = findViewById<MaterialSwitch>(R.id.switchRingProfile)

        ringKeywordInput.setText(prefs.getString(Prefs.RING_KEYWORD, "ring"))
        ringSwitch.isChecked = prefs.getBoolean(Prefs.RING_ENABLED, false)

        // The ring keyword is saved as you type, so no need to toggle the switch.
        ringKeywordInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.RING_KEYWORD, it.toString().trim()).apply()
        }
        ringSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.RING_ENABLED, isChecked).apply()
        }

        // Ring time: 30 s, 1 min or 2 min
        val durationGroup = findViewById<MaterialButtonToggleGroup>(R.id.toggleDuration)
        durationGroup.check(
            when (prefs.getInt(Prefs.RING_DURATION_SEC, Prefs.DEFAULT_DURATION_SEC)) {
                30 -> R.id.btnDur30
                120 -> R.id.btnDur120
                else -> R.id.btnDur60
            }
        )
        durationGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val seconds = when (checkedId) {
                R.id.btnDur30 -> 30
                R.id.btnDur120 -> 120
                else -> 60
            }
            prefs.edit().putInt(Prefs.RING_DURATION_SEC, seconds).apply()
        }

        // Volume and vibration (both on by default)
        val maxVolumeSwitch = findViewById<MaterialSwitch>(R.id.switchMaxVolume)
        maxVolumeSwitch.isChecked = prefs.getBoolean(Prefs.RING_MAX_VOLUME, true)
        maxVolumeSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.RING_MAX_VOLUME, isChecked).apply()
        }
        val vibrateSwitch = findViewById<MaterialSwitch>(R.id.switchVibrate)
        vibrateSwitch.isChecked = prefs.getBoolean(Prefs.RING_VIBRATE, true)
        vibrateSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.RING_VIBRATE, isChecked).apply()
        }

        // Texts sent back to the person who rang. Empty = send nothing.
        bindReplyField(R.id.editReplyAccept, Prefs.REPLY_ACCEPT, Prefs.DEFAULT_REPLY_ACCEPT)
        bindReplyField(R.id.editReplyDecline, Prefs.REPLY_DECLINE, Prefs.DEFAULT_REPLY_DECLINE)
        bindReplyField(R.id.editReplyNoAnswer, Prefs.REPLY_NO_ANSWER, Prefs.DEFAULT_REPLY_NO_ANSWER)

        findViewById<Button>(R.id.buttonPickRingtone).setOnClickListener { openRingtonePicker() }
        findViewById<Button>(R.id.buttonTestRingtone).setOnClickListener { toggleTest() }
        findViewById<Button>(R.id.buttonStopRing).setOnClickListener { RingAction.stop(this) }

        bindRingVoice()
    }

    // ---------------------------------------------------------------- Spoken Marathi sentences

    /** "Say the sender's name instead of the ringtone": the switch, the sentence and the name list. */
    private fun bindRingVoice() {
        val speakSwitch = findViewById<MaterialSwitch>(R.id.switchRingSpeak)
        speakSwitch.isChecked = prefs.getBoolean(Prefs.RING_SPEAK, false)
        speakSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.RING_SPEAK, isChecked).apply()
        }

        val sentenceInput = findViewById<EditText>(R.id.editRingSentence)
        sentenceInput.setText(prefs.getString(Prefs.RING_SPEAK_TEMPLATE, Prefs.DEFAULT_RING_SPEAK_TEMPLATE))
        sentenceInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.RING_SPEAK_TEMPLATE, it.toString().trim()).apply()
        }

        val namesInput = findViewById<EditText>(R.id.editSpokenNames)
        namesInput.setText(prefs.getString(Prefs.SPOKEN_NAMES, ""))
        namesInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.SPOKEN_NAMES, it.toString()).apply()
        }

        findViewById<Button>(R.id.buttonTestVoice).setOnClickListener {
            val template = sentenceInput.text.toString().trim()
                .ifBlank { Prefs.DEFAULT_RING_SPEAK_TEMPLATE }
            speakSample(SpokenNames.sentence(this, template, "Vivek"))
        }
    }

    /** The "Payment alert (Marathi)" card. */
    private fun bindPayments() {
        val paySwitch = findViewById<MaterialSwitch>(R.id.switchPay)
        paySwitch.isChecked = prefs.getBoolean(Prefs.PAY_ENABLED, false)
        paySwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.PAY_ENABLED, isChecked).apply()
        }

        val sentenceInput = findViewById<EditText>(R.id.editPaySentence)
        sentenceInput.setText(prefs.getString(Prefs.PAY_TEMPLATE, Prefs.DEFAULT_PAY_TEMPLATE))
        sentenceInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.PAY_TEMPLATE, it.toString().trim()).apply()
        }

        val sendersInput = findViewById<EditText>(R.id.editPaySenders)
        sendersInput.setText(prefs.getString(Prefs.PAY_SENDERS, ""))
        sendersInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.PAY_SENDERS, it.toString().trim()).apply()
        }

        val accountInput = findViewById<EditText>(R.id.editPayAccount)
        accountInput.setText(prefs.getString(Prefs.PAY_ACCOUNT_DIGITS, ""))
        accountInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.PAY_ACCOUNT_DIGITS, it.toString().trim()).apply()
        }

        findViewById<Button>(R.id.buttonPayReset).setOnClickListener {
            PaymentGuard.reset(this)
            Toast.makeText(this, "Saved balances and references forgotten.", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.buttonTestPay).setOnClickListener {
            val template = sentenceInput.text.toString().trim().ifBlank { Prefs.DEFAULT_PAY_TEMPLATE }
            speakSample(PaymentAlert.sentence(template, PaymentAlert.Credit(500, 0)))
        }
    }

    /** Plays a sample sentence once. If the phone has no Marathi voice, offers to install it. */
    private fun speakSample(sentence: String) {
        testSpeaker?.shutdown()
        testSpeaker = MarathiSpeaker(this) { ready ->
            val current = testSpeaker
            if (ready && current != null) current.speak(sentence, 1) else offerVoiceInstall()
        }
    }

    private fun offerVoiceInstall() {
        Toast.makeText(
            this,
            "No Marathi voice on this phone. Install it, then try again.",
            Toast.LENGTH_LONG
        ).show()
        try {
            startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        } catch (e: Exception) {
            try {
                startActivity(Intent("com.android.settings.TTS_SETTINGS"))
            } catch (_: Exception) {
            }
        }
    }

    private fun bindReplyField(viewId: Int, key: String, defaultText: String) {
        val field = findViewById<EditText>(viewId)
        field.setText(prefs.getString(key, defaultText))
        field.doAfterTextChanged {
            prefs.edit().putString(key, it.toString().trim()).apply()
        }
    }

    private fun openRingtonePicker() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select ringtone")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, RingtonePlayer.savedUri(this@MainActivity))
        }
        pickRingtone.launch(intent)
    }

    private fun showRingtoneName() {
        val title = try {
            RingtoneManager.getRingtone(this, RingtonePlayer.savedUri(this))?.getTitle(this)
        } catch (e: Exception) {
            null
        }
        ringtoneName.text = "Ringtone: ${title ?: "Default"}"
    }

    // Tap once to hear 3 seconds, tap again to stop. It uses the phone's current alarm volume.
    private fun toggleTest() {
        if (testPlayer != null) {
            stopTest()
            return
        }
        testPlayer = RingtonePlayer.createSaved(this)
        testHandler.postDelayed(stopTestRunnable, 3000)
    }

    private fun stopTest() {
        testHandler.removeCallbacks(stopTestRunnable)
        RingtonePlayer.stop(testPlayer)
        testPlayer = null
    }

    // ---------------------------------------------------------------- Theme

    private fun bindTheme() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.toggleTheme)
        group.check(
            when (prefs.getString(Prefs.THEME_MODE, "system")) {
                "light" -> R.id.btnThemeLight
                "dark" -> R.id.btnThemeDark
                else -> R.id.btnThemeSystem
            }
        )
        group.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.btnThemeLight -> "light"
                R.id.btnThemeDark -> "dark"
                else -> "system"
            }
            if (mode == prefs.getString(Prefs.THEME_MODE, "system")) return@addOnButtonCheckedListener
            prefs.edit().putString(Prefs.THEME_MODE, mode).apply()
            // Changing the mode restarts this screen with the new colours.
            AppCompatDelegate.setDefaultNightMode(ThemeSettings.mode(this))
        }
    }
}
