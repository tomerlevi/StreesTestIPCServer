package com.example.streestestipcserver.collector

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.streestestipcserver.R

class MainActivity : ComponentActivity() {

    private var api: ICollector? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            api = ICollector.Stub.asInterface(service)
            // Set a default URL when we get the binder
            findViewById<EditText>(R.id.editUrl)?.let { et ->
                if (et.text.isNullOrBlank()) et.setText("http://127.0.0.1:8080/ingest")
                api?.setServerUrl(et.text.toString())
            }
            updateCounter()
        }
        override fun onServiceDisconnected(name: ComponentName?) { api = null }
    }

    private val requestNotifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Regardless of granted/denied, try to start + bind (FGS will handle notification)
            startAndBindService()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Ask notification permission (Android 13+)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startAndBindService()
        }

        val urlInput = findViewById<EditText>(R.id.editUrl)
        val btnSetUrl = findViewById<Button>(R.id.btnSetUrl)
        val btnStart = findViewById<Button>(R.id.btnStart)
        val btnStop = findViewById<Button>(R.id.btnStop)

        btnSetUrl.setOnClickListener {
            api?.setServerUrl(urlInput.text.toString())
        }

        // TAP = start MOCK source (0); LONG-PRESS = start REAL source (1)
        btnStart.setOnClickListener {
            runMock()
        }
        btnStart.setOnLongClickListener {
            runReal()
            true
        }

        btnStop.setOnClickListener {
            api?.stop()
            updateCounter()
        }
    }

    private fun startAndBindService() {
        val intent = Intent(this, CollectorService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private fun runMock() {
        // Use current URL text
        val url = findViewById<EditText>(R.id.editUrl)?.text?.toString()?.ifBlank { null }
            ?: "http://10.0.2.2:8080/ingest"
        api?.apply {
            setServerUrl(url)
            setSourceMode(0) // mock
            start()
        }
        updateCounter()
    }

    private fun runReal() {
        // Use current URL text; adjust device path/baud for your hardware
        val url = findViewById<EditText>(R.id.editUrl)?.text?.toString()?.ifBlank { null }
            ?: "http://10.0.2.2:8080/ingest"
        api?.apply {
            setServerUrl(url)
            setSerialConfig("/dev/ttyS3", 115200)
            setSourceMode(1) // licheedev
            start()
        }
        updateCounter()
    }

    private fun updateCounter() {
        val tv = findViewById<TextView>(R.id.txtCounter)
        val count = api?.sentCount ?: 0L
        tv.text = "Sent OK: $count"
    }

    override fun onDestroy() {
        try { unbindService(connection) } catch (_: Throwable) {}
        super.onDestroy()
    }
}
