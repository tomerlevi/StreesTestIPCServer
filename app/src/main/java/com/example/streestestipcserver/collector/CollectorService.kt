package com.example.streestestipcserver.collector

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.RemoteCallbackList
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.streestestipcserver.collector.serial.LicheeSerialDriver
import com.example.streestestipcserver.collector.serial.MockSerialDriver
import com.example.streestestipcserver.collector.serial.SerialConfig
import com.example.streestestipcserver.collector.serial.SerialDriver
import com.example.streestestipcserver.collector.serial.SystemLibLoader
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground serial collector service (headless).
 *
 * Responsibilities:
 *  • Read frames from a serial driver (mock/real) 24/7.
 *  • Parse + deliver frames to same-signature apps via AIDL callbacks.
 *  • POST raw bytes to a server; when offline, persist to Room backlog (FIFO).
 *  • Provide a write path to the device (optional ACK match).
 *  • Keep running (START_STICKY) and auto-recover on stalls (watchdog).
 */
class CollectorService : Service() {

    // -------- Constants --------
    private companion object {
        const val TAG = "CollectorService"
        const val CHANNEL_ID = "collector_fg"
        const val NOTIF_ID = 101

        // Queues and batching
        const val INGEST_CAP = 256
        const val FLUSH_BATCH = 200

        // Watchdog
        const val STALL_MS = 10_000L

        // Aggregates
        const val WINDOW_24H_MS = 24L * 60 * 60 * 1000L
    }

    // -------- Types --------
    private data class WriteReq(val id: Long, val data: ByteArray, val opts: WriteOptions)
    private data class Rx(val ts: Long, val size: Int)

    private class PendingAck(
        val pattern: ByteArray,
        val deferred: CompletableDeferred<Boolean>
    )

    // -------- Android / IPC --------
    private val listeners = RemoteCallbackList<IFrameListener>()
    private val downlink = RemoteCallbackList<IDownlinkListener>()

    // -------- Runtime state --------
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Serial driver (0=Mock, 1=Real POSIX/USB)
    @Volatile private var mode: Int = 0
    @Volatile private var config = SerialConfig("/dev/ttyS3", 230400)
    @Volatile private var driver: SerialDriver = MockSerialDriver(hz = 1)

    // Networking
    @Volatile private var serverUrl: String = "http://127.0.0.1:8080/ingest" // set HTTPS in prod!
    private val client = OkHttpClient.Builder().retryOnConnectionFailure(true).build()
    private val media: MediaType = "application/octet-stream".toMediaType()

    // Backlog store (Room)
    private lateinit var store: BacklogStore

    // Jobs / channels
    private var ingestJob: Job? = null
    private var netJob: Job? = null
    private var writerJob: Job? = null
    private var watchdogJob: Job? = null
    private val netChan = Channel<ByteArray>(INGEST_CAP)
    private val writeChan = Channel<WriteReq>(Channel.UNLIMITED)

    // Metrics
    private val seq = AtomicLong(0)
    private val sentCounter = AtomicLong(0)
    private val lastSentAt = AtomicLong(0)
    private val lastFrameAt = AtomicLong(0)
    private val rxTimes = ArrayDeque<Long>() // sliding 24h window of timestamps
    private val rxSizes = ArrayDeque<Int>()  // sliding 24h window of byte sizes

    // Pending ACKs for write requests
    private val pendingAcks = ConcurrentHashMap<Long, PendingAck>()
    private val writeId = AtomicLong(0)
    // AIDL: status-level listeners (typed)
    private val statusListeners = RemoteCallbackList<IStatusListener>()

    // JSON encoder (kotlinx.serialization)
    private val json = kotlinx.serialization.json.Json
    // -------- Binder --------
    private val binder = object : ICollector.Stub() {

        /** Start the service loops (idempotent). */
        override fun start() = startAll()

        /** Stop the service loops (idempotent). */
        override fun stop() = stopAll()

        /** Configure HTTPS endpoint (e.g., https://device.gateway/ingest). */
        override fun setServerUrl(url: String?) {
            if (!url.isNullOrBlank()) serverUrl = url
        }

        /** Choose data source: 0=Mock, 1=Real. */
        override fun setSourceMode(modeInt: Int) {
            mode = modeInt
            scope.launch { swapDriver() }
        }

        /** Configure serial port (takes effect in Real mode). */
        override fun setSerialConfig(devicePath: String?, baudrate: Int) {
            if (!devicePath.isNullOrBlank()) {
                config = SerialConfig(devicePath, baudrate)
                if (mode == 1) scope.launch { swapDriver() }
            }
        }

        /** Simple write (framed), returns requestId. */
        override fun writeToSerial(data: ByteArray?) {
            if (data == null) return
            ensureWriter()
            val id = writeId.incrementAndGet()
            writeChan.trySend(WriteReq(id, data, WriteOptions()))
        }

        /** Advanced write (ACK/retries), returns requestId. */
        override fun writeToSerialEx(data: ByteArray?, opts: WriteOptions?): Long {
            if (data == null) return -1
            ensureWriter()
            val id = writeId.incrementAndGet()
            writeChan.trySend(WriteReq(id, data, opts ?: WriteOptions()))
            return id
        }

        /** Subscribe/unsubscribe to parsed frames. */
        override fun registerListener(cb: IFrameListener?) { cb?.let { listeners.register(it) } }
        override fun unregisterListener(cb: IFrameListener?) { cb?.let { listeners.unregister(it) } }

        /** Subscribe/unsubscribe to write results. */
        override fun registerDownlinkListener(cb: IDownlinkListener?) { cb?.let { downlink.register(it) } }
        override fun unregisterDownlinkListener(cb: IDownlinkListener?) { cb?.let { downlink.unregister(it) } }

        /** Count of frames successfully POSTed this process lifetime. */

        override fun getSentCount(): Long = sentCounter.get()

        /** Last-24h aggregate (frames, bytes, avg fps) from a simple sliding window. */
        override fun getLast24hAggregate(): Aggregate = build24hAggregate()
        override fun registerStatusListener(cb: IStatusListener?) {
            if (cb != null) statusListeners.register(cb)

        }

        override fun unregisterStatusListener(cb: IStatusListener?) {
            if (cb != null) statusListeners.register(cb)
        }





    }

    // -------- Android Service --------
    override fun onBind(intent: Intent?): IBinder = binder

    /** Prepare Room store and FGS channel. */
    override fun onCreate() {
        super.onCreate()
        store = BacklogStore(this, maxHours = 24, maxBytes = 128L * 1024 * 1024)
        ensureFgChannel()
    }

    /** Enter foreground; keep running (START_STICKY). */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, fgNotification())
        startAll()
        return START_STICKY
    }

    /** Stop everything gracefully. */
    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    // -------- Public loop control --------

    /** Start read, network, writer, and watchdog loops (safe to call multiple times). */
    private fun startAll() {
        startIngest()
        startNetwork()
        ensureWriter()
        //startWatchdog()
    }

    /** Stop all loops and close the driver. */
    private fun stopAll() {
        ingestJob?.cancel(); ingestJob = null
        netJob?.cancel(); netJob = null
        writerJob?.cancel(); writerJob = null
        watchdogJob?.cancel(); watchdogJob = null
        try { driver.close() } catch (_: Throwable) {}
    }

    // -------- Foreground UI --------

    /** Create the foreground service notification channel. */
    private fun ensureFgChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "Collector", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
    }

    /** Build the persistent foreground notification. */
    private fun fgNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Collector running")
            .setContentText("Streaming serial data; buffering offline")
            .setOngoing(true)
            .build()

    // -------- Driver lifecycle --------

    /** Swap the underlying serial driver based on [mode] and [config]. */
    private suspend fun swapDriver() {
        try { driver.close() } catch (_: Throwable) {}
        driver = if (mode == 1) LicheeSerialDriver(config, SystemLibLoader())
        else MockSerialDriver(hz = 1)
        // If ingest is active, restart it to bind to new driver
        if (ingestJob?.isActive == true) {
            ingestJob?.cancel()
            startIngest()
        }
    }

    /** Restart ingest if the stream stalls. */
    private fun restartIngest() {
        ingestJob?.cancel()
        try { driver.close() } catch (_: Throwable) {}
        startIngest()
    }

    // -------- Ingestion (serial → parse → notify → queue-to-network) --------

    /** Start the serial read loop. Parses + notifies, then enqueues raw bytes for networking. */
    private fun startIngest() {
        if (ingestJob?.isActive == true) return
        ingestJob = scope.launch {
            val parser = PayloadParser()
            driver.start()
            driver.frames.collect { bytes ->
                val now = System.currentTimeMillis()
                lastFrameAt.set(now)
                recordRx(now, bytes.size)
                resolveAcks(bytes)

                val parsed = parser.parse(bytes)
                notifyParsedFrame(
                    ParsedFrame(
                        timestampMs = now,
                        seq = seq.incrementAndGet(),
                        payload = bytes,
                        meta = parsed.meta,
                        note = parsed.note,
                        tlv = parsed.tlv
                    )
                )

                // in-memory queue; if full (rare at 1–5 fps), persist to disk
                if (!netChan.trySend(bytes).isSuccess) store.enqueue(bytes)
    //--------------------------------------------------------------- option 2!!! pass parsed json
                val parser2 = StatusParser()

                // 1) Parse bytes → StatusData (null = bad frame)
                    val status = parser2.parse(bytes)
                    if (status == null) return@collect

                // 2) Notify Android clients via AIDL (typed)
                notifyStatus(status)
                val jsonStr = com.google.gson.Gson().toJson(status)
//                // 3) Serialize as JSON for server/backlog
                val jsonBytes = jsonStr.toByteArray(Charsets.UTF_8)
//
//                // 4) Prefer in-memory net queue; fall back to disk on pressure
//                if (!netChan.trySend(jsonBytes).isSuccess) {
//                    store.enqueue(jsonBytes)
//                }
            }
        }
    }
    /** Send a parsed [StatusData] to all registered status listeners. */
    private fun notifyStatus(data: StatusData) {
        val n = statusListeners.beginBroadcast()
        for (i in 0 until n) {
            try { statusListeners.getBroadcastItem(i).onStatus(data) } catch (_: Throwable) {}
        }
        statusListeners.finishBroadcast()
    }

    // -------- Network (send one; flush backlog a bit; trim) --------

    /** Start the POST loop. Sends current frame, then tries flushing a small backlog slice. */
    private fun startNetwork() {
        if (netJob?.isActive == true) return
        netJob = scope.launch {
            for (bytes in netChan) {
                val ok = httpPost(bytes)
                if (!ok) store.enqueue(bytes) else markSent()
                flushBacklogOnce()
                store.trimOld()
                store.trimSize()
                yield()
            }
        }
    }

    /** POST one payload; returns true on 2xx. */
    private fun httpPost(bytes: ByteArray): Boolean = try {
        val req = Request.Builder().url(serverUrl).post(bytes.toRequestBody(media)).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) Log.w(TAG, "HTTP ${resp.code}: ${resp.message}")
            resp.isSuccessful
        }
    } catch (t: Throwable) {
        Log.w(TAG, "HTTP error", t); false
    }

    /** Try to flush a small FIFO slice from disk; stop on first error to avoid hammering. */
    private suspend fun flushBacklogOnce() {
        val rows = store.fetchBatch(FLUSH_BATCH)
        if (rows.isEmpty()) return
        val okIds = ArrayList<Long>(rows.size)
        for ((id, _, data) in rows) {
            if (!httpPost(data)) break
            okIds += id
            markSent()
            // give other coroutines a chance
            yield()
        }
        if (okIds.isNotEmpty()) store.deleteIds(okIds)
    }

    /** Update counters after a successful send. */
    private fun markSent() {
        sentCounter.incrementAndGet()
        lastSentAt.set(System.currentTimeMillis())
    }

    // -------- Watchdog --------

    /** Restart ingest if we haven't seen a frame in [STALL_MS]. */
    private fun startWatchdog() {
        if (watchdogJob?.isActive == true) return
        lastFrameAt.set(System.currentTimeMillis())
        watchdogJob = scope.launch {
            while (isActive) {
                delay(2_000)
                if (System.currentTimeMillis() - lastFrameAt.get() > STALL_MS) {
                    Log.w(TAG, "Watchdog: stream stalled; restarting ingest")
                    restartIngest()
                }
            }
        }
    }

    // -------- Metrics / Aggregates --------

    /** Record one receive event and prune the sliding 24h window to bound memory. */
    private fun recordRx(now: Long, size: Int) {
        rxTimes.addLast(now)
        rxSizes.addLast(size)
        val cutoff = now - WINDOW_24H_MS
        while (rxTimes.isNotEmpty() && rxTimes.first() < cutoff) {
            rxTimes.removeFirst()
            rxSizes.removeFirst()
        }
    }

    /** Build a simple last-24h aggregate (frames, bytes, avg fps). */
    private fun build24hAggregate(): Aggregate {
        val now = System.currentTimeMillis()
        val frames = rxTimes.size.toLong()
        val bytes = rxSizes.sumOf { it.toLong() }
        val hours = WINDOW_24H_MS / 3600000.0
        val avgFps = frames / (hours * 3600.0)
        return Aggregate(now - WINDOW_24H_MS, now, frames, bytes, avgFps)
    }

    // -------- AIDL notifications --------

    /** Deliver a parsed frame to all registered listeners (best-effort). */
    private fun notifyParsedFrame(frame: ParsedFrame) {
        val n = listeners.beginBroadcast()
        for (i in 0 until n) {
            try { listeners.getBroadcastItem(i).onFrame(frame) } catch (_: Throwable) {}
        }
        listeners.finishBroadcast()
    }

    /** Deliver a write result to all downlink listeners (best-effort). */
    private fun notifyWriteResult(id: Long, ok: Boolean, msg: String) {
        val n = downlink.beginBroadcast()
        for (i in 0 until n) {
            try { downlink.getBroadcastItem(i).onWriteResult(id, ok, msg) } catch (_: Throwable) {}
        }
        downlink.finishBroadcast()
    }

    // -------- Write path (simple and clear) --------

    /** Ensure the writer loop is running to serialize writes and handle optional ACK waits. */
    private fun ensureWriter() {
        if (writerJob?.isActive == true) return
        writerJob = scope.launch {
            for (req in writeChan) {
                val ok = writeOnce(req.id, req.data, req.opts)
                if (!ok && req.opts.retries > 0) repeat(req.opts.retries) {
                    if (writeOnce(req.id, req.data, req.opts)) return@repeat
                    delay(100)
                }
                if (req.opts.ackPattern == null) {
                    notifyWriteResult(req.id, ok, if (ok) "written" else "write failed")
                    continue
                }
                val ack = withTimeoutOrNull(req.opts.ackTimeoutMs) {
                    pendingAcks[req.id]?.deferred?.await()
                } ?: false
                pendingAcks.remove(req.id)
                notifyWriteResult(req.id, ack, if (ack) "ack" else "ack timeout")
            }
        }
    }

    /** Write once (with optional on-wire framing) and register a pending ACK if requested. */
    private suspend fun writeOnce(id: Long, data: ByteArray, opts: WriteOptions): Boolean = try {
        val bytes = if (opts.frameOnWire) encodeFrame(data) else data
        driver.write(bytes)
        if (opts.ackPattern != null) {
            pendingAcks[id] = PendingAck(opts.ackPattern, CompletableDeferred())
        }
        true
    } catch (t: Throwable) {
        Log.w(TAG, "write error", t); false
    }

    /** Resolve pending ACKs by scanning the incoming payload once. */
    private fun resolveAcks(bytes: ByteArray) {
        if (pendingAcks.isEmpty()) return
        pendingAcks.entries.removeIf { (id, p) ->
            val hit = bytes.indexOfSubarray(p.pattern) >= 0
            if (hit) p.deferred.complete(true)
            hit
        }
    }

    // -------- Small utilities --------

    /** Encode: 0xA5,0x5A | LEN(2,BE) | PAYLOAD | CRC16-CCITT-FALSE over PAYLOAD. */
    private fun encodeFrame(payload: ByteArray): ByteArray {
        val len = payload.size
        val crc = crc16CcittFalse(payload)
        return ByteArray(2 + 2 + len + 2).apply {
            this[0] = 0xA5.toByte(); this[1] = 0x5A.toByte()
            this[2] = ((len ushr 8) and 0xFF).toByte()
            this[3] = (len and 0xFF).toByte()
            System.arraycopy(payload, 0, this, 4, len)
            val o = 4 + len
            this[o] = ((crc ushr 8) and 0xFF).toByte()
            this[o + 1] = (crc and 0xFF).toByte()
        }
    }

    /** CRC16-CCITT-FALSE (poly 0x1021, init 0xFFFF). */
    private fun crc16CcittFalse(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) (crc shl 1) xor 0x1021 else (crc shl 1)
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    /** Find subarray index or -1 (simple, readable). */
    private fun ByteArray.indexOfSubarray(needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > size) return -1
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
