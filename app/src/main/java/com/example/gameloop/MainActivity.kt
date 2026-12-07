package com.example.gameloop

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var logView: TextView

    private val projectionRequest = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
        })

        statusView = TextView(this).apply {
            textSize = 15f
            setPadding(0, 24, 0, 24)
        }
        root.addView(statusView)

        root.addView(makeButton("1) تفعيل إمكانية الوصول") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        root.addView(makeButton("2) ابدأ") {
            if (!AutoService.ready) {
                Bus.log("فعّل إمكانية الوصول الأول")
                return@makeButton
            }
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mgr.createScreenCaptureIntent(), projectionRequest)
        })

        root.addView(makeButton("3) وقف") {
            CaptureService.stop(this)
            statusView.text = statusText()
        })

        root.addView(makeButton("مسح السجل") { Bus.clear() })

        logView = TextView(this).apply {
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(0, 32, 0, 0)
        }
        root.addView(ScrollView(this).apply {
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        })

        setContentView(root)
    }

    private fun makeButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setOnClickListener { action() }
        }
    }

    private fun statusText(): String {
        val acc = if (AutoService.ready) "جاهزة" else "مش مفعّلة"
        val cap = if (CaptureService.running) "شغال" else "واقف"
        return "إمكانية الوصول: $acc\nالتسجيل: $cap"
    }

    override fun onResume() {
        super.onResume()
        Bus.setListener {
            runOnUiThread {
                logView.text = Bus.dump()
                statusView.text = statusText()
            }
        }
        logView.text = Bus.dump()
        statusView.text = statusText()
    }

    override fun onPause() {
        Bus.setListener(null)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == projectionRequest && resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, resultCode, data)
        } else {
            Bus.log("اتلغى تصريح التسجيل")
        }
    }
}