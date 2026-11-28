package com.example.taskertorch

import android.content.Context
import java.net.SocketTimeoutException
import javax.net.ssl.SSLSocket

/**
 * Sends commands to a paired Android TV (open a link, press a key).
 * Follows the open-source "androidtvremote2" project (Apache 2.0, by tronikos).
 *
 * Each command opens a connection, does the short hello with the TV, sends the command,
 * and closes. Call these from a background thread.
 */
object TvRemote {
    private const val REMOTE_PORT = 6466

    // Key codes (Android key codes) understood by the TV
    const val KEY_HOME = 3
    const val KEY_BACK = 4
    const val KEY_VOLUME_UP = 24
    const val KEY_VOLUME_DOWN = 25
    const val KEY_POWER = 26
    const val KEY_PLAY_PAUSE = 85
    const val KEY_STOP = 86
    const val KEY_MUTE = 164

    // Features this app offers to the TV: ping, key, power, volume, app link
    private const val FEATURES_OFFERED = 1 or 2 or 32 or 64 or 512
    private const val DIRECTION_SHORT = 3

    class RemoteException(message: String) : Exception(message)

    /** Opens [url] (for example a YouTube link) on the TV. */
    fun launchLink(context: Context, host: String, url: String) {
        withSession(context, host) { it.send(ProtoWriter().message(90) { string(1, url) }.toByteArray()) }
    }

    /** Presses a remote key on the TV, for example [KEY_VOLUME_UP]. */
    fun sendKey(context: Context, host: String, keyCode: Int) {
        withSession(context, host) {
            it.send(ProtoWriter().message(10) { int(1, keyCode); int(2, DIRECTION_SHORT) }.toByteArray())
        }
    }

    private fun withSession(context: Context, host: String, action: (Session) -> Unit) {
        val socket = TvCertificate.connect(context, host, REMOTE_PORT)
        try {
            val session = Session(socket)
            session.handshake()
            action(session)
            Thread.sleep(700) // give the TV a moment to act before we hang up
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private class Session(private val socket: SSLSocket) {
        private val input = socket.inputStream
        private val output = socket.outputStream
        private var features = FEATURES_OFFERED

        fun send(message: ByteArray) = ProtoFraming.write(output, message)

        /**
         * The hello: the TV sends its settings, we answer with ours; the TV asks us to become
         * "active", we agree; the TV may also ping us and we answer. Then we can send commands.
         */
        fun handshake() {
            var active = false
            var started = false
            val deadline = System.currentTimeMillis() + 8000

            while (System.currentTimeMillis() < deadline && !(active && started)) {
                val fields = try {
                    ProtoReader(ProtoFraming.read(input)).fields()
                } catch (e: SocketTimeoutException) {
                    if (active) break // the TV did not send "started"; go on anyway
                    throw RemoteException("The TV did not answer. Is it on, and is this phone paired?")
                }

                for (field in fields) {
                    val body = field.bytes ?: continue
                    when (field.number) {
                        1 -> { // TV settings -> reply with ours
                            val tvFeatures = ProtoReader(body).fields().find(1)?.value?.toInt() ?: 0
                            if (tvFeatures != 0) features = FEATURES_OFFERED and tvFeatures
                            send(
                                ProtoWriter().message(1) {
                                    int(1, features)
                                    message(2) {
                                        int(3, 1)
                                        string(4, "1")
                                        string(5, "atvremote")
                                        string(6, "1.0.0")
                                    }
                                }.toByteArray()
                            )
                        }
                        2 -> { // TV asks us to become active
                            send(ProtoWriter().message(2) { int(1, features) }.toByteArray())
                            active = true
                            socket.soTimeout = 1500
                        }
                        3 -> throw RemoteException("The TV reported an error. Try pairing again.")
                        8 -> { // ping -> answer with the same number
                            val value = ProtoReader(body).fields().find(1)?.value?.toInt() ?: 0
                            send(ProtoWriter().message(9) { int(1, value) }.toByteArray())
                        }
                        40 -> started = true
                    }
                }
            }
            if (!active) throw RemoteException("The TV did not finish the connection. Pair again.")
        }
    }
}
