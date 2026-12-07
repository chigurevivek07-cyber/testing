package com.example.taskertorch

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One capture, from Start to the end of the video. The thinking is done by [CaptionEngine];
 * this class connects it to the phone: it saves the files, shows warnings, and sends the SMS.
 *
 * Three files are saved for every video:
 *  - RAW LOG: every change of every text on Telegram's screen, as it happens (nothing removed);
 *  - TRANSCRIPT: the full caption text, with the real video times described in [CaptionEngine];
 *  - KEY REPORT: which text boxes were found, for checking.
 *
 * Everything here runs on the main thread.
 */
object CaptionSession {

    /** A text found on Telegram's screen. [key] says which box it came from. */
    class NodeText(val key: String, val text: String)

    /** What was saved when a capture finished. */
    class Saved(val name: String, val words: Int, val reason: String)

    var active = false
        private set
    var serviceConnected = false
    var speed = 2.0
        private set
    var readCount = 0
        private set
    var lastPackage = ""
        private set
    var lastWarning = ""
        private set

    private var engine: CaptionEngine? = null
    private var appContext: Context? = null
    private var rawWriter: BufferedWriter? = null
    private var rawFile: File? = null
    private var startElapsed = 0L
    private var startWall = 0L
    private var lastPauseSms = 0L

    private val lastRawTextByKey = HashMap<String, String>()
    private val handler = Handler(Looper.getMainLooper())

    // Once a second: look for a pause, missing captions, the end of the video, leaving the video,
    // and make sure the raw log is on disk.
    private val ticker = object : Runnable {
        override fun run() {
            if (!active) return
            engine?.tick(now())
            try {
                rawWriter?.flush()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            handler.postDelayed(this, 1000)
        }
    }

    private val listener = object : CaptionEngine.Listener {
        override fun onWarning(title: String, message: String) {
            lastWarning = "$title: $message"
            appContext?.let { CaptionAlerts.notify(it, title, message, CaptionAlerts.ID_WARNING) }
        }

        override fun onPaused(positionSec: Long, durationSec: Long) {
            sendPauseSms(positionSec, durationSec)
        }

        override fun onAutoStop(reason: String) {
            // Not inside the engine's own call: stop a moment later.
            handler.post { autoStop(reason) }
        }
    }

    // ------------------------------------------------------------------ start / stop

    /** [typedName] may be empty: the video's name is then read from Telegram. */
    fun start(context: Context, typedName: String, speed: Double) {
        if (active) return
        appContext = context.applicationContext
        this.speed = speed
        readCount = 0
        lastWarning = ""
        lastPauseSms = 0L
        lastRawTextByKey.clear()
        startElapsed = SystemClock.elapsedRealtime()
        startWall = System.currentTimeMillis()
        engine = CaptionEngine(speed, typedName, listener)

        // The video's name is not known yet, so the raw log has a temporary name until the end.
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(startWall))
        val file = File(CaptionFiles.dir(context), "unfinished_${stamp}_raw.txt")
        val writer = BufferedWriter(OutputStreamWriter(FileOutputStream(file), Charsets.UTF_8))
        writer.write("CaptionKeeper RAW LOG\n")
        writer.write("Every change of every text that was on Telegram's screen. NOTHING is removed.\n")
        writer.write("A line break inside a text is shown as  ⏎ .\n")
        writer.write("Each line: [phone time] +time since Start | video time | box | text\n")
        writer.write("================================================================\n")
        rawWriter = writer
        rawFile = file

        active = true
        handler.postDelayed(ticker, 1000)
    }

    /**
     * Ends the capture and writes the files. Null if nothing was running.
     * [reason] is why it stopped; null means "you pressed Stop".
     */
    fun stop(context: Context, reason: String? = null): Saved? {
        val e = engine ?: return null
        if (!active) return null
        active = false
        handler.removeCallbacks(ticker)
        try {
            rawWriter?.flush()
            rawWriter?.close()
        } catch (ex: Exception) {
            ex.printStackTrace()
        }
        rawWriter = null

        val result = e.finish(reason)
        val dir = CaptionFiles.dir(context)
        val base = CaptionFiles.safeName(result.name) + "_" +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(startWall))
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val markEvery = if (prefs.getBoolean(Prefs.CAP_MARKS, true)) 5 else 0
        val capturedAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(startWall))

        File(dir, base + "_transcript.txt")
            .writeText(result.render(markEvery, capturedAt), Charsets.UTF_8)
        File(dir, base + "_keys.txt").writeText(e.keyReport(), Charsets.UTF_8)
        rawFile?.renameTo(File(dir, base + "_raw.txt"))

        val info = JSONObject()
            .put("name", result.name)
            .put("savedAt", System.currentTimeMillis())
            .put("durationSec", result.durationSec)
            .put("startSec", result.startSec)
            .put("endSec", result.endSec)
            .put("words", result.words)
            .put("reason", result.stopReason)
        File(dir, base + "_info.json").writeText(info.toString(), Charsets.UTF_8)

        return Saved(result.name, result.words, result.stopReason)
    }

    private fun autoStop(reason: String) {
        val context = appContext ?: return
        val saved = stop(context, reason) ?: return
        CaptionAlerts.notify(
            context,
            "Captions saved",
            "${saved.name}: ${saved.words} words (${saved.reason}).",
            CaptionAlerts.ID_SAVED
        )
    }

    // ------------------------------------------------------------------ from the service

    fun noteEvent(packageName: String) {
        if (active) lastPackage = packageName
    }

    /** The service read the screen. [texts] is every visible text found in the Telegram windows. */
    fun onScreenTexts(texts: List<NodeText>) {
        val e = engine ?: return
        if (!active) return
        if (texts.isNotEmpty()) readCount++

        val nowMs = now()
        e.onScreen(nowMs, texts.map { CaptionEngine.Node(it.key, it.text) })

        // The raw log: every change of every text.
        val video = CaptionEngine.hms(e.positionSec())
        for (item in texts) {
            if (lastRawTextByKey[item.key] == item.text) continue
            lastRawTextByKey[item.key] = item.text
            writeRaw(nowMs - startElapsed, video, item)
        }
    }

    // ------------------------------------------------------------------ for the screen

    fun engine(): CaptionEngine? = engine

    fun elapsedMs(): Long = if (active) now() - startElapsed else 0L

    // ------------------------------------------------------------------ helpers

    private fun now() = SystemClock.elapsedRealtime()

    private fun writeRaw(elapsed: Long, video: String, item: NodeText) {
        val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val oneLine = item.text.replace("\r\n", " ⏎ ").replace("\n", " ⏎ ")
        try {
            rawWriter?.write("[$clock] +${hms(elapsed)} | $video | ${item.key} | $oneLine\n")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** Text the user's own number when the video is paused (if switched on in the card). */
    private fun sendPauseSms(positionSec: Long, durationSec: Long) {
        val context = appContext ?: return
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(Prefs.CAP_SMS, false)) return

        val number = (prefs.getString(Prefs.CAP_NUMBER, "") ?: "").filter { it.isDigit() || it == '+' }
        if (number.count { it.isDigit() } < 8) return

        val time = SystemClock.elapsedRealtime()
        if (lastPauseSms != 0L && time - lastPauseSms < 60_000) return // at most one a minute
        lastPauseSms = time

        val name = engine?.name() ?: "video"
        val text = "Aquire: \"$name\" is paused at ${CaptionEngine.hms(positionSec)} of ${CaptionEngine.hms(durationSec)}."
        SmsReply.send(context, number, text, -1)
    }

    fun hms(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }
}
