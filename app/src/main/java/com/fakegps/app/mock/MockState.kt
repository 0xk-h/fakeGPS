package com.fakegps.app.mock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MockMode { POINT, ROUTE }

data class MockStatus(
    val running: Boolean = false,
    val mode: MockMode = MockMode.POINT,
    val current: MockPoint? = null,
    /** Route progress 0..1, only meaningful in [MockMode.ROUTE]. */
    val progress: Float = 0f,
    val paused: Boolean = false,
    /** Route mode: reached the destination of a one-way route. */
    val arrived: Boolean = false,
    val speedKmh: Float = 0f,
    val error: String? = null,
)

/** Process-wide state shared by the service and the UI. */
object MockState {
    private val _status = MutableStateFlow(MockStatus())
    val status: StateFlow<MockStatus> = _status.asStateFlow()

    internal fun update(transform: (MockStatus) -> MockStatus) {
        _status.value = transform(_status.value)
    }

    fun clearError() = update { it.copy(error = null) }
}
