package com.linkplay.auto.car

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session

class LinkPlayAutoSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        return CarVideoPlayerScreen(carContext)
    }
}
