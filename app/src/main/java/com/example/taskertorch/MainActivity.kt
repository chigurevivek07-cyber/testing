package com.example.taskertorch

import android.Manifest
import android.content.Context
import android.os.Bundle
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        requestPermissions.launch(
            arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.CAMERA)
        )

        val prefs = getSharedPreferences("tasker_clone_prefs", Context.MODE_PRIVATE)
        val keywordInput = findViewById<EditText>(R.id.editKeyword)
        val profileSwitch = findViewById<MaterialSwitch>(R.id.switchTorchProfile)

        keywordInput.setText(prefs.getString("trigger_keyword", "torch"))
        profileSwitch.isChecked = prefs.getBoolean("profile_torch_enabled", false)

        profileSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit()
                .putBoolean("profile_torch_enabled", isChecked)
                .putString("trigger_keyword", keywordInput.text.toString().trim())
                .apply()
        }
    }
}
