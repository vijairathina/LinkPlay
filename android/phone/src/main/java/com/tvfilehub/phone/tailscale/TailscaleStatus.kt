package com.tvfilehub.phone.tailscale

data class TailscaleStatus(
    val isSupported: Boolean = false,
    val enabled: Boolean = false,
    val state: String = "Disconnected",
    val authUrl: String = "",
    val selfIp: String = "",
    val selfDns: String = "",
    val remoteHost: String = "",
    val localHttpPort: Int = 0,
    val localStreamPort: Int = 0,
    val error: String = ""
)
