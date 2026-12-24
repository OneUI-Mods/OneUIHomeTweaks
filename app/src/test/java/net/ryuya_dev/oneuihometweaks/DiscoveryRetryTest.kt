package net.ryuya_dev.oneuihometweaks

import net.ryuya_dev.oneuihometweaks.compat.DexRuntimeCache.PendingDiscoveryException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryRetryTest {
    private class Guard {
        var cancellations = 0

        fun cancelAttempt() {
            cancellations++
        }
    }

    private val guards = mutableListOf<Guard>()
    private val retries = ArrayDeque<() -> Unit>()
    private val failures = mutableListOf<Pair<Int, Throwable>>()
    private var stopped = false

    private fun start(install: (Int) -> Unit) {
        DiscoveryRetryRunner.run<Guard>(
            shouldStop = { stopped },
            cancelAttempt = { guard -> checkNotNull(guard).cancelAttempt() },
            scheduleRetry = { _, retry ->
                assertEquals(1, guards.last().cancellations)
                retries.addLast(retry)
            },
            onFailure = { attempt, error -> failures.add(attempt to error) },
        ) { trackGuard ->
            val guard = Guard()
            guards.add(guard)
            trackGuard(guard)
            install(guards.lastIndex)
        }
    }

    @Test
    fun twoPendingRulesCancelTheirOwnGuardsThenSucceed() {
        var successes = 0
        start { attempt ->
            if (attempt < 2) throw PendingDiscoveryException("rule-$attempt")
            successes++
        }
        retries.removeFirst().invoke()
        retries.removeFirst().invoke()

        assertEquals(listOf(1, 1, 0), guards.map { it.cancellations })
        assertEquals(1, successes)
        assertTrue(retries.isEmpty())
        assertTrue(failures.isEmpty())
    }

    @Test
    fun failureDuringRetryCancelsGuardAndStops() {
        val failure = IllegalArgumentException("invalid")
        start { attempt ->
            if (attempt == 0) throw PendingDiscoveryException("rule")
            throw failure
        }
        retries.removeFirst().invoke()

        assertEquals(listOf(1, 1), guards.map { it.cancellations })
        assertTrue(retries.isEmpty())
        assertEquals(1, failures.single().first)
        assertSame(failure, failures.single().second)
    }

    @Test
    fun pendingAtRetryLimitCancelsLastGuardAndStops() {
        val limit = DiscoveryRetryRunner.MAX_DISCOVERY_RETRIES
        start { throw PendingDiscoveryException("rule") }
        repeat(limit) { retries.removeFirst().invoke() }

        assertEquals(List(limit + 1) { 1 }, guards.map { it.cancellations })
        assertTrue(retries.isEmpty())
        assertEquals(limit, failures.single().first)
        assertTrue(failures.single().second is PendingDiscoveryException)
    }

    @Test
    fun retirementWhileWaitingPreventsAnotherAttempt() {
        start { throw PendingDiscoveryException("rule") }
        stopped = true
        retries.removeFirst().invoke()

        assertEquals(listOf(1), guards.map { it.cancellations })
        assertTrue(retries.isEmpty())
        assertTrue(failures.isEmpty())
    }
}
