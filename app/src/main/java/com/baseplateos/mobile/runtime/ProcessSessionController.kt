package com.baseplateos.mobile.runtime

/**
 * Owns the single foreground PRoot process slot. A lease is reserved before
 * ProcessBuilder starts so cancellation cannot race past process creation.
 */
internal class ProcessSessionController {
    internal class Lease internal constructor() {
        @Volatile
        var cancelled: Boolean = false
            internal set

        @Volatile
        internal var process: Process? = null
    }

    private val lock = Any()
    private var active: Lease? = null

    fun acquire(): Lease = synchronized(lock) {
        check(active == null) { "Another BaseplateOS Linux operation is already running." }
        Lease().also { active = it }
    }

    fun attach(lease: Lease, process: Process) {
        val cancelImmediately = synchronized(lock) {
            check(active === lease) { "Linux process lease is no longer active." }
            lease.process = process
            lease.cancelled
        }
        if (cancelImmediately) terminate(process)
    }

    fun cancelActive(): Boolean {
        val lease = synchronized(lock) {
            active?.also { it.cancelled = true }
        } ?: return false

        lease.process?.let(::terminate)
        return true
    }

    fun isBusy(): Boolean = synchronized(lock) { active != null }

    fun release(lease: Lease) {
        synchronized(lock) {
            if (active === lease) active = null
        }
    }

    private fun terminate(process: Process) {
        runCatching { process.destroyForcibly() }
    }
}
