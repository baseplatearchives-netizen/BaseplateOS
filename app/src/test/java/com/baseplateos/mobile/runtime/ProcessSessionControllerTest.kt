package com.baseplateos.mobile.runtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessSessionControllerTest {
    @Test
    fun refusesOverlappingLinuxProcesses() {
        val controller = ProcessSessionController()
        val first = controller.acquire()

        val secondAttempt = runCatching { controller.acquire() }

        assertTrue(secondAttempt.isFailure)
        assertTrue(controller.isBusy())
        controller.release(first)
        assertFalse(controller.isBusy())
        controller.acquire().also(controller::release)
    }

    @Test
    fun cancellationTerminatesAttachedProcess() {
        val controller = ProcessSessionController()
        val lease = controller.acquire()
        val process = FakeProcess()
        controller.attach(lease, process)

        assertTrue(controller.cancelActive())

        assertTrue(lease.cancelled)
        assertTrue(process.wasDestroyed)
    }

    @Test
    fun cancellationBeforeProcessAttachmentIsNotLost() {
        val controller = ProcessSessionController()
        val lease = controller.acquire()

        assertTrue(controller.cancelActive())
        val process = FakeProcess()
        controller.attach(lease, process)

        assertTrue(lease.cancelled)
        assertTrue(process.wasDestroyed)
    }

    @Test
    fun releasingAnOldLeaseDoesNotClearANewerSession() {
        val controller = ProcessSessionController()
        val first = controller.acquire()
        controller.release(first)
        val second = controller.acquire()

        controller.release(first)

        assertTrue(controller.isBusy())
        controller.release(second)
        assertFalse(controller.isBusy())
    }

    private class FakeProcess : Process() {
        var wasDestroyed: Boolean = false
            private set

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = if (wasDestroyed) 137 else 0
        override fun exitValue(): Int = if (wasDestroyed) 137 else 0
        override fun destroy() {
            wasDestroyed = true
        }
        override fun destroyForcibly(): Process {
            destroy()
            return this
        }
        override fun isAlive(): Boolean = !wasDestroyed
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true
    }
}
