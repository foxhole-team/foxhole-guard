package com.foxhole.guard.router

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class RouterRetainedIoTest {
    @Test fun deliveredTransactionRetainsItsTransportUntilTheOwnerClosesIt() = runTest {
        val closed = AtomicInteger()
        val transport = ownedTransport(closed)
        val result = async {
            retainedRouterIo(StandardTestDispatcher(testScheduler)) { register ->
                register(transport)
                transport
            }
        }
        runCurrent()
        assertEquals(0, closed.get())
        result.await().close()
        assertEquals(1, closed.get())
    }

    @Test fun failureClosesTheRegisteredTransport() = runTest {
        val closed = AtomicInteger()
        val released = CountDownLatch(1)
        val failure = async {
            runCatching {
                retainedRouterIo<Closeable>(StandardTestDispatcher(testScheduler)) { register ->
                    register(ownedTransport(closed, released))
                    throw IllegalArgumentException("fixture")
                }
            }
        }
        runCurrent()
        assertTrue(released.await(5, TimeUnit.SECONDS))
        assertEquals(1, closed.get())
        assertThrows(IllegalArgumentException::class.java) { failure.getCompleted().getOrThrow() }
    }

    @Test fun cancellationBeforeDeliveryClosesAnUnclaimedTransaction() = runTest {
        val closed = AtomicInteger()
        val released = CountDownLatch(1)
        val owner = async {
            retainedRouterIo(StandardTestDispatcher(testScheduler)) { register ->
                val transport = ownedTransport(closed, released)
                register(transport)
                coroutineContext[kotlinx.coroutines.Job]?.cancel()
                transport
            }
        }
        runCurrent()
        assertEquals(true, owner.isCancelled)
        assertTrue(released.await(5, TimeUnit.SECONDS))
        assertEquals(1, closed.get())
    }

    private fun ownedTransport(counter: AtomicInteger, released: CountDownLatch? = null): Closeable {
        val closed = AtomicBoolean()
        return Closeable {
            if (closed.compareAndSet(false, true)) {
                counter.incrementAndGet()
                released?.countDown()
            }
        }
    }
}
