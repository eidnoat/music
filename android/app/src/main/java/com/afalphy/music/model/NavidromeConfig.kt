package com.afalphy.music.model

import kotlinx.serialization.Serializable

@Serializable
data class NavidromeConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = ""
) {
    val hasValidCredentials: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotEmpty()
}
