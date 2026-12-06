package com.tvfilehub.phone.tailscale

import android.content.Context
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object TailscaleProvider {
    const val isAvailable: Boolean = false

    private val _status = MutableStateFlow(TailscaleStatus(isSupported = false))
    val status: StateFlow<TailscaleStatus> = _status

    fun init(context: Context) {}

    fun start(context: Context, remoteHost: String, authKey: String = "") {}

    fun stop(context: Context) {}

    fun logout(context: Context) {}

    fun getSavedRemoteHost(context: Context): String = ""

    fun updateRemoteHost(context: Context, remoteHost: String) {}

    fun rewriteStreamUrl(rawUrl: String): String = rawUrl

    @Composable
    fun TailscaleHeaderBadge(onClick: () -> Unit) {}

    @Composable
    fun TailscaleDialog(onDismiss: () -> Unit) {}
}
