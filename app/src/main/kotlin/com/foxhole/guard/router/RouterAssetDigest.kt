package com.foxhole.guard.router

import java.io.FileInputStream
import java.security.MessageDigest

internal fun MessageDigest.updateFromRouterFile(input: FileInputStream, bufferSize: Int) {
    val buffer = ByteArray(bufferSize)
    try {
        var count = input.read(buffer)
        while (count != -1) {
            require(count > 0)
            update(buffer, 0, count)
            count = input.read(buffer)
        }
    } finally {
        buffer.fill(0)
    }
}
