package squareup.mobile

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalTimeTest {
    @Test
    fun formatsDateAfterConvertingToLocalTime() {
        val zone = TimeZone.of("Europe/Moscow")
        assertEquals("25.12.2026 01:17", "2026-12-24T22:17:43Z".displayTime(zone))
        assertEquals("25.12.2026 20:54", "2026-12-25T17:54:00Z".displayTime(zone))
    }
}
