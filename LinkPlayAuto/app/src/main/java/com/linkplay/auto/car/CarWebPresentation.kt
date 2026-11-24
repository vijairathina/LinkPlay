package com.linkplay.auto.car

import android.app.Presentation
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

class CarWebPresentation(
    displayContext: Context,
    display: Display,
    private val initialUrl: String
) : Presentation(displayContext, display) {

    private val TAG = "CarWebPresentation"
    private var webView: WebView? = null
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawableResource(android.R.color.black)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        }

        requestAudioFocus()

        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = true
                allowContentAccess = true
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    Log.d(TAG, "Car WebView loaded page: $url")
                }
            }

            webChromeClient = WebChromeClient()
        }

        webView = wv
        setContentView(wv)
        Log.i(TAG, "Loading URL into Car WebView: $initialUrl")
        wv.loadUrl(initialUrl)
    }

    fun requestAudioFocus() {
        try {
            if (audioManager == null) {
                audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(audioAttributes)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener { focusChange ->
                        Log.d(TAG, "Car AudioFocus changed: $focusChange")
                    }
                    .build()
                audioFocusRequest = request
                audioManager?.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                audioManager?.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
            Log.i(TAG, "Car AudioFocus granted for video playback")
        } catch (e: Exception) {
            Log.w(TAG, "requestAudioFocus failed: ${e.message}")
        }
    }

    fun togglePlay() {
        requestAudioFocus()
        webView?.post {
            webView?.evaluateJavascript("window.LinkPlay && window.LinkPlay.togglePlay()", null)
        }
    }

    fun nextVideo() {
        requestAudioFocus()
        webView?.post {
            webView?.evaluateJavascript("window.LinkPlay && window.LinkPlay.nextVideo()", null)
        }
    }

    fun prevVideo() {
        requestAudioFocus()
        webView?.post {
            webView?.evaluateJavascript("window.LinkPlay && window.LinkPlay.prevVideo()", null)
        }
    }

    fun switchMode(mode: String) {
        webView?.post {
            webView?.evaluateJavascript("window.LinkPlay && window.LinkPlay.switchMode('$mode')", null)
        }
    }

    fun reload() {
        webView?.post {
            webView?.reload()
        }
    }

    fun loadUrl(url: String) {
        webView?.post {
            webView?.loadUrl(url)
        }
    }

    fun dispatchTouch(x: Float, y: Float) {
        webView?.post {
            val downTime = SystemClock.uptimeMillis()
            val eventTime = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(downTime, eventTime, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(downTime, eventTime + 50, MotionEvent.ACTION_UP, x, y, 0)
            webView?.dispatchTouchEvent(down)
            webView?.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        webView?.destroy()
        webView = null
    }
}
