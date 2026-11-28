package com.example.taskertorch

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException

/**
 * The "TV" card on the main screen: find the TV, pair with it, and play a YouTube link on it.
 * All network work runs on a background thread.
 */
class TvCard(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var hostInput: EditText
    private lateinit var linkInput: EditText
    private lateinit var statusText: TextView

    private var pairing: TvPairing? = null
    private var discovery: TvDiscovery? = null

    fun bind() {
        hostInput = activity.findViewById(R.id.editTvHost)
        linkInput = activity.findViewById(R.id.editTvLink)
        statusText = activity.findViewById(R.id.textTvStatus)

        hostInput.setText(prefs.getString(Prefs.TV_HOST, ""))
        hostInput.doAfterTextChanged {
            prefs.edit().putString(Prefs.TV_HOST, it.toString().trim()).apply()
            showPairedState()
        }

        activity.findViewById<Button>(R.id.buttonFindTv).setOnClickListener { findTv() }
        activity.findViewById<Button>(R.id.buttonPairTv).setOnClickListener { startPairing() }
        activity.findViewById<Button>(R.id.buttonTvPlay).setOnClickListener { playLink() }

        showPairedState()
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        discovery?.stop()
        pairing?.close()
        executor.shutdown()
    }

    private fun host(): String = hostInput.text.toString().trim()

    private fun isPaired(): Boolean =
        host().isNotEmpty() && prefs.getString(Prefs.TV_PAIRED_HOST, "") == host()

    private fun showPairedState() {
        setStatus(if (isPaired()) "Paired with ${host()}" else "Not paired yet")
    }

    private fun setStatus(text: String) {
        activity.runOnUiThread { statusText.text = text }
    }

    // ---------------------------------------------------------------- Find TV

    private fun findTv() {
        discovery?.stop()
        val found = LinkedHashMap<String, String>() // address -> name
        setStatus("Looking for TVs on your Wi-Fi (8 seconds)...")

        val search = TvDiscovery(activity) { name, address ->
            synchronized(found) { found[address] = name }
        }
        discovery = search
        search.start()

        handler.postDelayed({
            search.stop()
            if (activity.isFinishing || activity.isDestroyed) return@postDelayed

            val list = synchronized(found) { found.entries.map { it.key to it.value } }
            if (list.isEmpty()) {
                setStatus("No TV found. Make sure the TV is on and on the same Wi-Fi, or type its address.")
                return@postDelayed
            }
            showPairedState()
            AlertDialog.Builder(activity)
                .setTitle("Choose your TV")
                .setItems(list.map { "${it.second}  (${it.first})" }.toTypedArray()) { _, index ->
                    hostInput.setText(list[index].first)
                }
                .show()
        }, 8000)
    }

    // ---------------------------------------------------------------- Pair

    private fun startPairing() {
        val address = host()
        if (address.isEmpty()) {
            Toast.makeText(activity, "Type the TV address, or tap Find TV", Toast.LENGTH_SHORT).show()
            return
        }
        pairing?.close()
        setStatus("Connecting to $address ...")

        executor.execute {
            try {
                val session = TvPairing(activity, address)
                session.start()
                pairing = session
                setStatus("Type the code that the TV is showing.")
                activity.runOnUiThread { askForCode(session, address) }
            } catch (e: Exception) {
                setStatus("Pairing failed: ${friendly(e)}")
            }
        }
    }

    private fun askForCode(session: TvPairing, address: String) {
        if (activity.isFinishing || activity.isDestroyed) return

        val codeInput = EditText(activity).apply {
            hint = "6-character code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(6))
        }
        AlertDialog.Builder(activity)
            .setTitle("Pair with TV")
            .setMessage("Type the code shown on the TV screen.")
            .setView(codeInput)
            .setCancelable(false)
            .setPositiveButton("Pair") { _, _ ->
                finishPairing(session, address, codeInput.text.toString())
            }
            .setNegativeButton("Cancel") { _, _ ->
                session.close()
                setStatus("Pairing cancelled.")
            }
            .show()
    }

    private fun finishPairing(session: TvPairing, address: String, code: String) {
        setStatus("Pairing...")
        executor.execute {
            try {
                session.finish(code)
                prefs.edit().putString(Prefs.TV_PAIRED_HOST, address).apply()
                setStatus("Paired with $address. You can now play a link on the TV.")
            } catch (e: TvPairing.WrongCodeException) {
                setStatus(e.message ?: "Wrong code.")
                activity.runOnUiThread { askForCode(session, address) } // try again, same connection
            } catch (e: Exception) {
                session.close()
                setStatus("Pairing failed: ${friendly(e)}")
            }
        }
    }

    // ---------------------------------------------------------------- Play

    private fun playLink() {
        val address = host()
        val url = YouTubeLinks.normalize(linkInput.text.toString())
        when {
            address.isEmpty() || !isPaired() -> setStatus("Pair with your TV first.")
            url == null -> setStatus("Type a YouTube link (youtube.com or youtu.be).")
            else -> {
                setStatus("Sending to the TV...")
                executor.execute {
                    try {
                        TvRemote.launchLink(activity, address, url)
                        setStatus("Sent to the TV: $url")
                    } catch (e: Exception) {
                        setStatus("Could not play: ${friendly(e)}")
                    }
                }
            }
        }
    }

    private fun friendly(e: Exception): String = when (e) {
        is TvPairing.PairingException -> e.message ?: "Pairing error."
        is TvRemote.RemoteException -> e.message ?: "TV error."
        is SocketTimeoutException, is ConnectException, is NoRouteToHostException ->
            "TV not reachable. Is it on, and on the same Wi-Fi?"
        is SSLException, is EOFException ->
            "The TV closed the connection. Pair again, or check the TV is on."
        else -> e.message ?: e.javaClass.simpleName
    }
}
