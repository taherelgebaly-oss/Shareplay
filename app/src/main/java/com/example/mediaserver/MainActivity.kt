package com.example.mediaserver

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {

    private var server: MediaServer? = null
    private lateinit var info: TextView

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            startServer()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        info = TextView(this).apply {
            textSize = 20f
            setPadding(48, 48, 48, 48)
        }
        setContentView(info)

        val perms = if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        if (perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            startServer()
        } else {
            permLauncher.launch(perms)
        }
    }

    private fun startServer() {
        if (server != null) return
        val items = loadMedia(contentResolver)
        server = MediaServer(8080, contentResolver, items).also { it.start() }
        info.text = "السيرفر شغال ✅\n\nعدد الملفات: ${items.size}\n\n" +
                "افتح على التلفزيون:\nhttp://${localIp()}:8080/api/list"
    }

    private fun localIp(): String {
        return NetworkInterface.getNetworkInterfaces()?.toList()
            ?.flatMap { it.inetAddresses.toList() }
            ?.firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress ?: "?"
    }

    override fun onDestroy() {
        server?.stop()
        super.onDestroy()
    }
}
