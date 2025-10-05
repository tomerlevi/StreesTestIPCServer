package com.example.streestestipcserver.collector.serial

// app/src/main/java/com/example/streestestipcserver/collector/serial/SerialAbstractions.kt

import kotlinx.coroutines.flow.Flow
import java.io.Closeable

/** Library loader abstraction (mock can be NoOp; real loads native 'serial_port') */
interface SerialLibLoader {
    fun load()
}
class NoOpLibLoader : SerialLibLoader { override fun load() = Unit }
class SystemLibLoader(private val libName: String = "serial_port") : SerialLibLoader {
    override fun load() = try { System.loadLibrary(libName) } catch (_: Throwable) {}
}

/** Config for UART */
data class SerialConfig(
    val devicePath: String = "/dev/ttySAC0",
    val baudrate: Int = 230400 //115200
)

/** The “port” (hexagon port). Any adapter implements this. */
interface SerialDriver : Closeable {
    /** Emits **fixed-size frames** (e.g., 1200 bytes) ready for your HTTP posting. */
    val frames: Flow<ByteArray>

    /** Start reading (open resources, spawn loops). Safe to call multiple times. */
    suspend fun start()

    /** Write outbound data (optional; no-op for mock). */
    suspend fun write(bytes: ByteArray)
}

/** Assemble arbitrary incoming bytes to fixed-size frames. */
class FixedFrameAssembler(private val frameSize: Int) {
    private var carry = ByteArray(0)
    fun feed(src: ByteArray, len: Int = src.size): List<ByteArray> {
        var buf = if (carry.isEmpty()) src.copyOf(len) else carry + src.copyOf(len)
        val out = ArrayList<ByteArray>(buf.size / frameSize + 1)
        var i = 0
        while (i + frameSize <= buf.size) {
            out.add(buf.copyOfRange(i, i + frameSize))
            i += frameSize
        }
        carry = if (i < buf.size) buf.copyOfRange(i, buf.size) else ByteArray(0)
        return out
    }
    fun drainRemainder(): ByteArray? = if (carry.isNotEmpty()) carry.also { carry = ByteArray(0) } else null
}
