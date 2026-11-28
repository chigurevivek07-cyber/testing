package com.example.taskertorch

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

/** Fills in the caller's name and number on the call screen (used by the activity and the overlay). */
object CallScreen {
    fun bind(root: View, name: String, number: String) {
        val title = root.findViewById<TextView>(R.id.textCaller)
        val subtitle = root.findViewById<TextView>(R.id.textNumber)
        when {
            name.isNotBlank() -> {
                title.text = name
                subtitle.text = number
                subtitle.visibility = if (number.isBlank()) View.GONE else View.VISIBLE
            }
            number.isNotBlank() -> {
                title.text = number
                subtitle.text = "Not in your contacts"
                subtitle.visibility = View.VISIBLE
            }
            else -> {
                title.text = "Unknown number"
                subtitle.visibility = View.GONE
            }
        }
    }
}

/**
 * The call screen drawn on top of other apps. Android only opens a full-screen call
 * screen by itself when the phone is locked; while you are using the phone this overlay
 * shows the same screen. It needs "Display over other apps" to be allowed.
 */
class CallOverlay(private val context: Context) {

    private var view: View? = null
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    fun isAllowed(): Boolean = Settings.canDrawOverlays(context)

    /** Returns true if the overlay is on screen. */
    fun show(name: String, number: String, onAccept: () -> Unit, onDecline: () -> Unit): Boolean {
        if (!isAllowed()) return false
        hide()
        return try {
            val themed = ContextThemeWrapper(context, R.style.Theme_Aquire)
            val root = LayoutInflater.from(themed).inflate(R.layout.activity_call, null)
            CallScreen.bind(root, name, number)
            root.findViewById<Button>(R.id.buttonAccept).setOnClickListener { onAccept() }
            root.findViewById<Button>(R.id.buttonDecline).setOnClickListener { onDecline() }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT
            )
            windowManager.addView(root, params)
            view = root
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun hide() {
        view?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        view = null
    }
}
