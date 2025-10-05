package com.example.streestestipcserver.collector

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class Aggregate(
    val fromMs: Long,
    val toMs: Long,
    val frames: Long,
    val bytes: Long,
    val avgFps: Double
) : Parcelable