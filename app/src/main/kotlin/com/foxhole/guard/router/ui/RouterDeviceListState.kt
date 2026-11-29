package com.foxhole.guard.router.ui

import androidx.compose.runtime.mutableStateOf

internal class RouterDeviceListState {
    val expanded = mutableStateOf(false)
    val pending = mutableStateOf(false)
    val failed = mutableStateOf(false)
    val attempt = mutableStateOf(0)
    val owner = mutableStateOf<String?>(null)
    val token = mutableStateOf(0L)
    fun request(selectedId: String?) {
        owner.value = selectedId
        pending.value = true
        failed.value = false
        attempt.value++
    }
}
