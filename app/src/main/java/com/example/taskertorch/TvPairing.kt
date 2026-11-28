package com.example.taskertorch

import android.content.Context
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

/**
 * Pairs this phone with an Android TV, the same way the Google TV phone app does.
 * It follows the open-source "androidtvremote2" project (Apache 2.0, by tronikos).
 *
 * 1. [start]  - connects to the TV; the TV then shows a 6-character code on screen.
 * 2. [finish] - you type that code; the phone proves it saw the code, and the TV remembers the phone.
 *
 * Both calls are slow (network): run them on a background thread.
 */
class TvPairing(private val context: Context, private val host: String) {

    /** The pairing could not be done (TV refused, bad reply...). */
    class PairingException(message: String) : Exception(message)

    /** The typed code was wrong. The connection is still open, so you may try again. */
    class WrongCodeException(message: String) : Exception(message)

    private var socket: SSLSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    fun start() {
        val s = TvCertificate.connect(context, host, PAIRING_PORT)
        socket = s
        input = s.inputStream
        output = s.outputStream

        // 1. Say who we are, 2. agree the code type (6 hex characters), 3. confirm. Then the TV shows the code.
        send(outer { message(10) { string(1, SERVICE_NAME); string(2, CLIENT_NAME) } })
        expect(11)

        send(outer {
            message(20) {
                message(1) { int(1, ENCODING_HEXADECIMAL); int(2, CODE_LENGTH) }
                int(3, ROLE_INPUT)
            }
        })
        expect(20)

        send(outer {
            message(30) {
                message(1) { int(1, ENCODING_HEXADECIMAL); int(2, CODE_LENGTH) }
                int(2, ROLE_INPUT)
            }
        })
        expect(31)
    }

    fun finish(rawCode: String) {
        val code = rawCode.trim().uppercase()
        if (!Regex("^[0-9A-F]{6}$").matches(code)) {
            throw WrongCodeException("The code has 6 characters: digits 0-9 and letters A-F.")
        }
        val s = socket ?: throw PairingException("Pairing was not started.")

        val clientKey = TvCertificate.load(context).certificate.publicKey as RSAPublicKey
        val serverKey = s.session.peerCertificates[0].publicKey as RSAPublicKey

        // Proof that we typed the right code: a hash of both certificates plus the last 4 characters.
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(unsignedBytes(clientKey.modulus))
        digest.update(unsignedBytes(clientKey.publicExponent))
        digest.update(unsignedBytes(serverKey.modulus))
        digest.update(unsignedBytes(serverKey.publicExponent))
        digest.update(hexToBytes(code.substring(2)))
        val hash = digest.digest()

        // The first 2 characters of the code must match the first byte of the hash (catches typos).
        if ((hash[0].toInt() and 0xFF) != code.substring(0, 2).toInt(16)) {
            throw WrongCodeException("That code is not right. Check the TV screen and try again.")
        }

        send(outer { message(40) { bytes(1, hash) } })
        expect(41)
        close()
    }

    fun close() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
    }

    // ---- helpers ----

    /** Every pairing message starts with: protocol version 2 and status 200 (OK). */
    private fun outer(build: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().int(1, PROTOCOL_VERSION).int(2, STATUS_OK).apply(build).toByteArray()

    private fun send(message: ByteArray) {
        val out = output ?: throw PairingException("Not connected.")
        ProtoFraming.write(out, message)
    }

    /** Reads the TV's reply and checks that it is OK and contains the part [payloadField]. */
    private fun expect(payloadField: Int) {
        val inp = input ?: throw PairingException("Not connected.")
        val fields = ProtoReader(ProtoFraming.read(inp)).fields()
        val status = fields.find(2)?.value?.toInt()
        if (status != STATUS_OK) {
            throw PairingException("The TV refused the pairing (status $status).")
        }
        if (fields.find(payloadField) == null) {
            throw PairingException("The TV gave an unexpected answer.")
        }
    }

    /** A number as big-endian bytes without the extra leading zero Java adds. */
    private fun unsignedBytes(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        private const val PAIRING_PORT = 6467
        private const val SERVICE_NAME = "atvremote"
        private const val CLIENT_NAME = "Aquire"
        private const val PROTOCOL_VERSION = 2
        private const val STATUS_OK = 200
        private const val ENCODING_HEXADECIMAL = 3
        private const val CODE_LENGTH = 6
        private const val ROLE_INPUT = 1
    }
}
