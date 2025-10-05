package com.example.streestestipcserver.collector

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class ParsedFrame(
    val timestampMs: Long,
    val seq: Long,
    val payload: ByteArray,     // raw payload (already CRC-checked by the driver)
    val meta: Meta?,            // parsed header (nullable if parsing failed)
    val note: String?,          // optional UTF-8 string from payload
    val tlv: List<Tlv>?         // extra key/value chunks
) : Parcelable


@Parcelize
data class Meta(
    val version: Int,
    val msgType: Int,
    val flags: Int,
    val deviceId: Long,         // u32 promoted to Long
    val deviceTsMs: Long,       // u64
    val uptimeSec: Long,        // u32
    val tempC: Float?,          // optional sensor data
    val battMv: Int?            // optional battery level
) : Parcelable

@Parcelize
data class Tlv(
    val type: Int,              // 1 byte
    val value: ByteArray        // len bytes
) : Parcelable