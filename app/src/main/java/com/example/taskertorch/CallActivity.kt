package com.example.taskertorch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** Call-style screen with a green Accept and a red Decline button. */
class CallActivity : AppCompatActivity() {

    private var sender: String = ""
    private var subscriptionId: Int = -1

    // The service tells us when ringing has ended (timeout, Stop...), so we close too.
    private val finishReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        setContentView(R.layout.activity_call)

        readExtras(intent)

        findViewById<Button>(R.id.buttonAccept).setOnClickListener { answer(RingService.ACTION_ACCEPT) }
        findViewById<Button>(R.id.buttonDecline).setOnClickListener { answer(RingService.ACTION_DECLINE) }

        ContextCompat.registerReceiver(
            this,
            finishReceiver,
            IntentFilter(RingService.ACTION_FINISHED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readExtras(intent)
    }

    override fun onDestroy() {
        unregisterReceiver(finishReceiver)
        super.onDestroy()
    }

    private fun readExtras(source: Intent) {
        sender = source.getStringExtra(RingService.EXTRA_SENDER) ?: ""
        subscriptionId = source.getIntExtra(RingService.EXTRA_SUB_ID, -1)
        val name = source.getStringExtra(RingService.EXTRA_NAME) ?: ""
        CallScreen.bind(findViewById(android.R.id.content), name, sender)
    }

    private fun answer(action: String) {
        RingAction.respond(this, action, sender, subscriptionId)
        finish()
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
