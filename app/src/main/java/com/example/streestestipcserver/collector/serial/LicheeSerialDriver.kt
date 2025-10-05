package com.example.streestestipcserver.collector.serial

// app/src/main/java/com/example/streestestipcserver/collector/serial/LicheeSerialDriver.kt

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.InputStream
import java.io.OutputStream

// Import your licheedev classes (names vary by version/package)
import android.serialport.SerialPort
import java.io.File

private const val MAGIC0: Int = 0xA5
private const val MAGIC1: Int = 0x5A
private const val MAX_PAYLOAD = 4096

class LicheeSerialDriver(
    private var config: SerialConfig,
    private val loader: SerialLibLoader = SystemLibLoader(),
    private val frameSizeHint: Int = 1200 // not used for deframing; kept as a hint if needed
) : SerialDriver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val frames: Flow<ByteArray> = _frames.asSharedFlow()

    private var serialPort: SerialPort? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    private val deframer = CrcLenDeframer()
    private val framer = CrcLenFramer()
    override suspend fun start() {
        if (job?.isActive == true) return
        openIfNeeded()
        job = scope.launch {
            val buf = ByteArray(4096)
            while (isActive) {
                val n = try { input?.read(buf) ?: -1 } catch (t: Throwable) {
                    Log.e(TAG, "read error", t); -1
                }
                if (n <= 0) { delay(200); continue }
                val payloads = deframer.feed(buf, n)
                for (p in payloads) {
                    _frames.emit(p) // emit **payload** (CRC-checked)
                }
            }
        }
    }

    private fun openIfNeeded() {
        if (serialPort != null) return
        loader.load()
        // Open via licheedev API
        val sp = SerialPort(File(config.devicePath), config.baudrate) // flags default 0
        serialPort = sp
        input = sp.inputStream
        output = sp.outputStream
    }

    override suspend fun write(bytes: ByteArray) {
        try {
            val framed = framer.encode(bytes)
            output?.write(framed)
            output?.flush()
        } catch (t: Throwable) {
            Log.e(TAG, "write error", t)
        }
    }

    override fun close() {
        job?.cancel()
        scope.cancel()
        try { input?.close() } catch (_: Throwable) {}
        try { output?.close() } catch (_: Throwable) {}
        try { serialPort?.close() } catch (_: Throwable) {}
        input = null; output = null; serialPort = null
    }


    /*
    +--------+--------+---------+--------------+--------+
    | MAGIC0 | MAGIC1 |  LEN    |   PAYLOAD    |  CRC16 |
    |  0xA5  |  0x5A  | 2 bytes | LEN bytes    | 2 bytes
    +--------+--------+---------+--------------+--------+
    LEN = payload length (0..4096), big-endian

    CRC16 = CCITT (poly 0x1021, init 0xFFFF) over PAYLOAD only
     */

    object Crc16Ccitt {
        // CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, refin=false, refout=false, xorout=0x0000
        fun compute(data: ByteArray, off: Int = 0, len: Int = data.size): Int {
            var crc = 0xFFFF
            for (i in off until off + len) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
                for (b in 0 until 8) {
                    crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) else (crc shl 1)
                    crc = crc and 0xFFFF
                }
            }
            return crc and 0xFFFF
        }
    }

    class CrcLenFramer {
        fun encode(payload: ByteArray): ByteArray {
            require(payload.size in 0..MAX_PAYLOAD) { "payload too large" }
            val n = payload.size
            val out = ByteArray(2 + 2 + n + 2)
            out[0] = MAGIC0.toByte()
            out[1] = MAGIC1.toByte()
            out[2] = ((n ushr 8) and 0xFF).toByte()
            out[3] = (n and 0xFF).toByte()
            System.arraycopy(payload, 0, out, 4, n)
            val crc = Crc16Ccitt.compute(payload)
            out[4 + n] = ((crc ushr 8) and 0xFF).toByte()
            out[5 + n] = (crc and 0xFF).toByte()
            return out
        }
    }
    /*
    +--------+--------+---------+--------------+--------+
| MAGIC0 | MAGIC1 |  LEN    |   PAYLOAD    |  CRC16 |
|  0xA5  |  0x5A  | 2 bytes | LEN bytes    | 2 bytes
+--------+--------+---------+--------------+--------+
LEN = payload length (0..4096), big-endian

CRC16 = CCITT (poly 0x1021, init 0xFFFF) over PAYLOAD only
     */

    class CrcLenDeframer {

        private var buf = ByteArray(0)

        fun feed(src: ByteArray, len: Int = src.size): List<ByteArray> {
            if (len <= 0) return emptyList()
            // append
            val newBuf = ByteArray(buf.size + len)
            System.arraycopy(buf, 0, newBuf, 0, buf.size)
            System.arraycopy(src, 0, newBuf, buf.size, len)
            buf = newBuf

            val out = ArrayList<ByteArray>()
            var i = 0
            while (buf.size - i >= 4) {
                // find magic
                if ((buf[i].toInt() and 0xFF) != MAGIC0 || (buf[i + 1].toInt() and 0xFF) != MAGIC1) {
                    i += 1; continue
                }
                val l = ((buf[i + 2].toInt() and 0xFF) shl 8) or (buf[i + 3].toInt() and 0xFF)
                if (l < 0 || l > MAX_PAYLOAD) { i += 1; continue }
                val frameEnd = i + 2 + 2 + l + 2
                if (buf.size < frameEnd) break // need more bytes

                val payloadStart = i + 4
                val crcIdx = payloadStart + l
                val payload = buf.copyOfRange(payloadStart, payloadStart + l)
                val crcRead = ((buf[crcIdx].toInt() and 0xFF) shl 8) or (buf[crcIdx + 1].toInt() and 0xFF)
                val crcCalc = Crc16Ccitt.compute(payload)

                if (crcRead == crcCalc) {
                    out.add(payload)
                    i = frameEnd // consume good frame
                } else {
                    // bad CRC: resync by skipping one byte past magic start
                    i += 1
                }
            }
            // drop consumed prefix
            buf = if (i == 0) buf else buf.copyOfRange(i, buf.size)
            return out
        }
    }

    companion object { private const val TAG = "LicheeSerialDriver" }
}
