package com.example.taskertorch

import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * The "News channels" card: save a name and a YouTube link, and edit or delete saved channels.
 * It also fills the TV buttons at the top of the screen (one per saved channel).
 */
class ChannelsCard(private val activity: AppCompatActivity) {

    private lateinit var list: LinearLayout
    private lateinit var nameInput: EditText
    private lateinit var linkInput: EditText
    private lateinit var saveButton: Button
    private lateinit var cancelButton: Button
    private lateinit var quickScroll: View
    private lateinit var quickButtons: LinearLayout

    /** The saved name being edited, or null when adding a new channel. */
    private var editingName: String? = null

    fun bind() {
        list = activity.findViewById(R.id.channelList)
        nameInput = activity.findViewById(R.id.editChannelName)
        linkInput = activity.findViewById(R.id.editChannelLink)
        saveButton = activity.findViewById(R.id.buttonAddChannel)
        cancelButton = activity.findViewById(R.id.buttonCancelChannelEdit)
        quickScroll = activity.findViewById(R.id.tvQuickScroll)
        quickButtons = activity.findViewById(R.id.tvQuickButtons)
        saveButton.setOnClickListener { save() }
        cancelButton.setOnClickListener { stopEditing() }
        refresh()
    }

    private fun save() {
        val name = nameInput.text.toString().trim()
        val url = YouTubeLinks.normalize(linkInput.text.toString())
        when {
            name.isEmpty() -> toast("Type a channel name, for example TV9 Marathi")
            url == null -> toast("Type a YouTube link (youtube.com or youtu.be)")
            else -> {
                // When editing, remove the old entry first so a renamed channel does not leave a copy.
                editingName?.let { ChannelStore.remove(activity, it) }
                ChannelStore.upsert(activity, ChannelStore.Channel(name, url))
                stopEditing()
                toast("Saved. Text:  $name")
            }
        }
    }

    private fun startEditing(channel: ChannelStore.Channel) {
        editingName = channel.name
        nameInput.setText(channel.name)
        linkInput.setText(channel.url)
        saveButton.text = "Update channel"
        cancelButton.visibility = View.VISIBLE
        nameInput.requestFocus()
        nameInput.setSelection(nameInput.text?.length ?: 0)
    }

    /** Clears the inputs and goes back to "add a new channel" mode. */
    private fun stopEditing() {
        editingName = null
        nameInput.text?.clear()
        linkInput.text?.clear()
        saveButton.text = "Save channel"
        cancelButton.visibility = View.GONE
        refresh()
    }

    /**
     * The buttons at the top of the screen, one per saved channel.
     * One channel: "TV". Two or more: "TV 1", "TV 2", ... in the order they were saved.
     * No channels: the whole row is hidden.
     */
    private fun showQuickButtons(channels: List<ChannelStore.Channel>) {
        quickButtons.removeAllViews()
        quickScroll.visibility = if (channels.isEmpty()) View.GONE else View.VISIBLE
        val gap = (8 * activity.resources.displayMetrics.density).toInt()

        channels.forEachIndexed { index, channel ->
            val label = if (channels.size == 1) "TV" else "TV ${index + 1}"
            val button = MaterialButton(activity)
            button.text = label
            button.setOnClickListener {
                toast("$label: playing ${channel.name} on the TV...")
                TvAction.startFromApp(activity, channel.url, channel.name)
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.marginEnd = gap
            quickButtons.addView(button, params)
        }
    }

    private fun refresh() {
        list.removeAllViews()
        val channels = ChannelStore.load(activity)
        showQuickButtons(channels)
        if (channels.isEmpty()) {
            val empty = TextView(activity)
            empty.text = "No channels saved yet."
            list.addView(empty)
            return
        }
        for (channel in channels) {
            val row = LayoutInflater.from(activity).inflate(R.layout.item_channel, list, false)
            row.findViewById<TextView>(R.id.textChannel).text = "${channel.name}\n${channel.url}"
            row.findViewById<TextView>(R.id.textChannelEdit).setOnClickListener { startEditing(channel) }
            row.findViewById<TextView>(R.id.textChannelDelete).setOnClickListener {
                ChannelStore.remove(activity, channel.name)
                // If the channel being edited was just deleted, leave edit mode.
                if (editingName == channel.name) stopEditing() else refresh()
            }
            list.addView(row)
        }
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
}
