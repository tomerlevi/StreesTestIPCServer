package com.example.streestestipcserver.collector.serial

// app/src/main/java/com/example/streestestipcserver/collector/serial/UsbSerialForAndroidDriver.kt

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.*
import android.os.Build
import android.util.Log


import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

//class UsbSerialForAndroidDriver(
//    private val ctx: Context,
//    private var cfg: UsbSerialConfig,
//    private val frameSize: Int = 1200
//) : SerialDriver {
//
//    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
//    private var job: Job? = null
//    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
//    override val frames: Flow<ByteArray> = _frames.asSharedFlow()
//
//    private val usb: UsbManager = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
//    private val permAction = "${ctx.packageName}.USB_PERMISSION"
//
//    private var device: UsbDevice? = null
//    private var connection: UsbDeviceConnection? = null
//    private var driver: UsbSerialDriver? = null
//    private var port: UsbSerialPort? = null
//    private var permReceiverRegistered = false
//
//    private val assembler = FixedFrameAssembler(frameSize)
//
//    override suspend fun start() {
//        if (job?.isActive == true) return
//        ensureOpen() // throws if unavailable
//        job = scope.launch {
//            val buf = ByteArray(4096)
//            while (isActive) {
//                val p = port ?: break
//                val n = try { p.read(buf, 1000) } catch (_: Exception) { -1 }
//                if (n == null || n <= 0) continue
//                val frames = assembler.feed(buf, n)
//                for (f in frames) _frames.tryEmit(f) || _frames.emit(f)
//            }
//        }
//    }
//
//    override suspend fun write(bytes: ByteArray) {
//        val p = port ?: return
//        var off = 0
//        while (off < bytes.size) {
//            val wrote = try { p.write(bytes, 1000) } catch (_: Exception) { -1 }
//            if (wrote <= 0) break
//            off += wrote
//        }
//    }
//
//    override fun close() {
//        job?.cancel(); job = null
//        try { port?.close() } catch (_: Throwable) {}
//        try { connection?.close() } catch (_: Throwable) {}
//        port = null; driver = null; connection = null; device = null
//        if (permReceiverRegistered) {
//            try { ctx.unregisterReceiver(permReceiver) } catch (_: Throwable) {}
//            permReceiverRegistered = false
//        }
//        try { ctx.unregisterReceiver(detachReceiver) } catch (_: Throwable) {}
//    }
//
//    fun reconfigure(newCfg: UsbSerialConfig) {
//        close()
//        cfg = newCfg
//    }
//
//    // ---------- internals ----------
//    private suspend fun ensureOpen() {
//        if (port != null) return
//        val dev = selectDevice() ?: error("No supported USB serial device")
//        device = dev
//
//        if (!usb.hasPermission(dev)) requestPermission(dev)
//
//        val conn = usb.openDevice(dev) ?: error("openDevice failed")
//        val probed = UsbSerialProber.getDefaultProber().probeDevice(dev)
//            ?: error("No driver for device (VID=${dev.vendorId}, PID=${dev.productId})")
//        val p = probed.ports.getOrNull(cfg.portIndex) ?: error("No port index ${cfg.portIndex}")
//        try {
//            p.open(conn)
//            p.setParameters(cfg.baudrate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
//            p.dtr = true
//            p.rts = true
//        } catch (t: Throwable) {
//            try { p.close() } catch (_: Throwable) {}
//            conn.close()
//            throw t
//        }
//
//        driver = probed
//        port = p
//        connection = conn
//
//        // detach watcher
//        ctx.registerReceiver(detachReceiver, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED))
//    }
//
//    private fun selectDevice(): UsbDevice? {
//        val list = usb.deviceList.values
//        if (cfg.vendorId != 0 || cfg.productId != 0) {
//            return list.firstOrNull { it.vendorId == cfg.vendorId && it.productId == cfg.productId }
//        }
//        // otherwise pick first device that the Prober can handle
//        return list.firstOrNull { UsbSerialProber.getDefaultProber().probeDevice(it) != null }
//    }
//
//    private suspend fun requestPermission(dev: UsbDevice) {
//        val flags = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
//        val pi = PendingIntent.getBroadcast(ctx, 0, Intent(permAction), flags)
//        if (!permReceiverRegistered) {
//            ctx.registerReceiver(permReceiver, IntentFilter(permAction))
//            permReceiverRegistered = true
//        }
//        val granted = suspendCoroutine<Boolean> { cont ->
//            permissionCont = cont
//            usb.requestPermission(dev, pi)
//        }
//        if (!granted) error("USB permission denied")
//    }
//
//    private var permissionCont: kotlin.coroutines.Continuation<Boolean>? = null
//    private val permReceiver = object : BroadcastReceiver() {
//        override fun onReceive(context: Context?, intent: Intent?) {
//            if (intent?.action != permAction) return
//            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
//            permissionCont?.resume(granted)
//            permissionCont = null
//            if (permReceiverRegistered) {
//                try { ctx.unregisterReceiver(this) } catch (_: Throwable) {}
//                permReceiverRegistered = false
//            }
//        }
//    }
//
//    private val detachReceiver = object : BroadcastReceiver() {
//        override fun onReceive(context: Context?, intent: Intent?) {
//            if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED) return
//            val dev = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
//            if (dev.deviceId == device?.deviceId) {
//                Log.w(TAG, "USB device detached")
//                close()
//            }
//        }
//    }
//
//    companion object { private const val TAG = "UsbSerialForAndroidDriver" }
//}
