package com.example.taskertorch

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One capture, from Start to Stop. The screen-reading service hands it every piece of text
 * that Telegram shows. Nothing is thrown away:
 *
 *  - the RAW LOG gets every change of every text, as it happens (saved to the file every 3 seconds);
 *  - at Stop, the caption box is picked out and its changes are joined into a full TRANSCRIPT;
 *  - a KEYS report shows which text boxes changed most, so the right one can be checked.
 *
 * Everything here runs on the main thread.
 */
object CaptionSession {

    /** A text found on Telegram's screen. [key] says which box it came from. */
    class NodeText(val key: String, val text: String)

    class Result(
        val transcript: File,
        val raw: File,
        val keys: File,
        val captionKey: String?,
        val lines: Int
    )

    var active = false
        private set
    var serviceConnected = false
    var videoName = ""
        private set
    var speed = 2.0
        private set

    // Counters shown on screen
    var eventCount = 0
        private set
    var readCount = 0
        private set
    var changeCount = 0
        private set
    var lastPackage = ""
        private set

    private var startElapsed = 0L
    private var startWall = 0L
    private var baseName = ""
    private var rawWriter: BufferedWriter? = null

    private val lastTextByKey = HashMap<String, String>()
    private val snapshotsByKey = HashMap<String, ArrayList<TranscriptMerger.Snapshot>>()

    private val handler = Handler(Looper.getMainLooper())
    private val flusher = object : Runnable {
        override fun run() {
            try {
                rawWriter?.flush()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            if (active) handler.postDelayed(this, 3000)
        }
    }

    // ------------------------------------------------------------------ start / stop

    fun start(context: Context, name: String, speed: Double) {
        if (active) return
        videoName = name
        this.speed = speed
        eventCount = 0
        readCount = 0
        changeCount = 0
        lastTextByKey.clear()
        snapshotsByKey.clear()
        startElapsed = SystemClock.elapsedRealtime()
        startWall = System.currentTimeMillis()
        baseName = CaptionFiles.safeName(name) + "_" +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(startWall))

        val rawFile = File(CaptionFiles.dir(context), baseName + "_raw.txt")
        val writer = BufferedWriter(OutputStreamWriter(FileOutputStream(rawFile), Charsets.UTF_8))
        writer.write("CaptionKeeper RAW LOG for: $name\n")
        writer.write("Every change of every text that was on Telegram's screen. NOTHING is removed.\n")
        writer.write("A line break inside a text is shown as  ⏎ . Each line: [phone time] +real time | box | text\n")
        writer.write("================================================================\n")
        rawWriter = writer

        active = true
        handler.postDelayed(flusher, 3000)
    }

    /** Ends the capture and writes the transcript and the key report. Null if nothing was running. */
    fun stop(context: Context): Result? {
        if (!active) return null
        active = false
        handler.removeCallbacks(flusher)
        try {
            rawWriter?.flush()
            rawWriter?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        rawWriter = null

        val dir = CaptionFiles.dir(context)
        val rawFile = File(dir, baseName + "_raw.txt")
        val key = pickCaptionKey()
        val snapshots = (if (key != null) snapshotsByKey[key] else null)
            ?: ArrayList<TranscriptMerger.Snapshot>()
        val segments = TranscriptMerger.merge(snapshots)

        val transcriptFile = File(dir, baseName + "_transcript.txt")
        transcriptFile.writeText(buildTranscript(key, snapshots.size, segments), Charsets.UTF_8)
        val keysFile = File(dir, baseName + "_keys.txt")
        keysFile.writeText(buildKeyReport(), Charsets.UTF_8)

        return Result(transcriptFile, rawFile, keysFile, key, segments.size)
    }

    // ------------------------------------------------------------------ from the service

    /** The service saw an accessibility event from Telegram. */
    fun noteEvent(packageName: String) {
        if (!active) return
        eventCount++
        lastPackage = packageName
    }

    /** The service read the screen. [texts] is every visible text found in the Telegram windows. */
    fun onScreenTexts(texts: List<NodeText>) {
        if (!active) return
        if (texts.isNotEmpty()) readCount++
        val elapsed = SystemClock.elapsedRealtime() - startElapsed

        for (item in texts) {
            if (lastTextByKey[item.key] == item.text) continue // unchanged since last time
            lastTextByKey[item.key] = item.text
            snapshotsByKey.getOrPut(item.key) { ArrayList() }
                .add(TranscriptMerger.Snapshot(elapsed, item.text))
            changeCount++
            writeRaw(elapsed, item)
        }
    }

    // ------------------------------------------------------------------ for the screen

    fun elapsedMs(): Long = if (active) SystemClock.elapsedRealtime() - startElapsed else 0L

    /** The key of the box that looks like the caption box right now, or null if none yet. */
    fun currentCaptionKey(): String? = pickCaptionKey()

    /** The last few caption texts, for the live view. */
    fun preview(count: Int): String {
        val key = pickCaptionKey() ?: return ""
        val list = snapshotsByKey[key] ?: return ""
        return list.takeLast(count).joinToString("\n\n") { it.text }
    }

    // ------------------------------------------------------------------ picking the caption box

    // Text like "12:34" or "12:34 / 1:59:00" is the video's time display, not a caption.
    private val TIME_LIKE = Regex("^[0-9: /.\\-]+$")

    /**
     * The caption box is the text box that changes most often and holds sentence-length text.
     * (Chat names, buttons and the video clock either never change or are short.)
     */
    private fun pickCaptionKey(): String? {
        var best: String? = null
        var bestScore = 0.0
        for ((key, list) in snapshotsByKey) {
            val usable = list.filter { it.text.length >= 6 && !TIME_LIKE.matches(it.text) }
            if (usable.size < 3) continue
            val average = usable.sumOf { it.text.length } / usable.size
            if (average < 10) continue
            val score = usable.size.toDouble() * minOf(average, 60)
            if (score > bestScore) {
                bestScore = score
                best = key
            }
        }
        return best
    }

    // ------------------------------------------------------------------ files

    private fun writeRaw(elapsed: Long, item: NodeText) {
        val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val oneLine = item.text.replace("\r\n", " ⏎ ").replace("\n", " ⏎ ")
        try {
            rawWriter?.write("[$clock] +${hms(elapsed)} | ${item.key} | $oneLine\n")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun buildTranscript(
        key: String?,
        updates: Int,
        segments: List<TranscriptMerger.Segment>
    ): String {
        val builder = StringBuilder()
        builder.append("CaptionKeeper transcript\n")
        builder.append("Video: $videoName\n")
        builder.append(
            "Captured: " +
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(startWall)) +
                " (phone time)\n"
        )
        builder.append("Playback speed: ${speedText()}\n")
        builder.append("Times below = estimated VIDEO time (real time x speed). Pauses and skips make them approximate.\n")
        builder.append("Caption box used: ${key ?: "none found"}  ($updates caption updates)\n")
        builder.append("Lines: ${segments.size}\n")
        builder.append("Nothing is summarised or shortened. The raw log has every single change.\n")
        builder.append("================================================================\n\n")

        if (key == null) {
            builder.append(
                "No caption text was found on Telegram's screen.\n" +
                    "Open the _keys file and the _raw file: they show what Telegram's screen did contain.\n"
            )
            return builder.toString()
        }
        for (segment in segments) {
            val videoMs = (segment.startMs * speed).toLong()
            builder.append("[${hms(videoMs)}] ${segment.text}\n")
        }
        return builder.toString()
    }

    private fun buildKeyReport(): String {
        val builder = StringBuilder()
        builder.append("CaptionKeeper key report for: $videoName\n")
        builder.append("Which text boxes on Telegram's screen changed, and how often.\n")
        builder.append("The caption box should be near the top: many changes and sentence-length text.\n")
        builder.append("Telegram windows read: $readCount   Accessibility events: $eventCount   Last app: $lastPackage\n")
        builder.append("================================================================\n\n")

        val rows = snapshotsByKey.entries.sortedByDescending { it.value.size }.take(60)
        if (rows.isEmpty()) builder.append("No text at all was read from Telegram.\n")
        for ((key, list) in rows) {
            val average = if (list.isEmpty()) 0 else list.sumOf { it.text.length } / list.size
            builder.append("$key\n")
            builder.append("   changes: ${list.size}   average length: $average\n")
            builder.append("   first:  ${list.first().text.replace("\n", " ⏎ ").take(120)}\n")
            builder.append("   last:   ${list.last().text.replace("\n", " ⏎ ").take(120)}\n\n")
        }
        return builder.toString()
    }

    private fun speedText(): String = if (speed % 1.0 == 0.0) "${speed.toInt()}x" else "${speed}x"

    fun hms(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }
}
