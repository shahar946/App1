package com.example.app1

import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** Minimal screen shown only after a fully successful login. */
class SuccessActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            setText(R.string.success_message)
            textSize = 22f
            gravity = Gravity.CENTER
        })
    }
}
