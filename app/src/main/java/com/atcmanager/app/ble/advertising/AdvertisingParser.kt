package com.atcmanager.app.ble.advertising

object AdvertisingParser {
    private const val UUID_ATC_BTHOME_HOST = 0x181A
    private const val UUID_XIAOMI = 0xFE95
    private const val UUID_BTHOME = 0xFCD2

    fun parse(serviceDataByUuid16: Map<Int, ByteArray>): ParsedReading? {
        serviceDataByUuid16[UUID_ATC_BTHOME_HOST]?.let { data ->
            return when (data.size) {
                13 -> Atc1441Parser.parse(data)
                15 -> PvvxCustomParser.parse(data)
                8, 11 -> ParsedReading.Bthome(emptyMap(), encrypted = true) // both formats when encrypted (custom_beacon.h)
                else -> null
            }
        }
        serviceDataByUuid16[UUID_BTHOME]?.let { return BthomeParser.parse(it) }
        serviceDataByUuid16[UUID_XIAOMI]?.let { return XiaomiHeaderParser.parse(it) }
        return null
    }
}
