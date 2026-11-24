package com.tvfilehub.auto.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

data class AudioTrackOption(
    val id: String,
    val name: String,
    val languageCode: String,
    val isSelected: Boolean
)

class CarAudioTrackScreen(
    carContext: CarContext,
    private val audioTracks: List<AudioTrackOption>,
    private val onTrackSelected: (AudioTrackOption) -> Unit
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        if (audioTracks.isEmpty()) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Default Audio Track")
                    .addText("Only one audio track detected")
                    .build()
            )
        } else {
            audioTracks.take(12).forEach { track ->
                val title = if (track.isSelected) "✔ ${track.name}" else track.name
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(title)
                        .addText("Language: ${track.languageCode.uppercase()}")
                        .setOnClickListener {
                            onTrackSelected(track)
                            screenManager.pop()
                        }
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .setTitle("Audio Language")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
