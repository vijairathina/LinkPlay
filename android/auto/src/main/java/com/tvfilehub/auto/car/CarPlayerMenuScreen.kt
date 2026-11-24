package com.tvfilehub.auto.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

class CarPlayerMenuScreen(
    carContext: CarContext,
    private val currentPosFormatted: String,
    private val durationFormatted: String,
    private val currentAspectMode: String,
    private val currentLanguage: String,
    private val audioTracks: List<AudioTrackOption>,
    private val onAspectToggled: () -> Unit,
    private val onSeek: (Long) -> Unit,
    private val onLanguageSelected: (AudioTrackOption) -> Unit,
    private val onReturnToPlaylist: () -> Unit
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        // 1. Timeline Status
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Timeline: $currentPosFormatted / $durationFormatted")
                .addText("Tap video center to pause/resume")
                .build()
        )

        // 2. Aspect Ratio Toggle
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Aspect Ratio: $currentAspectMode")
                .addText("Tap to switch between Fit (Letterbox) and Fill (Zoom)")
                .setOnClickListener {
                    onAspectToggled()
                    screenManager.pop()
                }
                .build()
        )

        // 3. Audio & Language
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Audio Language: $currentLanguage")
                .addText(
                    if (audioTracks.isNotEmpty()) "${audioTracks.size} tracks available • Tap to change"
                    else "Default audio track"
                )
                .setOnClickListener {
                    if (audioTracks.isNotEmpty()) {
                        screenManager.push(CarAudioTrackScreen(carContext, audioTracks, onLanguageSelected))
                    }
                }
                .build()
        )

        // 4. Seek -30s
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Seek: -30 Seconds")
                .addText("Rewind playback by 30 seconds")
                .setOnClickListener {
                    onSeek(-30000L)
                    screenManager.pop()
                }
                .build()
        )

        // 5. Seek +30s
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Seek: +30 Seconds")
                .addText("Fast-forward playback by 30 seconds")
                .setOnClickListener {
                    onSeek(30000L)
                    screenManager.pop()
                }
                .build()
        )

        // 6. Return to Video Playlist
        listBuilder.addItem(
            Row.Builder()
                .setTitle("Return to Video Playlist")
                .addText("Browse all local and online videos")
                .setOnClickListener {
                    onReturnToPlaylist()
                }
                .build()
        )

        return ListTemplate.Builder()
            .setTitle("Video Options")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
