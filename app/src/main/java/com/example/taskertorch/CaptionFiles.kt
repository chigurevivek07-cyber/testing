package com.example.taskertorch

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where the saved caption files live (inside the app, private to it), and the library of captures. */
object CaptionFiles {

    /** One capture in the library. The files can be null if they are missing. */
    class Entry(
        val title: String,
        val details: String,
        val transcript: File?,
        val raw: File?,
        val keys: File?,
        val info: File?
    ) {
        fun allFiles(): List<File> = listOfNotNull(transcript, raw, keys, info)
    }

    fun dir(context: Context): File = File(context.filesDir, "captures").apply { mkdirs() }

    /** A file-name-safe version of the video name. English letters, digits and Hindi letters are kept. */
    fun safeName(name: String): String =
        name.trim()
            .replace(Regex("[^A-Za-z0-9ऀ-ॿ_-]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "video" }

    /** The captures, newest first. */
    fun entries(context: Context): List<Entry> {
        val files = dir(context).listFiles()?.filter { it.isFile } ?: return emptyList()
        val result = ArrayList<Pair<Long, Entry>>()

        for (info in files.filter { it.name.endsWith("_info.json") }) {
            val base = info.name.removeSuffix("_info.json")
            val json = try {
                JSONObject(info.readText(Charsets.UTF_8))
            } catch (e: Exception) {
                JSONObject()
            }
            val duration = json.optLong("durationSec", -1)
            val saved = json.optLong("savedAt", info.lastModified())
            val details = "Video length ${CaptionEngine.hms(duration)}  ·  ${json.optInt("words", 0)} words  ·  " +
                SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(saved))
            result.add(
                saved to Entry(
                    title = json.optString("name", base),
                    details = details,
                    transcript = File(dir(context), base + "_transcript.txt").takeIf { it.exists() },
                    raw = File(dir(context), base + "_raw.txt").takeIf { it.exists() },
                    keys = File(dir(context), base + "_keys.txt").takeIf { it.exists() },
                    info = info
                )
            )
        }

        // A capture that was cut short (the app was closed before it finished) leaves only its raw log.
        for (raw in files.filter { it.name.startsWith("unfinished_") && it.name.endsWith("_raw.txt") }) {
            result.add(
                raw.lastModified() to Entry(
                    title = "Unfinished capture",
                    details = "The capture did not finish. Only the raw log was saved.  ·  " +
                        SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(raw.lastModified())),
                    transcript = null,
                    raw = raw,
                    keys = null,
                    info = null
                )
            )
        }
        return result.sortedByDescending { it.first }.map { it.second }
    }

    fun delete(entry: Entry) {
        entry.allFiles().forEach { it.delete() }
    }

    /** Changes whenever a file is added or removed, so the screen knows when to redraw the library. */
    fun signature(context: Context): String =
        (dir(context).listFiles() ?: emptyArray<File>())
            .joinToString("|") { "${it.name}:${it.length() / 512}" }
}
