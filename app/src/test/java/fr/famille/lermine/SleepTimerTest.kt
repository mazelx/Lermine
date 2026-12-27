package fr.famille.lermine

import fr.famille.lermine.data.PinHasher
import fr.famille.lermine.playback.SleepTimer
import fr.famille.lermine.playback.TimerAction
import fr.famille.lermine.playback.TimerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SleepTimerTest {

    @Test
    fun offNeverPauses() {
        val timer = SleepTimer()
        assertEquals(TimerAction(1f, false), timer.tick(10_000, true, 0, 60_000))
    }

    @Test
    fun minutesCountOnlyWhilePlayingThenFadeAndPause() {
        val timer = SleepTimer(fadeMs = 30_000)
        timer.set(TimerMode.Minutes(15))
        assertEquals(15 * 60_000L, timer.state.value.remainingMs)

        timer.tick(60_000, playing = false, positionMs = 0, durationMs = 0)
        assertEquals("En pause, le temps ne défile pas", 15 * 60_000L, timer.state.value.remainingMs)

        assertEquals(TimerAction(1f, false), timer.tick(14 * 60_000L, true, 0, 0))
        assertEquals(60_000L, timer.state.value.remainingMs)

        val half = timer.tick(45_000, true, 0, 0)
        assertEquals(0.5f, half.volume, 0.001f)
        assertEquals(false, half.pause)

        val end = timer.tick(15_000, true, 0, 0)
        assertEquals(TimerAction(1f, true), end)
        assertEquals(TimerMode.Off, timer.state.value.mode)
    }

    @Test
    fun everyDurationIsAvailable() {
        for (m in listOf(15, 30, 45)) {
            val timer = SleepTimer()
            timer.set(TimerMode.Minutes(m))
            assertEquals(m * 60_000L, timer.state.value.remainingMs)
        }
    }

    @Test
    fun endOfEpisodeFadesNearTheEnd() {
        val timer = SleepTimer(fadeMs = 30_000)
        timer.set(TimerMode.EndOfEpisode)
        assertEquals(1f, timer.tick(500, true, 10_000, 600_000).volume)
        assertEquals(0.25f, timer.tick(500, true, 592_500, 600_000).volume, 0.001f)
        assertEquals(TimerAction(1f, true), timer.tick(500, true, 599_900, 600_000))
        assertEquals(TimerMode.Off, timer.state.value.mode)
    }

    @Test
    fun episodeEndingNaturallyClearsEndOfEpisodeTimer() {
        val timer = SleepTimer()
        timer.set(TimerMode.EndOfEpisode)
        timer.onEpisodeEnded()
        assertEquals(TimerMode.Off, timer.state.value.mode)
    }

    @Test
    fun cancellingRestoresFullVolume() {
        val timer = SleepTimer(fadeMs = 30_000)
        timer.set(TimerMode.Minutes(15))
        timer.tick(15 * 60_000L - 10_000, true, 0, 0)
        timer.set(TimerMode.Off)
        assertEquals(TimerAction(1f, false), timer.tick(500, true, 0, 0))
    }

    @Test
    fun pinHashDependsOnSaltAndCode() {
        for (n in 0..40) {
            val bytes = ByteArray(n) { (it * 37 + n).toByte() }
            assertEquals(java.util.Base64.getEncoder().encodeToString(bytes), PinHasher.base64(bytes))
        }
        val salt = PinHasher.newSalt()
        assertEquals(PinHasher.hash("1234", salt), PinHasher.hash("1234", salt))
        assertNotEquals(PinHasher.hash("1234", salt), PinHasher.hash("1235", salt))
        assertNotEquals(PinHasher.hash("1234", salt), PinHasher.hash("1234", PinHasher.newSalt()))
    }
}
