package com.atcmanager.app.firmware

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** For files the user picks: a video chosen by mistake must not fill the memory. */
fun InputStream.readLimited(max: Int = 4 * 1024 * 1024): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) return result.toByteArray()
        check(result.size() + count <= max) { "the file is too large" }
        result.write(buffer, 0, count)
    }
}
