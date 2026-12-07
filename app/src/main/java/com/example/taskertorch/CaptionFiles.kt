package com.example.taskertorch

import android.content.Context
import java.io.File

/** Where the saved text files live (inside the app, private to it). */
object CaptionFiles {

    fun dir(context: Context): File = File(context.filesDir, "captures").apply { mkdirs() }

    /** A file-name-safe version of the video name. English letters, digits and Hindi letters are kept. */
    fun safeName(name: String): String =
        name.trim()
            .replace(Regex("[^A-Za-z0-9ऀ-ॿ_-]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "video" }

    /** All saved files, newest first. */
    fun list(context: Context): List<File> =
        dir(context).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    /** The newest saved file whose name ends with [suffix], for example "_transcript.txt". */
    fun newest(context: Context, suffix: String): File? =
        list(context).firstOrNull { it.name.endsWith(suffix) }
}
