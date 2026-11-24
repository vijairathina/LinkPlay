package com.linkplay.auto.car

import android.content.Context
import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import com.linkplay.auto.server.LocalMediaServer

class LinkPlayAutoSessionService : CarAppService() {

    companion object {
        @Volatile
        var serverInstance: LocalMediaServer? = null

        fun ensureServerStarted(context: Context): LocalMediaServer {
            if (serverInstance == null) {
                synchronized(this) {
                    if (serverInstance == null) {
                        val server = LocalMediaServer(context.applicationContext)
                        server.start()
                        serverInstance = server
                    }
                }
            }
            return serverInstance!!
        }
    }

    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        ensureServerStarted(applicationContext)
        return LinkPlayAutoSession()
    }

    override fun onCreateSession(sessionInfo: SessionInfo): Session {
        ensureServerStarted(applicationContext)
        return LinkPlayAutoSession()
    }
}
