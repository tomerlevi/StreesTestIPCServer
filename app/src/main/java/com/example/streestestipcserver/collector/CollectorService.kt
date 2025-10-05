package com.example.streestestipcserver.collector

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.RemoteCallbackList
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.yield
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicLong
import com.example.streestestipcserver.collector.serial.*
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/*

Secure the service so only apps signed with your key can bind

In AndroidManifest.xml of the service app:

<!-- Declare a custom signature-level permission -->
<permission
    android:name="com.example.streestestipcserver.permission.FRAME_STREAM"
    android:protectionLevel="signature" />

<application ...>
    <service
        android:name=".collector.CollectorService"
        android:exported="true"
        android:permission="com.example.streestestipcserver.permission.FRAME_STREAM"
        android:process=":uart"
        android:foregroundServiceType="dataSync" />
</application>


In the client app’s manifest:

<uses-permission android:name="com.example.streestestipcserver.permission.FRAME_STREAM" />
 */

/*
How a client uses the new write API
-----------------------------------
val opts = WriteOptions(
    frameOnWire = true,
    retries = 2,
    ackTimeoutMs = 1500,
    ackPattern = byteArrayOf(0x06),   // example: look for ASCII ACK or a header byte
    ackMatchOffset = -1               // anywhere
)
val reqId = api.writeToSerialEx(commandBytes, opts)

val dl = object : IDownlinkListener.Stub() {
    override fun onWriteResult(requestId: Long, success: Boolean, message: String?) {
        if (requestId == reqId) {
            // update UI/logs accordingly
        }
    }
    override fun onSerialStatus(code: Int, detail: String?) { /* optional */ }
}
api.registerDownlinkListener(dl)
 */

private data class WriteReq(
    val id: Long,
    val data: ByteArray,
    val opts: WriteOptions
)

private class PendingAck(
    val pattern: ByteArray,
    val offset: Int,
    val deferred: kotlinx.coroutines.CompletableDeferred<Boolean>
)

class CollectorService : Service() {

    // Watchdog stall threshold (no frames received within X ms -> restart driver)
    private val stallThresholdMs = 10_000L
    private var watchdogJob: Job? = null
    private val lastFrameAt = AtomicLong(0L)

    // listeners for same-key client apps
    private val listeners = RemoteCallbackList<IFrameListener>()
    // monotonic sequence number for frames we emit to clients
    private val seq = AtomicLong(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    //write
    //----------
    // Downlink listeners
    private val downlinkListeners = RemoteCallbackList<IDownlinkListener>()

    // Request id generator and write queue
    private val writeReqId = AtomicLong(0)
    private val writeQueue = Channel<WriteReq>(capacity = Channel.UNLIMITED)

    // Pending ACKs indexed by requestId
    private val pendingAcks = ConcurrentHashMap<Long, PendingAck>()
    @Volatile private var collectJob: Job? = null

    // HTTP target
    @Volatile private var serverUrl: String = "http://127.0.0.1:8080/ingest"
    private val client: OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .build()
    private val sentCounter = AtomicLong(0)

    // Disk backlog
    private lateinit var store: BacklogStore

    // Serial (mock by default)
    private var mode: Int = 0 // 0 = MOCK, 1 = REAL
    private var serialConfig = SerialConfig("/dev/ttyS3", 230400)
    private var driver: SerialDriver = MockSerialDriver( hz = 1)



    // ===== AIDL =====
    private val binder = object : ICollector.Stub() {
        override fun start() { startCollecting() }
        override fun stop()  { stopCollecting() }
        override fun setServerUrl(url: String?) { if (!url.isNullOrBlank()) serverUrl = url }
        override fun getSentCount(): Long = sentCounter.get()
        private val listeners = RemoteCallbackList<IFrameListener>()

        override fun setSourceMode(modeInt: Int) {
            mode = modeInt
            scope.launch { replaceDriver() }
        }
        override fun setSerialConfig(devicePath: String?, baudrate: Int) {
            if (!devicePath.isNullOrBlank()) {
                serialConfig = SerialConfig(devicePath, baudrate)
                if (mode == 1) scope.launch { replaceDriver() }
            }
        }
        override fun writeToSerial(data: ByteArray?) {
            if (data != null) scope.launch { driver.write(data) }
        }

        override fun registerListener(cb: IFrameListener?) {
            if (cb != null) listeners.register(cb)

        }

        override fun unregisterListener(cb: IFrameListener?) {
            if (cb != null) listeners.unregister(cb)

        }

        override fun writeToSerialEx(data: ByteArray?, opts: WriteOptions?): Long {
            TODO("Not yet implemented")
        }

        override fun registerDownlinkListener(cb: IDownlinkListener?) {
            TODO("Not yet implemented")
        }

        override fun unregisterDownlinkListener(cb: IDownlinkListener?) {
            TODO("Not yet implemented")
        }

        override fun getLast24hAggregate(): Aggregate {
            TODO("Not yet implemented")
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // ~24h backlog; cap to 128MB
        store = BacklogStore(
            ctx = this,
            maxHours = 24L,
            maxBytes = 128L * 1024L * 1024L,
            deleteChunk = 500
        )
        // Kick watchdog
        //startWatchdog()
    }

    private fun startWatchdog() {
        if (watchdogJob?.isActive == true) return
        lastFrameAt.set(System.currentTimeMillis())
        watchdogJob = scope.launch {
            while (isActive) {
                delay(2_000)
                val since = System.currentTimeMillis() - lastFrameAt.get()
                if (since > stallThresholdMs ) {
                    Log.w(TAG, "Watchdog: stream stalled (${since}ms). Restarting driver.")
                    restartDriverWithBackoff()
                }
            }
        }
    }


    private fun restartDriverWithBackoff() {
        // Cancel current collection; it will reopen with backoff in startCollectingIfNeeded()
        collectJob?.cancel()
        collectJob = null
        ingestJob?.cancel()
        ingestJob = null;
        // ensure the loop is running
        startCollecting()
    }
    private fun stopWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = null
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        startCollecting()
        return START_STICKY
    }

    override fun onDestroy() {
        stopCollecting()
        scope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Collector running")
            .setContentText("Posting frames; persisting when offline")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n)
    }

    private suspend fun replaceDriver() {
        try { driver.close() } catch (_: Throwable) {}
        driver = if (mode == 1) {
            LicheeSerialDriver(
                config = serialConfig,
                loader = SystemLibLoader(), // loads native 'serial_port'
            )
        } else {
            MockSerialDriver( hz = 1)
        }
        if (collectJob?.isActive == true) {
            collectJob?.cancel()
            startCollecting()
        }
    }

    private fun notifyParsedFrame(frame: ParsedFrame) {
        val n = listeners.beginBroadcast()
        for (i in 0 until n) {
            try { listeners.getBroadcastItem(i).onFrame(frame) } catch (_: Throwable) {}
        }
        listeners.finishBroadcast()
    }
    private fun indexOfSubArray(hay: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > hay.size) return -1
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

   //NFR-1
   // Add near your other fields
   private val framesIn =AtomicLong(0)
    private val drops = AtomicLong(0)
    private val arrivalTimes = ConcurrentLinkedQueue<Long>()

    private fun markArrival(now: Long = System.currentTimeMillis()) {
        arrivalTimes.add(now)
        val tenMinAgo = now - 10*60*1000
        while (true) {
            val head = arrivalTimes.peek() ?: break
            if (head < tenMinAgo) arrivalTimes.poll() else break
        }
    }
    private fun fpsWindow(windowMs: Long): Double {
        val now = System.currentTimeMillis()
        val cutoff = now - windowMs
        var count = 0
        for (ts in arrivalTimes) if (ts >= cutoff) count++
        return count.toDouble() / (windowMs / 1000.0)
    }

    // Add two job handles
    private var netJob: Job? = null
    private var fpsJob: Job? = null
    // Ingest loop (serial) — never blocks network path
    private var ingestJob: Job? = null
    // Channel between ingest and network
    private val ingestChan = Channel<ByteArray>(capacity = 1024)

    private fun startCollecting() {
        // Ingest loop (serial) — never blocks on network
        if (ingestJob?.isActive != true) {
            ingestJob = scope.launch {
                val media: MediaType = "application/octet-stream".toMediaType() // kept if you need elsewhere
                driver.start()
                driver.frames.collect { bytes ->  // NOTE: collect, not collectLatest
                    lastFrameAt.set(System.currentTimeMillis())
                    framesIn.incrementAndGet()
                    markArrival()

                    // Resolve any pending ACKs
                    if (pendingAcks.isNotEmpty()) {
                        pendingAcks.forEach { (id, pending) ->
                            val match = when {
                                pending.offset >= 0 -> {
                                    val off = pending.offset
                                    off + pending.pattern.size <= bytes.size &&
                                            bytes.copyOfRange(off, off + pending.pattern.size)
                                                .contentEquals(pending.pattern)
                                }
                                else -> indexOfSubArray(bytes, pending.pattern) >= 0
                            }
                            if (match) {
                                pending.deferred.complete(true)
                                pendingAcks.remove(id)
                            }
                        }
                    }

                    // Parse + notify local clients immediately
                    val parsed = PayloadParser().parse(bytes)
                    notifyParsedFrame(
                        ParsedFrame(
                            timestampMs = System.currentTimeMillis(),
                            seq = seq.incrementAndGet(),
                            payload = bytes,
                            meta = parsed.meta,
                            note = parsed.note,
                            tlv = parsed.tlv
                        )
                    )

                    // Hand off to network loop; if channel is (unexpectedly) full, count a drop
                    if (!ingestChan.trySend(bytes).isSuccess) {
                        drops.incrementAndGet()
                        Log.w(TAG, "ingest channel full; dropping one frame (rare)")
                    }
                }
            }
        }

        // Network loop — posts to server, handles backlog
        if (netJob?.isActive != true) {
            netJob = scope.launch {
                val media: MediaType = "application/octet-stream".toMediaType()
                for (bytes in ingestChan) {
                    var ok = false
                    try {
                        val req = Request.Builder()
                            .url(serverUrl)
                            .post(bytes.toRequestBody(media))
                            .build()
                        client.newCall(req).execute().use { resp ->
                            ok = resp.isSuccessful
                            if (!ok) Log.w(TAG, "HTTP ${resp.code}: ${resp.message}")
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "send failed", t)
                    }

                    if (!ok) {
                        store.enqueue(bytes)
                    } else {
                        sentCounter.incrementAndGet()
                        flushBacklog(media)  // opportunistically drain
                    }

                    store.trimOld()
                    store.trimSize()
                    yield()
                }
            }
        }

        // Lightweight throughput logger (helps you prove NFR-1 without new AIDL)
        if (fpsJob?.isActive != true) {
            fpsJob = scope.launch {
                while (isActive) {
                    delay(60_000)
                    val f60 = fpsWindow(60_000)
                    val f600 = fpsWindow(600_000)
                    Log.i(TAG, "Throughput: %.2f fps (60s) / %.2f fps (10m), drops=%d"
                        .format(f60, f600, drops.get()))
                }
            }
        }
    }

    private fun stopCollecting() {
        collectJob?.cancel()
        collectJob = null
        ingestJob?.cancel()
        ingestJob = null
        try { driver.close() } catch (_: Throwable) {}
    }

    /** Drain disk backlog while online, FIFO. */
    private suspend fun flushBacklog(mediaType: MediaType) {
        while (coroutineContext.isActive) {
            val batch = store.fetchBatch(limit = 200)
            if (batch.isEmpty()) break

            val sentIds = ArrayList<Long>(batch.size)
            var failed = false

            for ((id, _, payload) in batch) {
                try {
                    val req = Request.Builder()
                        .url(serverUrl)
                        .post(payload.toRequestBody(mediaType))
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            sentIds.add(id)
                            sentCounter.incrementAndGet()
                        } else {
                            Log.w(TAG, "flush HTTP ${resp.code}: ${resp.message}")
                            failed = true
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "flush send failed", t)
                    failed = true
                }
                if (failed) break
                yield()
            }
            if (sentIds.isNotEmpty()) store.deleteIds(sentIds)
            if (failed) break
        }
    }

    private fun createNotificationChannel() {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "Collector", NotificationManager.IMPORTANCE_LOW)
            mgr.createNotificationChannel(ch)
    }

    companion object {
        private const val TAG = "CollectorService"
        private const val CHANNEL_ID = "collector"
        private const val NOTIF_ID = 1
    }
}






