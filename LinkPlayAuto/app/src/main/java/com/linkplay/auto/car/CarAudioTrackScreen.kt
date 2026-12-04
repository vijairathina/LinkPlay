package com.linkplay.auto.car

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
    private val tracks: List<AudioTrackOption>,
    private val onTrackSelected: (AudioTrackOption) -> Unit
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        if (tracks.isEmpty()) {
            listBuilder.setNoItemsMessage("No alternate audio tracks found for this video")
        } else {
            tracks.forEach { track ->
                val title = if (track.isSelected) "▶ ${track.name} (Active)" else track.name
                val subtitle = "Language code: ${track.languageCode.uppercase()}"

                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(title)
                        .addText(subtitle)
                        .setOnClickListener {
                            onTrackSelected(track)
                            screenManager.pop()
                        }
                        .build()
                )
            }
        }

        return ListTemplate.Builder()
            .setTitle("Audio & Language")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
