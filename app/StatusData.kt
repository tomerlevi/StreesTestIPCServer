@file:Suppress("PLUGIN_IS_NOT_ENABLED")

package com.example.streestestipcserver.collector

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/**
 * Compact, typed snapshot of the firmware status derived from one UART frame.
 * This is the AIDL + JSON contract exposed to Android clients and the server.
 * Extend with additional fields as you migrate more of the legacy StatusData.
 */
@Parcelize
@Serializable
data class StatusData(
    val timestampMs: Long,

    // --- Core “state” fields (maps from SSFStatusTypes.*) ---
    val feedingTubeState: FeedingTubeState = FeedingTubeState.UNKNOWN,
    val reeState: ReeState = ReeState.UNKNOWN,
    val feedingPumpState: FeedingPumpState = FeedingPumpState.UNKNOWN,
    val pneumaticSystemState: PneumaticState = PneumaticState.UNKNOWN,
    val urineFlowState: UrineFlowState = UrineFlowState.UNKNOWN,
    val ftType: FtType = FtType.UNKNOWN,
    val drainageBagState: DrainageBagState = DrainageBagState.UNKNOWN,
    val consoleLEDBarState: LedBarState = LedBarState.UNKNOWN,
    val hubLEDBarState: LedBarState = LedBarState.UNKNOWN,
    val urineFlowLEDBarState: LedBarState = LedBarState.UNKNOWN,
    val systemState: SystemState = SystemState.UNKNOWN,
    val hubConnectionState: HubConnectionState = HubConnectionState.UNKNOWN,
    val pneumaticErrorCode: PneumaticError = PneumaticError.NONE,
    val reeErrorCode: ReeError = ReeError.NONE,

    // --- Key numeric metrics that your legacy project exposed frequently ---
    val batteryPercentage: Int = -1,                 // 0..100
    val etco2: Int = -1,                             // legacy ETCO2
    val urineHourlyRate: Int = -1,                   // mL/h
    val currentRee: Int = -1,                        // REE
    val currentReeFilteredMovingAverage: Int = -1,   // REE (filtered)
    val currentVco2FilteredMovingAverage: Int = -1,  // VCO2 (filtered)
    val reeVco2: Float = -1f,
    val scaleReading: Int = -1,                      // from bag scale
    val drainageBagVolume: Int = -1,                 // mL (if available)


    // --- Raw flags bitfield (optional, for future use) ---
    val fwFlags: Int = 0
) : Parcelable
enum class FeedingTubeState { UNKNOWN, OK, ERROR, INSERTING }
enum class ReeState { UNKNOWN, IDLE, MEASURING, ERROR }
enum class FeedingPumpState { UNKNOWN, OFF, ON, ERROR }
enum class PneumaticState { UNKNOWN, OK, ERROR }
enum class UrineFlowState { UNKNOWN, NORMAL, LOW, HIGH, ERROR }
enum class FtType { UNKNOWN, TYPE_A, TYPE_B }
enum class DrainageBagState { UNKNOWN, DISCONNECTED, CONNECTED, FULL }
enum class LedBarState { UNKNOWN, OFF, GREEN, YELLOW, RED }
enum class SystemState { UNKNOWN, READY, STARTING, ERROR }
enum class HubConnectionState { UNKNOWN, DISCONNECTED, CONNECTED }
enum class PneumaticError { NONE, MINOR, MAJOR }
enum class ReeError { NONE, SENSOR, ALGO }