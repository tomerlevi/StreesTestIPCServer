package com.example.streestestipcserver.collector

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
@Parcelize
data class WriteOptions(
    val frameOnWire: Boolean = true,    // wrap data in A5 5A | LEN | PAYLOAD | CRC16
    val retries: Int = 0,               // number of additional attempts after first try
    val ackTimeoutMs: Long = 1000L,     // only used if ackPattern != null
    val ackPattern: ByteArray? = null,  // match this pattern in incoming payload to consider ACK’d
    val ackMatchOffset: Int = -1        // -1: anywhere; >=0: required offset in payload
) : Parcelable