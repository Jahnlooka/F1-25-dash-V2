package com.f1dash.eq

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.Inet4Address
import java.net.NetworkInterface

import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var udpParser: F1UdpParser? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUI()

        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifi.createMulticastLock("f1_udp_lock").apply {
            setReferenceCounted(true)
            acquire()
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            webViewClient = object : WebViewClient() {
    override fun onPageFinished(view: WebView?, url: String?) {
        val ip = readWifiIp()
        view?.evaluateJavascript("if(window.setNetDiag) window.setNetDiag('$ip', 20777);", null)
    }
}

            webChromeClient = WebChromeClient()
            setInitialScale(100)
        }

        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")

        udpParser = F1UdpParser(20777) { jsonPayload ->
            runOnUiThread {
                webView.evaluateJavascript(
                    "if(typeof window.updateTelemetry === 'function'){ window.updateTelemetry($jsonPayload); }",
                    null
                )
            }
        }.also { it.start() }
    }

    private fun hideSystemUI() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_FULLSCREEN
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        udpParser?.stopParser()
        multicastLock?.release()
    }
private fun readWifiIp(): String {
    val nets = NetworkInterface.getNetworkInterfaces() ?: return "0.0.0.0"
    for (n in nets) for (a in n.inetAddresses) {
        if (!a.isLoopbackAddress && a is Inet4Address) return a.hostAddress ?: "0.0.0.0"
    }
    return "0.0.0.0"
}

}
