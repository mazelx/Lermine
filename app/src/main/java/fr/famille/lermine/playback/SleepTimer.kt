package fr.famille.lermine.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface TimerMode {
    data object Off : TimerMode
    data class Minutes(val minutes: Int) : TimerMode
    data object EndOfEpisode : TimerMode
}

data class TimerState(val mode: TimerMode = TimerMode.Off, val remainingMs: Long = 0)

data class TimerAction(val volume: Float, val pause: Boolean)

/**
 * Sleep timer. A minutes timer only counts down while audio plays, and the volume
 * fades out linearly during the last [fadeMs] before pausing.
 */
class SleepTimer(private val fadeMs: Long = 30_000) {
    private val _state = MutableStateFlow(TimerState())
    val state: StateFlow<TimerState> = _state

    fun set(mode: TimerMode) {
        _state.value = when (mode) {
            is TimerMode.Minutes -> TimerState(mode, mode.minutes * 60_000L)
            else -> TimerState(mode, 0)
        }
    }

    fun tick(deltaMs: Long, playing: Boolean, positionMs: Long, durationMs: Long): TimerAction {
        val s = _state.value
        return when (s.mode) {
            TimerMode.Off -> TimerAction(1f, false)
            is TimerMode.Minutes -> {
                val remaining = if (playing) (s.remainingMs - deltaMs).coerceAtLeast(0) else s.remainingMs
                if (remaining <= 0) {
                    _state.value = TimerState()
                    TimerAction(1f, true)
                } else {
                    _state.value = s.copy(remainingMs = remaining)
                    TimerAction(fade(remaining), false)
                }
            }
            TimerMode.EndOfEpisode -> {
                if (durationMs <= 0) {
                    TimerAction(1f, false)
                } else {
                    val left = (durationMs - positionMs).coerceAtLeast(0)
                    if (playing && left <= 300) {
                        _state.value = TimerState()
                        TimerAction(1f, true)
                    } else {
                        _state.value = s.copy(remainingMs = left)
                        TimerAction(fade(left), false)
                    }
                }
            }
        }
    }

    fun onEpisodeEnded() {
        if (_state.value.mode == TimerMode.EndOfEpisode) _state.value = TimerState()
    }

    private fun fade(leftMs: Long): Float =
        if (leftMs >= fadeMs) 1f else (leftMs.toFloat() / fadeMs).coerceIn(0f, 1f)
}
