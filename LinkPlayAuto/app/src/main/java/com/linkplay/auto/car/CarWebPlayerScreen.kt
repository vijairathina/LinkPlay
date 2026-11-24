package com.linkplay.auto.car

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.annotations.RequiresCarApi
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class CarWebPlayerScreen(carContext: CarContext) : Screen(carContext) {

    private val TAG = "CarWebPlayerScreen"
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: CarWebPresentation? = null
    private var isPlaying = true
    private var currentMode = "local" // "local" or "server"

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
            val surface = surfaceContainer.surface
            val width = surfaceContainer.width
            val height = surfaceContainer.height
            val dpi = if (surfaceContainer.dpi > 0) surfaceContainer.dpi else 160

            Log.i(TAG, "onSurfaceAvailable: ${width}x${height} @ ${dpi}dpi, surface=$surface")

            if (surface == null || width <= 0 || height <= 0) return

            carContext.mainExecutor.execute {
                try {
                    // Release any prior presentation
                    presentation?.dismiss()
                    presentation = null
                    virtualDisplay?.release()
                    virtualDisplay = null

                    val displayManager = carContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                    val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
                            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY

                    virtualDisplay = displayManager.createVirtualDisplay(
                        "LinkPlayAutoCarDisplay",
                        width,
                        height,
                        dpi,
                        surface,
                        flags
                    )

                    val display = virtualDisplay?.display
                    if (display != null) {
                        val displayContext = carContext.applicationContext.createDisplayContext(display)
                        val url = LinkPlayAutoSessionService.serverInstance?.playerUrl
                            ?: "http://127.0.0.1:8899/car_player.html"
                        Log.i(TAG, "Creating CarWebPresentation on display: ${display.displayId} url=$url")
                        presentation = CarWebPresentation(displayContext, display, url)
                        presentation?.show()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error initializing virtual display & presentation: ${e.message}", e)
                }
            }
        }

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
            Log.i(TAG, "onSurfaceDestroyed")
            carContext.mainExecutor.execute {
                try {
                    presentation?.dismiss()
                    presentation = null
                    virtualDisplay?.release()
                    virtualDisplay = null
                } catch (e: Exception) {
                    Log.e(TAG, "Error tearing down presentation: ${e.message}", e)
                }
            }
        }

        @RequiresCarApi(5)
        override fun onClick(x: Float, y: Float) {
            Log.d(TAG, "Car surface tapped at ($x, $y)")
            presentation?.dispatchTouch(x, y)
        }
    }

    init {
        // Ensure local server is running
        LinkPlayAutoSessionService.ensureServerStarted(carContext)

        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(surfaceCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register surface callback: ${e.message}", e)
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                try {
                    presentation?.dismiss()
                    presentation = null
                    virtualDisplay?.release()
                    virtualDisplay = null
                } catch (_: Exception) {}
            }
        })
    }

    override fun onGetTemplate(): Template {
        val playPauseIcon = if (isPlaying) {
            IconCompat.createWithResource(carContext, android.R.drawable.ic_media_pause)
        } else {
            IconCompat.createWithResource(carContext, android.R.drawable.ic_media_play)
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_media_previous)).build())
                    .setOnClickListener {
                        presentation?.prevVideo()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(playPauseIcon).build())
                    .setOnClickListener {
                        isPlaying = !isPlaying
                        presentation?.togglePlay()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_media_next)).build())
                    .setOnClickListener {
                        presentation?.nextVideo()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(if (currentMode == "local") "Local" else "Server")
                    .setOnClickListener {
                        currentMode = if (currentMode == "local") "server" else "local"
                        presentation?.switchMode(currentMode)
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_popup_sync)).build())
                    .setOnClickListener {
                        presentation?.reload()
                    }
                    .build()
            )
            .build()

        val mapActionStrip = ActionStrip.Builder()
            .addAction(Action.PAN)
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .setMapActionStrip(mapActionStrip)
            .setPanModeListener { }
            .build()
    }
}
