package com.example.streestestipcserver.collector

/**
 * Frame format (outer):
 *   MAGIC(0xA5,0x5A) | LEN(2,BE) | PAYLOAD | CRC16-CCITT-FALSE(2,BE over PAYLOAD)
 *
 * PAYLOAD format (inner, TLV; matches SSF spirit):
 *   { TYPE(1B) | LEN(1B) | VALUE(LEN bytes) } repeated
 *
 * Populate TYPE IDs below to match FW’s SSF types. The parser is defensive:
 * - Validates outer MAGIC/length/CRC
 * - Skips malformed TLVs safely
 * - Produces a single StatusData snapshot per frame
 */
class StatusParser {

    // ---- TYPE IDs (<<< FILL THESE from FW spec / SSF types) ----
    private object T {
        const val FEEDING_TUBE_STATE     = 0x10
        const val REE_STATE              = 0x11
        const val FEEDING_PUMP_STATE     = 0x12
        const val PNEUMATIC_STATE        = 0x13
        const val URINE_FLOW_STATE       = 0x14
        const val FT_TYPE                = 0x15
        const val DRAINAGE_BAG_STATE     = 0x16
        const val CONSOLE_LED_BAR        = 0x17
        const val HUB_LED_BAR            = 0x18
        const val URINE_LED_BAR          = 0x19
        const val SYSTEM_STATE           = 0x1A
        const val HUB_CONN_STATE         = 0x1B
        const val PNEUMATIC_ERROR        = 0x1C
        const val REE_ERROR              = 0x1D

        const val BATTERY_PERCENT        = 0x30
        const val ETCO2                  = 0x31
        const val URINE_HOURLY_RATE      = 0x32
        const val CURRENT_REE            = 0x33
        const val REE_MOVAVG             = 0x34
        const val VCO2_MOVAVG            = 0x35
        const val REE_VCO2               = 0x36
        const val SCALE_READING          = 0x37
        const val DRAINAGE_BAG_VOLUME    = 0x38

        const val MAIN_POWERED           = 0x40
        const val CASSETTE_CONNECTED     = 0x41
        const val CAP_CONNECTED          = 0x42
        const val CAP_WARMING_UP         = 0x43
        const val CAP_READY              = 0x44
        const val CAP_FS_CONNECTED       = 0x45
        const val FS_READY               = 0x46
        const val BALLOON_INFLATED       = 0x47
        const val INFLATION_ENABLED      = 0x48
        const val INFLATION_MANUAL_OFF   = 0x49
        const val URINE_LOW_RATE         = 0x4A
        const val URINE_HIGH_RATE        = 0x4B
        const val LOW_VCO2               = 0x4C
        const val HIGH_VCO2              = 0x4D
        const val URINE_CON              = 0x4E
        const val ORIENTATION_OK         = 0x4F

        const val FW_FLAGS               = 0x60
    }

    /**
     * Parse a single framed buffer. Returns null if outer framing/CRC is invalid.
     */
    fun parse(bytes: ByteArray): StatusData? {
        if (bytes.size < 6) return null
        if (bytes[0] != 0xA5.toByte() || bytes[1] != 0x5A.toByte()) return null

        val len = ((bytes[2].toInt() and 0xFF) shl 8) or (bytes[3].toInt() and 0xFF)
        val need = 2 + 2 + len + 2
        if (bytes.size < need) return null

        val payload = bytes.copyOfRange(4, 4 + len)
        val crcHi = bytes[4 + len].toInt() and 0xFF
        val crcLo = bytes[5 + len].toInt() and 0xFF
        val crcGot = (crcHi shl 8) or crcLo
        val crcCalc = crc16CcittFalse(payload)
        if (crcGot != crcCalc) return null

        // --- Defaults (updated by TLVs we actually see) ---
        var feedingTubeState       = FeedingTubeState.UNKNOWN
        var reeState               = ReeState.UNKNOWN
        var feedingPumpState       = FeedingPumpState.UNKNOWN
        var pneumaticSystemState   = PneumaticState.UNKNOWN
        var urineFlowState         = UrineFlowState.UNKNOWN
        var ftType                 = FtType.UNKNOWN
        var drainageBagState       = DrainageBagState.UNKNOWN
        var consoleLEDBarState     = LedBarState.UNKNOWN
        var hubLEDBarState         = LedBarState.UNKNOWN
        var urineFlowLEDBarState   = LedBarState.UNKNOWN
        var systemState            = SystemState.UNKNOWN
        var hubConnectionState     = HubConnectionState.UNKNOWN
        var pneumaticErrorCode     = PneumaticError.NONE
        var reeErrorCode           = ReeError.NONE

        var batteryPercentage      = -1
        var etco2                  = -1
        var urineHourlyRate        = -1
        var currentRee             = -1
        var reeMovAvg              = -1
        var vco2MovAvg             = -1
        var reeVco2                = -1f
        var scaleReading           = -1
        var drainageBagVolume      = -1

        var mainPowered            = false
        var cassetteConnected      = false
        var capConnected           = false
        var capWarmingUp           = false
        var capReady               = false
        var capFsConnected         = false
        var fsReady                = false
        var balloonInflated        = false
        var inflationEnabled       = false
        var inflationManualOff     = false
        var urineLow               = false
        var urineHigh              = false
        var lowVco2                = false
        var highVco2               = false
        var urineCon               = false
        var orientationOk          = true

        var fwFlags                = 0

        // --- TLV decode ---
        var i = 0
        while (i + 2 <= payload.size) {
            val t = payload[i].toInt() and 0xFF
            val l = payload[i + 1].toInt() and 0xFF
            i += 2
            if (i + l > payload.size) break
            val v = payload.copyOfRange(i, i + l)
            i += l

            when (t) {
                T.FEEDING_TUBE_STATE   -> feedingTubeState     = mapEnum(v) { FeedingTubeState.values().getOrNull(it) } ?: FeedingTubeState.UNKNOWN
                T.REE_STATE            -> reeState             = mapEnum(v) { ReeState.values().getOrNull(it) } ?: ReeState.UNKNOWN
                T.FEEDING_PUMP_STATE   -> feedingPumpState     = mapEnum(v) { FeedingPumpState.values().getOrNull(it) } ?: FeedingPumpState.UNKNOWN
                T.PNEUMATIC_STATE      -> pneumaticSystemState = mapEnum(v) { PneumaticState.values().getOrNull(it) } ?: PneumaticState.UNKNOWN
                T.URINE_FLOW_STATE     -> urineFlowState       = mapEnum(v) { UrineFlowState.values().getOrNull(it) } ?: UrineFlowState.UNKNOWN
                T.FT_TYPE              -> ftType               = mapEnum(v) { FtType.values().getOrNull(it) } ?: FtType.UNKNOWN
                T.DRAINAGE_BAG_STATE   -> drainageBagState     = mapEnum(v) { DrainageBagState.values().getOrNull(it) } ?: DrainageBagState.UNKNOWN
                T.CONSOLE_LED_BAR      -> consoleLEDBarState   = mapEnum(v) { LedBarState.values().getOrNull(it) } ?: LedBarState.UNKNOWN
                T.HUB_LED_BAR          -> hubLEDBarState       = mapEnum(v) { LedBarState.values().getOrNull(it) } ?: LedBarState.UNKNOWN
                T.URINE_LED_BAR        -> urineFlowLEDBarState = mapEnum(v) { LedBarState.values().getOrNull(it) } ?: LedBarState.UNKNOWN
                T.SYSTEM_STATE         -> systemState          = mapEnum(v) { SystemState.values().getOrNull(it) } ?: SystemState.UNKNOWN
                T.HUB_CONN_STATE       -> hubConnectionState   = mapEnum(v) { HubConnectionState.values().getOrNull(it) } ?: HubConnectionState.UNKNOWN
                T.PNEUMATIC_ERROR      -> pneumaticErrorCode   = mapEnum(v) { PneumaticError.values().getOrNull(it) } ?: PneumaticError.NONE
                T.REE_ERROR            -> reeErrorCode         = mapEnum(v) { ReeError.values().getOrNull(it) } ?: ReeError.NONE

                T.BATTERY_PERCENT      -> batteryPercentage    = asU8(v)
                T.ETCO2                -> etco2                = asU16(v)
                T.URINE_HOURLY_RATE    -> urineHourlyRate      = asU16(v)
                T.CURRENT_REE          -> currentRee           = asS16(v)
                T.REE_MOVAVG           -> reeMovAvg            = asS16(v)
                T.VCO2_MOVAVG          -> vco2MovAvg           = asS16(v)
                T.REE_VCO2             -> reeVco2              = asS16(v) / 100f
                T.SCALE_READING        -> scaleReading         = asU32(v)
                T.DRAINAGE_BAG_VOLUME  -> drainageBagVolume    = asU32(v)
                T.FW_FLAGS             -> fwFlags              = asU32(v)
            }
        }

        return StatusData(
            timestampMs = System.currentTimeMillis(),
            feedingTubeState = feedingTubeState,
            reeState = reeState,
            feedingPumpState = feedingPumpState,
            pneumaticSystemState = pneumaticSystemState,
            urineFlowState = urineFlowState,
            ftType = ftType,
            drainageBagState = drainageBagState,
            consoleLEDBarState = consoleLEDBarState,
            hubLEDBarState = hubLEDBarState,
            urineFlowLEDBarState = urineFlowLEDBarState,
            systemState = systemState,
            hubConnectionState = hubConnectionState,
            pneumaticErrorCode = pneumaticErrorCode,
            reeErrorCode = reeErrorCode,
            batteryPercentage = batteryPercentage,
            etco2 = etco2,
            urineHourlyRate = urineHourlyRate,
            currentRee = currentRee,
            currentReeFilteredMovingAverage = reeMovAvg,
            currentVco2FilteredMovingAverage = vco2MovAvg,
            reeVco2 = reeVco2,
            scaleReading = scaleReading,
            drainageBagVolume = drainageBagVolume,
            fwFlags = fwFlags
        )
    }

    // ---- helpers ----
    private fun asBool(v: ByteArray) = v.isNotEmpty() && (v[0].toInt() and 0x01) == 1
    private fun asU8(v: ByteArray)   = if (v.isEmpty()) 0 else (v[0].toInt() and 0xFF)
    private fun asU16(v: ByteArray)  = if (v.size < 2) 0 else ((v[0].toInt() and 0xFF) shl 8) or (v[1].toInt() and 0xFF)
    private fun asS16(v: ByteArray): Int {
        if (v.size < 2) return 0
        val u = asU16(v)
        return if ((u and 0x8000) != 0) u - 0x10000 else u
    }
    private fun asU32(v: ByteArray): Int {
        var r = 0
        for (b in v.take(4)) r = (r shl 8) or (b.toInt() and 0xFF)
        return r
    }

    private fun <E> mapEnum(v: ByteArray, f: (Int) -> E?): E? {
        val code = asU8(v)
        return f(code)
    }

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
}
