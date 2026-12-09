package com.example.tvdash

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Covers the two decisions that used to latch Long OK off for good: when an in-flight marker still blocks a
 * launch, and when a finished native run proves that nothing was injected. Both are pure functions of their
 * inputs, so no device, no su and no Android runtime are involved.
 *
 * The telemetry fixtures were captured from the real native binary (host build, fake uinput device).
 */
class UinputEnterHoldQuarantineTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val ttl = UinputEnterHold.QUARANTINE_TTL_MS
    private val boot = "5f1c2a9e-0000-4000-8000-000000000001"
    private val otherBoot = "9a8b7c6d-0000-4000-8000-000000000002"

    private fun marker(): File = File(tmp.root, "uinput_enter_hold.quarantine")

    private fun active(file: File, elapsed: Long, bootId: String = boot, wall: Long = System.currentTimeMillis()) =
        UinputEnterHold.quarantineActive(file, elapsed, wall, bootId)

    // ---------------------------------------------------------------- in-flight marker

    @Test
    fun missingMarkerIsNotAQuarantine() {
        assertFalse(active(marker(), elapsed = 10_000L))
    }

    @Test
    fun markerBodyIsVersionBootIdAndElapsedRealtime() {
        val f = marker()
        UinputEnterHold.writeMarker(f, boot, elapsedNowMs = 1_000L)
        assertEquals(listOf("v2", boot, "1000"), f.readLines())
    }

    @Test
    fun v2MarkerBlocksUntilTheTtlThenClearsItself() {
        val f = marker()
        UinputEnterHold.writeMarker(f, boot, elapsedNowMs = 1_000L)
        assertTrue(active(f, elapsed = 1_000L))
        assertTrue(active(f, elapsed = 1_000L + ttl - 1))
        assertTrue(f.exists())
        assertFalse(active(f, elapsed = 1_000L + ttl))
        assertFalse(f.exists())
    }

    @Test
    fun markerFromAnEarlierBootIsStale() {
        val f = marker()
        UinputEnterHold.writeMarker(f, boot, elapsedNowMs = 1_000L)
        assertFalse(active(f, elapsed = 2_000L, bootId = otherBoot))
        assertFalse(f.exists())
    }

    @Test
    fun unreadableBootIdIsNeverTreatedAsAReboot() {
        val f = marker()
        UinputEnterHold.writeMarker(f, boot, elapsedNowMs = 50_000L)
        // Same boot as far as elapsedRealtime can tell: the marker must still block.
        assertTrue(active(f, elapsed = 60_000L, bootId = ""))
        assertTrue(f.exists())
    }

    @Test
    fun markerWrittenWithoutABootIdStillBlocksOnElapsedRealtime() {
        val f = marker()
        UinputEnterHold.writeMarker(f, "", elapsedNowMs = 1_000L)
        assertTrue(active(f, elapsed = 2_000L, bootId = boot))
        assertFalse(active(f, elapsed = 1_000L + ttl, bootId = boot))
    }

    @Test
    fun elapsedRealtimeGoingBackwardsMeansTheDeviceRebooted() {
        val f = marker()
        UinputEnterHold.writeMarker(f, boot, elapsedNowMs = 50_000L)
        assertFalse(active(f, elapsed = 10_000L, bootId = ""))
        assertFalse(f.exists())
    }

    @Test
    fun legacyMarkerExpiresByFileAge() {
        val now = System.currentTimeMillis()
        val f = marker().also { it.writeText("NATIVE_DISPATCH_IN_PROGRESS") }

        assertTrue(f.setLastModified(now - 5_000L))
        assertTrue(active(f, elapsed = 0L, wall = now))

        assertTrue(f.setLastModified(now - ttl - 5_000L))
        assertFalse(active(f, elapsed = 0L, wall = now))
        assertFalse(f.exists())
    }

    @Test
    fun legacyMarkerFromTheFutureIsTreatedAsExpired() {
        val now = System.currentTimeMillis()
        val f = marker().also { it.writeText("NATIVE_DISPATCH_IN_PROGRESS") }
        assertTrue(f.setLastModified(now + 60_000L))
        assertFalse(active(f, elapsed = 0L, wall = now))
    }

    @Test
    fun tornMarkerFallsBackToFileAge() {
        val now = System.currentTimeMillis()
        val f = marker().also { it.writeText("v2\n$boot\n") } // timestamp line missing
        assertTrue(f.setLastModified(now - 5_000L))
        assertTrue(active(f, elapsed = 0L, wall = now))
    }

    // ---------------------------------------------------------------- outcome classification

    // Real telemetry captured from the native binary against a fake uinput device (host build).
    private val success = """
        NATIVE=UINPUT_ENTER_HOLD ABI_TARGET=armeabi-v7a KEY=KEY_ENTER CODE=28 HOLD_MS=1200
        STATE=UINPUT_OPEN MONOTONIC_NS=118064455060
        STATE=DEVICE_CREATED MONOTONIC_NS=118064458407
        DEVICE_READY_DELAY_MS=1200
        STATE=DEVICE_READY MONOTONIC_NS=119264686582
        STATE=KEY_DOWN_BEGIN MONOTONIC_NS=119264712937
        STATE=KEY_DOWN_ACCEPTED MONOTONIC_NS=119264728874
        HOLD_COMPLETE REQUESTED_MS=1200 ACTUAL_MS=1200
        STATE=KEY_UP_BEGIN MONOTONIC_NS=120464926638
        STATE=KEY_UP_ACCEPTED MONOTONIC_NS=120464935210
        STATE=DEVICE_DESTROYED MONOTONIC_NS=120615100563
        STATE=UINPUT_FD_CLOSED MONOTONIC_NS=120615113946
        STATE=UINPUT_ENTER_HOLD_PASS MONOTONIC_NS=120615114361
    """.trimIndent()

    // /dev/uinput missing, current binary: ends with a terminal FAIL line.
    private val deviceMissing = """
        NATIVE=UINPUT_ENTER_HOLD ABI_TARGET=armeabi-v7a KEY=KEY_ENTER CODE=28 HOLD_MS=1200
        open /dev/uinput: No such file or directory
        STATE=UINPUT_ENTER_HOLD_FAIL MONOTONIC_NS=124385399569
    """.trimIndent()

    // Same condition, binary from before the terminal FAIL line existed.
    private val oldBinaryDeviceMissing = """
        NATIVE=UINPUT_ENTER_HOLD ABI_TARGET=armeabi-v7a KEY=KEY_ENTER CODE=28 HOLD_MS=1200
        open /dev/uinput: No such file or directory
    """.trimIndent()

    @Test
    fun completeRunIsSent() {
        assertEquals(UinputEnterHold.Result.SENT, UinputEnterHold.classify(0, success))
    }

    @Test
    fun missingDeviceIsProvablyNotInjected() {
        assertEquals(UinputEnterHold.Result.UNAVAILABLE, UinputEnterHold.classify(1, deviceMissing))
    }

    @Test
    fun rootDeniedBeforeTheBinaryRanIsProvablyNotInjected() {
        assertEquals(
            UinputEnterHold.Result.UNAVAILABLE,
            UinputEnterHold.classify(1, "su: uid 10123 not allowed to su")
        )
    }

    @Test
    fun telemetrySinkFullBeforeAnyInjectionIsProvablyNotInjected() {
        // The native binary refuses to inject when STATE=KEY_DOWN_BEGIN cannot be written: exit 1, empty file.
        assertEquals(UinputEnterHold.Result.UNAVAILABLE, UinputEnterHold.classify(1, ""))
    }

    @Test
    fun failureAfterKeyDownBeginIsUncertain() {
        val afterDown = success.lineSequence()
            .takeWhile { !it.startsWith("HOLD_COMPLETE") }
            .joinToString("\n") + "\nSTATE=UINPUT_ENTER_HOLD_FAIL MONOTONIC_NS=1"
        assertEquals(UinputEnterHold.Result.UNCERTAIN, UinputEnterHold.classify(1, afterDown))
    }

    @Test
    fun anOldBinaryThatStoppedWithoutATerminalLineIsUncertain() {
        assertEquals(UinputEnterHold.Result.UNCERTAIN, UinputEnterHold.classify(1, oldBinaryDeviceMissing))
    }

    @Test
    fun zeroExitWithIncompleteTelemetryIsNeverTrusted() {
        assertEquals(UinputEnterHold.Result.UNCERTAIN, UinputEnterHold.classify(0, ""))
        assertEquals(UinputEnterHold.Result.UNCERTAIN, UinputEnterHold.classify(0, deviceMissing))
    }

    @Test
    fun aKilledClientWithOnlyTheBannerIsUncertain() {
        val bannerOnly = success.lineSequence().first()
        assertEquals(UinputEnterHold.Result.UNCERTAIN, UinputEnterHold.classify(137, bannerOnly))
    }

    @Test
    fun aShortHoldIsNeverSent() {
        val shortHold = success.replace("ACTUAL_MS=1200", "ACTUAL_MS=900")
        assertEquals(UinputEnterHold.Result.UNCERTAIN, UinputEnterHold.classify(0, shortHold))
    }
}
