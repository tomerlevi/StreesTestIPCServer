package com.example.streestestipcserver.collector.serial

// app/src/main/java/com/example/streestestipcserver/collector/serial/MockSerialDriver.kt

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.Flow
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

class MockSerialDriver(
    private val hz: Int = 1
) : SerialDriver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val frames: Flow<ByteArray> = _frames.asSharedFlow()

    override suspend fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val period = (1000.0 / hz).toLong().coerceAtLeast(1)
            while (isActive) {
                // generate one frame
                val bytes = Random.Default.nextBytes(1200)
                 _frames.emit(bytes)
                delay(period.milliseconds)
            }
        }
    }

    override suspend fun write(bytes: ByteArray) {
        // no-op for mock (or echo back as needed)
    }

    override fun close() {
        job?.cancel()
        scope.cancel()
    }
}
