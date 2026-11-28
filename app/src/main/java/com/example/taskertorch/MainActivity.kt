package com.example.taskertorch

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE) }
    private lateinit var ringtoneName: TextView
    private lateinit var allowFullScreenButton: Button

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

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

        val permissions = mutableListOf(
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissions.launch(permissions.toTypedArray())

        // ---- Allowed sender (applies to torch and ring) ----
        val allowedSenderInput = findViewById<EditText>(R.id.editAllowedSender)
        allowedSenderInput.setText(prefs.getString(Prefs.ALLOWED_SENDER, ""))
        allowedSenderInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.ALLOWED_SENDER, it.toString().trim()).apply()
        }

        // ---- Torch (unchanged) ----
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

        // ---- Ring ----
        val ringKeywordInput = findViewById<EditText>(R.id.editRingKeyword)
        val ringSwitch = findViewById<MaterialSwitch>(R.id.switchRingProfile)
        ringtoneName = findViewById(R.id.textRingtoneName)

        ringKeywordInput.setText(prefs.getString(Prefs.RING_KEYWORD, "ring"))
        ringSwitch.isChecked = prefs.getBoolean(Prefs.RING_ENABLED, false)

        // The ring keyword is saved as you type, so no need to toggle the switch.
        ringKeywordInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.RING_KEYWORD, it.toString().trim()).apply()
        }
        ringSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.RING_ENABLED, isChecked).apply()
        }

        // Texts sent back to the person who rang. Empty = send nothing.
        bindReplyField(R.id.editReplyAccept, Prefs.REPLY_ACCEPT, Prefs.DEFAULT_REPLY_ACCEPT)
        bindReplyField(R.id.editReplyDecline, Prefs.REPLY_DECLINE, Prefs.DEFAULT_REPLY_DECLINE)
        bindReplyField(R.id.editReplyNoAnswer, Prefs.REPLY_NO_ANSWER, Prefs.DEFAULT_REPLY_NO_ANSWER)

        findViewById<Button>(R.id.buttonPickRingtone).setOnClickListener { openRingtonePicker() }
        findViewById<Button>(R.id.buttonStopRing).setOnClickListener { RingAction.stop(this) }

        allowFullScreenButton = findViewById(R.id.buttonAllowFullScreen)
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

        showRingtoneName()
    }

    override fun onResume() {
        super.onResume()
        // Android 14+ may block the lock-screen call screen until the user allows it.
        val blocked = Build.VERSION.SDK_INT >= 34 &&
            !(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .canUseFullScreenIntent()
        allowFullScreenButton.visibility = if (blocked) View.VISIBLE else View.GONE
    }

    private fun bindReplyField(viewId: Int, key: String, defaultText: String) {
        val field = findViewById<EditText>(viewId)
        field.setText(prefs.getString(key, defaultText))
        field.doAfterTextChanged {
            prefs.edit().putString(key, it.toString().trim()).apply()
        }
    }

    private fun savedRingtoneUri(): Uri {
        val saved = prefs.getString(Prefs.RINGTONE_URI, "") ?: ""
        return if (saved.isBlank()) {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        } else {
            Uri.parse(saved)
        }
    }

    private fun openRingtonePicker() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select ringtone")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, savedRingtoneUri())
        }
        pickRingtone.launch(intent)
    }

    private fun showRingtoneName() {
        val title = try {
            RingtoneManager.getRingtone(this, savedRingtoneUri())?.getTitle(this)
        } catch (e: Exception) {
            null
        }
        ringtoneName.text = "Ringtone: ${title ?: "Default"}"
    }
}
