package by.mvd.residential.security

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LoginThrottleTest {
    private var time = 0L
    private val throttle = LoginThrottle { time }
    private fun miss() = throttle.check<String>("sample") { null }
    private fun paused() = assertFailsWith<LoginPaused> {
        throttle.check("sample") { error("Verification should be deferred") }
    }.retryAfterSeconds

    @Test
    fun rollingWindowAndRounding() {
        miss()
        time = 20_000_000_000
        repeat(7) { miss() }
        assertEquals(40L, paused())
        time = 59_999_999_999
        assertEquals(1L, paused())
        time++
        miss()
        assertEquals(20L, paused())
        time += 60_000_000_000
        assertEquals("ok", throttle.check("sample") { "ok" })
    }

    @Test
    fun independentAccountsAndResetOnSuccess() {
        repeat(7) { miss() }
        throttle.check("sample") { "ok" }
        repeat(8) { miss() }
        assertEquals(60L, paused())
        assertEquals("ok", throttle.check("other") { "ok" })
        assertEquals(60L, paused())
    }

    @Test
    fun reservesBeforeVerificationStarts() {
        repeat(7) { miss() }
        throttle.check("sample") {
            assertEquals(60L, paused())
            "ok"
        }
        assertEquals("ok", throttle.check("sample") { "ok" })
    }
}
