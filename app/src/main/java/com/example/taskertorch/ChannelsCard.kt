package com.example.taskertorch

import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** The "News channels" card: save a name and a YouTube link, and delete saved channels. */
class ChannelsCard(private val activity: AppCompatActivity) {

    private lateinit var list: LinearLayout
    private lateinit var nameInput: EditText
    private lateinit var linkInput: EditText

    fun bind() {
        list = activity.findViewById(R.id.channelList)
        nameInput = activity.findViewById(R.id.editChannelName)
        linkInput = activity.findViewById(R.id.editChannelLink)
        activity.findViewById<Button>(R.id.buttonAddChannel).setOnClickListener { save() }
        refresh()
    }

    private fun save() {
        val name = nameInput.text.toString().trim()
        val url = YouTubeLinks.normalize(linkInput.text.toString())
        when {
            name.isEmpty() -> toast("Type a channel name, for example TV9 Marathi")
            url == null -> toast("Type a YouTube link (youtube.com or youtu.be)")
            else -> {
                ChannelStore.upsert(activity, ChannelStore.Channel(name, url))
                nameInput.text.clear()
                linkInput.text.clear()
                refresh()
                toast("Saved. Text:  $name")
            }
        }
    }

    private fun refresh() {
        list.removeAllViews()
        val channels = ChannelStore.load(activity)
        if (channels.isEmpty()) {
            val empty = TextView(activity)
            empty.text = "No channels saved yet."
            list.addView(empty)
            return
        }
        for (channel in channels) {
            val row = LayoutInflater.from(activity).inflate(R.layout.item_channel, list, false)
            row.findViewById<TextView>(R.id.textChannel).text = "${channel.name}\n${channel.url}"
            row.findViewById<TextView>(R.id.textChannelDelete).setOnClickListener {
                ChannelStore.remove(activity, channel.name)
                refresh()
            }
            list.addView(row)
        }
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
}
