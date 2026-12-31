package com.atcmanager.app.ota

import com.atcmanager.app.firmware.FirmwareCatalog
import org.junit.Assume.assumeNoException
import java.io.File
import java.io.IOException
import java.net.URL

/** Not in this repository because it comes from Xiaomi. Without internet the tests that need it are skipped. */
fun stockSignature(): ByteArray {
    val file = File("build", FirmwareCatalog.stockSignature.cacheFileName)
    if (!file.exists()) try {
        val bytes = URL(FirmwareCatalog.stockSignature.url).readBytes()
        file.apply { parentFile?.mkdirs() }.writeBytes(bytes)
    } catch (e: IOException) {
        assumeNoException(e)
    }
    return file.readBytes()
}
