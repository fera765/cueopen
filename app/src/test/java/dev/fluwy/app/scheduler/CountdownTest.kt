package dev.fluwy.app.scheduler

import org.junit.Assert.assertEquals
import org.junit.Test

class CountdownTest {
    @Test fun readable() {
        assertEquals("45 s", ScheduleText.countdown(45_000))
        assertEquals("45 min", ScheduleText.countdown(45 * 60_000L))
        assertEquals("2 h", ScheduleText.countdown(2 * 3_600_000L))
        assertEquals("2 h 5 min", ScheduleText.countdown(2 * 3_600_000L + 5 * 60_000L))
        assertEquals("23 h 42 min", ScheduleText.countdown(1422L * 60_000L))
        assertEquals("1 d 22 h", ScheduleText.countdown(46 * 3_600_000L))
    }
}
