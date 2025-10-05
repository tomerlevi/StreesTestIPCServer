package com.example.streestestipcserver.collector
import java.nio.charset.Charset
import kotlin.math.min

class PayloadParser {

    data class Result(
        val meta: Meta?,
        val note: String?,
        val tlv: List<Tlv>?
    )

    fun parse(payload: ByteArray): Result {
        var off = 0
        fun need(n: Int) = off + n <= payload.size
        fun u8(): Int { check(need(1)); return payload[off++].toInt() and 0xFF }
        fun i16(): Int { check(need(2)); val v = ((payload[off].toInt() and 0xFF) shl 8) or (payload[off+1].toInt() and 0xFF); off += 2; return if (v and 0x8000 != 0) v - 0x10000 else v }
        fun u16(): Int { check(need(2)); val v = ((payload[off].toInt() and 0xFF) shl 8) or (payload[off+1].toInt() and 0xFF); off += 2; return v }
        fun u32(): Long { check(need(4)); val v = ((payload[off].toLong() and 0xFF) shl 24) or
                ((payload[off+1].toLong() and 0xFF) shl 16) or
                ((payload[off+2].toLong() and 0xFF) shl 8) or
                (payload[off+3].toLong() and 0xFF); off += 4; return v }
        fun u64(): Long {
            check(need(8))
            var v = 0L
            repeat(8) { v = (v shl 8) or (payload[off + it].toLong() and 0xFF) }
            off += 8
            return v
        }
        fun i32(): Int { check(need(4)); val v = ((payload[off].toInt() and 0xFF) shl 24) or
                ((payload[off+1].toInt() and 0xFF) shl 16) or
                ((payload[off+2].toInt() and 0xFF) shl 8) or
                (payload[off+3].toInt() and 0xFF); off += 4; return v }

        var meta: Meta? = null
        var note: String? = null
        val tlvs = ArrayList<Tlv>()

        try {
            // --- required header fields ---
            val version = u8()
            val msgType = u8()
            val flags = u16()
            val deviceId = u32()
            val deviceTsMs = u64()
            val uptimeSec = u32()

            // --- optional fields if present ---
            var tempC: Float? = null
            var battMv: Int? = null

            if (need(4)) {
                val tempMilliC = i32()             // signed
                tempC = tempMilliC / 1000f
            }
            if (need(2)) {
                battMv = u16()
            }

            if (need(1)) {
                val nLen = u8()
                if (nLen > 0) {
                    check(need(nLen))
                    note = payload.copyOfRange(off, off + nLen).toString(Charset.forName("UTF-8"))
                    off += nLen
                }
            }

            // --- parse TLVs until end ---
            while (off < payload.size) {
                if (!need(2)) break
                val t = u8()
                val l = u8()
                check(need(l))
                val v = payload.copyOfRange(off, off + l)
                off += l
                tlvs.add(Tlv(type = t, value = v))
            }

            meta = Meta(
                version = version, msgType = msgType, flags = flags,
                deviceId = deviceId, deviceTsMs = deviceTsMs, uptimeSec = uptimeSec,
                tempC = tempC, battMv = battMv
            )

        } catch (_: Throwable) {
            // Any bounds/format error -> return best-effort: meta/note/tlv may be null/empty
        }

        return Result(
            meta = meta,
            note = note,
            tlv = if (tlvs.isEmpty()) null else tlvs
        )
    }
}