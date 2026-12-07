package com.example.taskertorch

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

/**
 * The "Captions" card: saves the live captions that Telegram shows while a video plays.
 *
 * Press Start, then play the video in Telegram. Saving begins by itself with the first caption and
 * ends by itself when the video ends or you leave it. Nothing is summarised or cut.
 */
class CaptionCard(private val activity: AppCompatActivity) {

    private val prefs by lazy { activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private lateinit var serviceStatus: TextView
    private lateinit var status: TextView
    private lateinit var preview: TextView
    private lateinit var nameInput: EditText
    private lateinit var library: LinearLayout

    private var speed = 2.0
    private var librarySignature = ""

    fun bind() {
        serviceStatus = activity.findViewById(R.id.capServiceStatus)
        status = activity.findViewById(R.id.capStatus)
        preview = activity.findViewById(R.id.capPreview)
        nameInput = activity.findViewById(R.id.capVideoName)
        library = activity.findViewById(R.id.capLibrary)

        activity.findViewById<Button>(R.id.capOpenAccessibility).setOnClickListener {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        activity.findViewById<Button>(R.id.capOpenAppInfo).setOnClickListener {
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")
                )
            )
        }

        // Playback speed: used to judge whether the video played normally between two captions.
        val speedGroup = activity.findViewById<MaterialButtonToggleGroup>(R.id.capToggleSpeed)
        speedGroup.check(R.id.capSpeed2)
        speedGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                speed = when (checkedId) {
                    R.id.capSpeed1 -> 1.0
                    R.id.capSpeed15 -> 1.5
                    R.id.capSpeed3 -> 3.0
                    R.id.capSpeed4 -> 4.0
                    R.id.capSpeed5 -> 5.0
                    else -> 2.0
                }
            }
        }

        // Options
        val marksSwitch = activity.findViewById<MaterialSwitch>(R.id.capMarksSwitch)
        marksSwitch.isChecked = prefs.getBoolean(Prefs.CAP_MARKS, true)
        marksSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.CAP_MARKS, isChecked).apply()
        }
        val smsSwitch = activity.findViewById<MaterialSwitch>(R.id.capSmsSwitch)
        smsSwitch.isChecked = prefs.getBoolean(Prefs.CAP_SMS, false)
        smsSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Prefs.CAP_SMS, isChecked).apply()
        }
        val numberInput = activity.findViewById<EditText>(R.id.capAlertNumber)
        numberInput.setText(prefs.getString(Prefs.CAP_NUMBER, ""))
        numberInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.CAP_NUMBER, it.toString().trim()).apply()
        }

        activity.findViewById<Button>(R.id.capStart).setOnClickListener { startCapture() }
        activity.findViewById<Button>(R.id.capStop).setOnClickListener { stopCapture() }

        refresh()
    }

    /** Call from the screen's onResume: starts updating the live view every second. */
    fun onResume() {
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    /** Call from the screen's onPause. A capture that is running keeps running. */
    fun onPause() {
        handler.removeCallbacks(tick)
    }

    // ------------------------------------------------------------------ capture

    private fun startCapture() {
        if (CaptionSession.active) {
            toast("Already capturing.")
            return
        }
        if (!isServiceEnabled()) {
            toast("First switch Aquire on in Accessibility settings (Step 1 in this card).")
            return
        }
        // Empty name is fine: the name is then taken from Telegram.
        val typedName = nameInput.text.toString().trim()
        try {
            CaptionSession.start(activity, typedName, speed)
        } catch (e: Exception) {
            e.printStackTrace()
            toast("Could not start: ${e.message}")
            return
        }
        toast("Ready. Now open the video in Telegram, turn captions on, and play it.")
        refresh()
    }

    private fun stopCapture() {
        val saved = CaptionSession.stop(activity)
        if (saved == null) {
            toast("Nothing is running.")
        } else {
            toast("Saved \"${saved.name}\": ${saved.words} words.")
        }
        refresh()
    }

    // ------------------------------------------------------------------ screen

    private fun refresh() {
        serviceStatus.text = if (isServiceEnabled()) {
            "✔  Aquire is switched on in Accessibility"
        } else {
            "✘  Not switched on yet"
        }
        status.text = statusText()

        val text = CaptionSession.engine()?.preview(8).orEmpty()
        preview.text = when {
            text.isNotBlank() -> text
            CaptionSession.active -> "(no captions seen yet)"
            else -> "(nothing captured yet)"
        }

        // Redraw the library only when a file was added or removed.
        val signature = CaptionFiles.signature(activity)
        if (signature != librarySignature) {
            librarySignature = signature
            showLibrary()
        }
    }

    private fun statusText(): String {
        val engine = CaptionSession.engine()
        if (!CaptionSession.active || engine == null) return "Not capturing."

        val builder = StringBuilder()
        if (engine.captionsFound()) {
            builder.append("CAPTURING: ${engine.name()}\n")
        } else {
            builder.append("WAITING for the first caption: ${engine.name()}\n")
        }
        if (engine.positionSec() >= 0) {
            builder.append(
                "Video time: ${CaptionEngine.hms(engine.positionSec())} / ${CaptionEngine.hms(engine.durationSec())}\n"
            )
        } else {
            builder.append("Video time: not seen yet. Open the video in Telegram.\n")
        }
        builder.append("Caption lines saved: ${engine.captionLines()}")

        if (CaptionSession.lastWarning.isNotBlank()) {
            builder.append("\n\nLast warning: ${CaptionSession.lastWarning}")
        }
        if (CaptionSession.elapsedMs() > 20_000 && CaptionSession.readCount == 0) {
            builder.append(
                "\n\nNo text from Telegram yet. Is Telegram open with the video playing?" +
                    " Last app seen: ${CaptionSession.lastPackage.ifBlank { "none" }}"
            )
        }
        return builder.toString()
    }

    // ------------------------------------------------------------------ library

    private fun showLibrary() {
        library.removeAllViews()
        val entries = CaptionFiles.entries(activity)
        if (entries.isEmpty()) {
            val empty = TextView(activity)
            empty.text = "No captures yet."
            library.addView(empty)
            return
        }
        for (entry in entries) {
            val row = LayoutInflater.from(activity).inflate(R.layout.item_capture, library, false)
            row.findViewById<TextView>(R.id.capItemTitle).text = entry.title
            row.findViewById<TextView>(R.id.capItemDetails).text = entry.details
            row.findViewById<TextView>(R.id.capItemTranscript).setOnClickListener { share(entry.transcript) }
            row.findViewById<TextView>(R.id.capItemRaw).setOnClickListener { share(entry.raw) }
            row.findViewById<TextView>(R.id.capItemKeys).setOnClickListener { share(entry.keys) }
            row.findViewById<TextView>(R.id.capItemDelete).setOnClickListener { confirmDelete(entry) }
            library.addView(row)
        }
    }

    private fun confirmDelete(entry: CaptionFiles.Entry) {
        AlertDialog.Builder(activity)
            .setTitle("Delete \"${entry.title}\"?")
            .setMessage("This removes its transcript, raw log and key report from this phone.")
            .setPositiveButton("Delete") { _, _ ->
                CaptionFiles.delete(entry)
                refresh()
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun share(file: File?) {
        if (file == null || !file.exists()) {
            toast("That file is not available.")
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
    }

    // ------------------------------------------------------------------ helpers

    /** True when Aquire's caption reader is switched on in Settings > Accessibility. */
    private fun isServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val component = ComponentName(activity, CaptionService::class.java)
        val full = component.flattenToString()
        val short = component.flattenToShortString()
        return enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
}
