package com.fakegps.app.mock

/** One fake position fix. */
data class MockPoint(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double = 0.0,
    val speedMps: Float = 0f,
    val bearing: Float = 0f,
)
