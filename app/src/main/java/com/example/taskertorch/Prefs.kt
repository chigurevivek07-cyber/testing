package com.example.taskertorch

/** Names of the saved settings. */
object Prefs {
    const val FILE = "tasker_clone_prefs"
    const val RING_ENABLED = "profile_ring_enabled"
    const val RING_KEYWORD = "ring_keyword"
    const val RINGTONE_URI = "ringtone_uri"

    // Allowed sender (optional; applies to torch, ring, location and TV)
    const val ALLOWED_SENDER = "allowed_sender"

    // Allowed caller (REQUIRED for "call a number"; separate from ALLOWED_SENDER)
    const val ALLOWED_CALLER = "allowed_caller"

    // Text messages sent back to the person who texted "ring"
    const val REPLY_ACCEPT = "reply_accept"
    const val REPLY_DECLINE = "reply_decline"
    const val REPLY_NO_ANSWER = "reply_no_answer"

    const val DEFAULT_REPLY_ACCEPT = "Received"
    const val DEFAULT_REPLY_DECLINE = "Declined"
    const val DEFAULT_REPLY_NO_ANSWER = "No answer"

    // Ring options
    const val RING_DURATION_SEC = "ring_duration_sec"      // 30, 60 or 120
    const val RING_MAX_VOLUME = "ring_max_volume"          // true = alarm volume to maximum while ringing
    const val RING_VIBRATE = "ring_vibrate"
    const val SAVED_ALARM_VOLUME = "saved_alarm_volume"    // user's own volume, kept while we raise it

    const val DEFAULT_DURATION_SEC = 60

    // Ring: say a Marathi sentence with the caller's name instead of playing the ringtone
    const val RING_SPEAK = "ring_speak"
    const val RING_SPEAK_TEMPLATE = "ring_speak_template"
    const val SPOKEN_NAMES = "spoken_names"                // lines like:  Vivek = विवेक
    const val DEFAULT_RING_SPEAK_TEMPLATE = "{name} खाली आला आहे, चावी द्या."

    // Payment voice alert (credits only, in Marathi)
    const val PAY_ENABLED = "pay_enabled"
    const val PAY_TEMPLATE = "pay_template"
    const val PAY_SENDERS = "pay_senders"                  // optional: only these bank names
    const val PAY_ACCOUNT_DIGITS = "pay_account_digits"    // optional: last digits of your account
    const val PAY_SEEN_REFS = "pay_seen_refs"              // references already announced (replay protection)
    const val PAY_LAST_BALANCES = "pay_last_balances"      // last balance seen per account (balance check)
    const val PAY_SUSPECT_BALANCES = "pay_suspect_balances" // balance of an SMS that was refused
    const val DEFAULT_PAY_TEMPLATE = "पेमेंट मिळाले, {amount}."

    // Location reply
    const val LOCATION_ENABLED = "profile_location_enabled"
    const val LOCATION_KEYWORD = "location_keyword"

    // Calling a number by SMS
    const val CALL_SMS_ENABLED = "call_sms_enabled"
    const val CALL_ALLOW_INTERNATIONAL = "call_allow_international"
    const val LAST_CALL_TIME = "last_call_time"

    // TV control
    const val DEFAULT_TV_HOST = "192.168.1.2"      // the home TV
    const val TV_SMS_ENABLED = "tv_sms_enabled"    // play news when an SMS "tv <link>" arrives
    const val CHANNELS = "tv_channels_json"        // saved news channels (name + YouTube link)
    const val TV_HOST = "tv_host"                 // the TV address (starts as DEFAULT_TV_HOST)
    const val TV_PAIRED_HOST = "tv_paired_host"    // the address we finished pairing with

    // Captions (saving Telegram's live captions)
    const val CAP_MARKS = "cap_marks"          // a small real-time mark every 5 minutes in the transcript
    const val CAP_SMS = "cap_sms"              // text a number when the video is paused
    const val CAP_NUMBER = "cap_number"        // that number

    // Look of the app: "system", "light" or "dark"
    const val THEME_MODE = "theme_mode"
}
