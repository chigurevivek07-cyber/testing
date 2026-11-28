package com.example.taskertorch

/** Names of the saved settings used by the ring feature. */
object Prefs {
    const val FILE = "tasker_clone_prefs"
    const val RING_ENABLED = "profile_ring_enabled"
    const val RING_KEYWORD = "ring_keyword"
    const val RINGTONE_URI = "ringtone_uri"

    // Allowed sender (already read by the receiver; now it has a box in the app)
    const val ALLOWED_SENDER = "allowed_sender"

    // Text messages sent back to the person who texted "ring"
    const val REPLY_ACCEPT = "reply_accept"
    const val REPLY_DECLINE = "reply_decline"
    const val REPLY_NO_ANSWER = "reply_no_answer"

    const val DEFAULT_REPLY_ACCEPT = "Received"
    const val DEFAULT_REPLY_DECLINE = "Declined"
    const val DEFAULT_REPLY_NO_ANSWER = "No answer"
}
