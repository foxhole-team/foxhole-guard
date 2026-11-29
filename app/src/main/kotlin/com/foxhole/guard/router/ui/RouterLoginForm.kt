package com.foxhole.guard.router.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.foxhole.guard.router.ROUTER_PIN_DIGITS
import com.foxhole.guard.router.RouterIoOperation
import com.foxhole.guard.router.routerIo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

internal class RouterLoginForm(private val installed: Boolean, private val scope: CoroutineScope) {
    val credential = TextFieldState()
    private var privateKey by mutableStateOf<ByteArray?>(null)
    var readingKey by mutableStateOf(false)
        private set
    var keyReadFailed by mutableStateOf(false)
        private set
    var submitting by mutableStateOf(false)
        private set
    var pinAttempt by mutableStateOf(0L)
        private set
    var rejectedAttempt by mutableStateOf(0L)
        private set

    val hasKey: Boolean get() = privateKey != null

    fun canEdit(busy: Boolean): Boolean = !busy && !submitting && !readingKey

    fun clearKey() {
        privateKey?.fill(0)
        privateKey = null
    }

    fun markReadFailed() {
        keyReadFailed = true
    }

    fun markRejected() {
        rejectedAttempt = pinAttempt
    }

    fun dispose() {
        credential.edit { replace(0, length, "") }
        privateKey?.fill(0)
    }

    fun hasValidCredential() = !installed ||
        (credential.text.length == ROUTER_PIN_DIGITS && credential.text.all { it in '0'..'9' })

    fun readKey(busy: Boolean, read: (RouterIoOperation) -> ByteArray) {
        if (readingKey || busy || submitting) return
        readingKey = true
        val pending = AtomicReference<ByteArray?>()
        scope.launch {
            try {
                routerIo(Dispatchers.IO) { operation -> pending.set(read(operation)) }
                val loaded = requireNotNull(pending.getAndSet(null))
                privateKey?.fill(0)
                privateKey = loaded
                credential.edit { replace(0, length, "") }
                keyReadFailed = false
            } catch (
                cancelled: CancellationException
            ) { throw cancelled } catch (
                _: IOException
            ) { keyReadFailed = true } catch (
                _: SecurityException
            ) { keyReadFailed = true } finally {
                pending.getAndSet(null)?.fill(0)
                readingKey = false
            }
        }
    }

    fun submit(
        active: Boolean,
        busy: Boolean,
        cooldown: Int,
        address: TextFieldState,
        onSubmit: suspend (String, CharArray) -> Unit,
        onKeySubmit: (suspend (String, ByteArray, CharArray) -> Unit)?,
        onFailure: () -> Unit,
    ) {
        if (!active || busy || submitting) return
        if (readingKey || cooldown > 0 || address.text.isBlank()) return
        if (!hasValidCredential()) return
        submitting = true
        if (installed) pinAttempt += 1
        val host = address.text.toString().trim()
        val secret = CharArray(credential.text.length) { credential.text[it] }
        val key = privateKey
        privateKey = null
        credential.edit { replace(0, length, "") }
        val job = scope.launch {
            try {
                if (key == null) {
                    onSubmit(host, secret)
                } else {
                    requireNotNull(onKeySubmit)(host, key, secret)
                }
            } catch (
                error: CancellationException
            ) { throw error } catch (
                _: Exception
            ) { onFailure() } finally {
                secret.fill('\u0000')
                key?.fill(0)
                submitting = false
            }
        }
        job.invokeOnCompletion {
            secret.fill('\u0000')
            key?.fill(0)
        }
    }
}
