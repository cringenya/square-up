package squareup.mobile

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalTimeTest {
    @Test
    fun formatsDateAfterConvertingToLocalTime() {
        val zone = TimeZone.of("Europe/Moscow")
        assertEquals("25.12.2026 17:01", "2026-12-24T22:17:43Z".displayTime(zone))
    }
}
