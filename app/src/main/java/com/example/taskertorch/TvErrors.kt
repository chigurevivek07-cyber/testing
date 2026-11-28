package com.example.taskertorch

import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** Turns a TV connection error into a short sentence a person can understand. */
object TvErrors {
    fun friendly(e: Exception): String = when (e) {
        is TvPairing.PairingException -> e.message ?: "Pairing error."
        is TvRemote.RemoteException -> e.message ?: "TV error."
        is SocketTimeoutException, is ConnectException, is NoRouteToHostException ->
            "TV not reachable. Is it on, and on the same Wi-Fi?"
        is SSLException, is EOFException ->
            "The TV closed the connection. Pair again, or check the TV is on."
        else -> e.message ?: e.javaClass.simpleName
    }
}
