package com.example.taskertorch

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButtonToggleGroup
import java.io.File

/**
 * The "Captions" card: saves the live captions that Telegram shows while a video plays.
 * Start a capture here, play the video in Telegram, then Stop. You get the full transcript,
 * a raw log of every change, and a key report. Nothing is summarised or cut.
 */
class CaptionCard(private val activity: AppCompatActivity) {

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

    private var speed = 2.0

    fun bind() {
        serviceStatus = activity.findViewById(R.id.capServiceStatus)
        status = activity.findViewById(R.id.capStatus)
        preview = activity.findViewById(R.id.capPreview)
        nameInput = activity.findViewById(R.id.capVideoName)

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

        // Playback speed: only used to turn real time into estimated video time in the transcript.
        val speedGroup = activity.findViewById<MaterialButtonToggleGroup>(R.id.capToggleSpeed)
        speedGroup.check(R.id.capSpeed2)
        speedGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                speed = when (checkedId) {
                    R.id.capSpeed1 -> 1.0
                    R.id.capSpeed15 -> 1.5
                    else -> 2.0
                }
            }
        }

        activity.findViewById<Button>(R.id.capStart).setOnClickListener { startCapture() }
        activity.findViewById<Button>(R.id.capStop).setOnClickListener { stopCapture() }

        activity.findViewById<Button>(R.id.capShareTranscript).setOnClickListener {
            share(CaptionFiles.newest(activity, "_transcript.txt"))
        }
        activity.findViewById<Button>(R.id.capShareRaw).setOnClickListener {
            share(CaptionFiles.newest(activity, "_raw.txt"))
        }
        activity.findViewById<Button>(R.id.capShareKeys).setOnClickListener {
            share(CaptionFiles.newest(activity, "_keys.txt"))
        }
        activity.findViewById<Button>(R.id.capAllFiles).setOnClickListener { showAllFiles() }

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
        val name = nameInput.text.toString().trim().ifBlank { "video" }
        try {
            CaptionSession.start(activity, name, speed)
        } catch (e: Exception) {
            e.printStackTrace()
            toast("Could not start: ${e.message}")
            return
        }
        toast("Capturing. Now open Telegram and play the video.")
        refresh()
    }

    private fun stopCapture() {
        val result = CaptionSession.stop(activity)
        if (result == null) {
            toast("Nothing is running.")
        } else {
            toast("Saved ${result.lines} lines. Use the Share buttons below.")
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

        val text = CaptionSession.preview(8)
        preview.text = when {
            text.isNotBlank() -> text
            CaptionSession.active -> "(no captions seen yet)"
            else -> "(nothing captured yet)"
        }
    }

    private fun statusText(): String {
        if (!CaptionSession.active) return "Not capturing."

        val elapsed = CaptionSession.elapsedMs()
        val builder = StringBuilder()
        builder.append("CAPTURING \"${CaptionSession.videoName}\"   ${CaptionSession.hms(elapsed)}\n")
        builder.append("Telegram screens read: ${CaptionSession.readCount}\n")
        builder.append("Text changes saved: ${CaptionSession.changeCount}\n")
        builder.append("Caption box found: ${CaptionSession.currentCaptionKey() ?: "looking..."}")
        if (elapsed > 20_000 && CaptionSession.readCount == 0) {
            builder.append(
                "\n\nNo text from Telegram yet. Is Telegram open with the video playing and captions on?" +
                    " Last app seen: ${CaptionSession.lastPackage.ifBlank { "none" }}"
            )
        }
        return builder.toString()
    }

    // ------------------------------------------------------------------ sharing

    private fun share(file: File?) {
        if (file == null || !file.exists()) {
            toast("No file yet. Capture a video first.")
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

    private fun showAllFiles() {
        val files = CaptionFiles.list(activity)
        if (files.isEmpty()) {
            toast("No saved files yet.")
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Tap a file to share it")
            .setItems(files.map { it.name }.toTypedArray()) { _, index -> share(files[index]) }
            .show()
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
