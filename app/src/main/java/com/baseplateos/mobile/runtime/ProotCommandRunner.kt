package com.baseplateos.mobile.runtime

import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Executes bounded, non-interactive commands inside Debian through the
 * packaged Android PRoot engine. A full PTY is a separate milestone.
 */
class ProotCommandRunner(private val runtime: RuntimeManager) {
    data class Result(
        val output: String,
        val exitCode: Int,
        val timedOut: Boolean,
        val truncated: Boolean,
        val cancelled: Boolean
    )

    private val sessions = ProcessSessionController()

    fun hasActiveProcess(): Boolean = sessions.isBusy()

    /** Requests termination of the currently tracked PRoot process. */
    fun cancelActive(): Boolean = sessions.cancelActive()

    fun execute(
        command: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        onOutput: ((String) -> Unit)? = null
    ): Result {
        require(command.isNotBlank()) { "Enter a command first." }
        require(command.length <= MAX_COMMAND_LENGTH) { "Command is too long." }
        require(timeoutMs in 1_000L..MAX_TIMEOUT_MS) { "Invalid command timeout." }

        val proot = runtime.prootExecutable()
            ?: throw IllegalStateException("The Android PRoot engine is not installed.")
        val loader = runtime.prootLoader()
            ?: throw IllegalStateException("The PRoot ELF loader is missing from the native library directory.")
        val rootfs = runtime.rootfsDirectory
        require(java.io.File(rootfs, "etc/debian_version").isFile) {
            "Install Debian before opening the Linux terminal."
        }
        require(runtime.tempDirectory.isDirectory || runtime.tempDirectory.mkdirs()) {
            "Could not prepare the PRoot temporary directory."
        }

        val args = listOf(
            proot.absolutePath,
            "--link2symlink",
            "-0",
            "-r", rootfs.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-w", "/root",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "LANG=C.UTF-8",
            "DEBIAN_FRONTEND=noninteractive",
            "TERM=xterm-256color",
            "TMPDIR=/tmp",
            "/bin/sh", "-lc", command
        )

        val processBuilder = ProcessBuilder(args)
            .directory(runtime.runtimeDirectory)
            .redirectErrorStream(true)

        // Keep only the Android host variables needed by Bionic PRoot.
        val environment = processBuilder.environment()
        environment.clear()
        environment["ANDROID_ROOT"] = "/system"
        environment["ANDROID_DATA"] = "/data"
        environment["HOME"] = runtime.runtimeDirectory.absolutePath
        environment["TMPDIR"] = runtime.tempDirectory.absolutePath
        environment["PATH"] = "/system/bin:/system/xbin"
        environment["LANG"] = "C"
        environment["TERM"] = "xterm-256color"
        environment["LD_LIBRARY_PATH"] = runtime.nativeLibraryDirectory.absolutePath
        environment["PROOT_LOADER"] = loader.absolutePath
        environment["PROOT_TMP_DIR"] = runtime.tempDirectory.absolutePath

        val lease = sessions.acquire()
        var process: Process? = null
        var reader: Thread? = null
        val output = ByteArrayOutputStream()
        val truncated = booleanArrayOf(false)

        try {
            val startedProcess = processBuilder.start()
            process = startedProcess
            sessions.attach(lease, startedProcess)
            startedProcess.outputStream.close()

            val outputReader = Thread {
                InputStreamReader(startedProcess.inputStream, Charsets.UTF_8).use { input ->
                    val buffer = CharArray(2_048)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        val chunk = String(buffer, 0, count)
                        val encoded = chunk.toByteArray(Charsets.UTF_8)
                        synchronized(output) {
                            val remaining = MAX_OUTPUT_BYTES - output.size()
                            if (remaining > 0) output.write(encoded, 0, minOf(encoded.size, remaining))
                            if (encoded.size > remaining) truncated[0] = true
                        }
                        runCatching { onOutput?.invoke(chunk) }
                    }
                }
            }.apply {
                name = "BaseplateOS-CommandOutput"
                isDaemon = true
                start()
            }
            reader = outputReader

            val finished = startedProcess.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                startedProcess.destroyForcibly()
                startedProcess.waitFor(PROCESS_CLEANUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
            outputReader.join(OUTPUT_DRAIN_TIMEOUT_MS)

            val wasCancelled = lease.cancelled
            val text = synchronized(output) { output.toString(Charsets.UTF_8.name()) }
            return Result(
                output = text + if (truncated[0]) "\n[Output truncated by BaseplateOS]" else "",
                exitCode = if (finished && !wasCancelled) startedProcess.exitValue() else -1,
                timedOut = !finished && !wasCancelled,
                truncated = truncated[0],
                cancelled = wasCancelled
            )
        } catch (interrupted: InterruptedException) {
            process?.let { runCatching { it.destroyForcibly() } }
            Thread.currentThread().interrupt()
            throw IllegalStateException("Command execution was interrupted.", interrupted)
        } finally {
            process?.let {
                if (it.isAlive) runCatching { it.destroyForcibly() }
            }
            reader?.let { outputReader ->
                if (outputReader.isAlive) {
                    runCatching { outputReader.join(OUTPUT_DRAIN_TIMEOUT_MS) }
                }
            }
            sessions.release(lease)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val MAX_COMMAND_LENGTH = 4_096
        private const val MAX_TIMEOUT_MS = 1_200_000L
        private const val MAX_OUTPUT_BYTES = 128 * 1024
        private const val OUTPUT_DRAIN_TIMEOUT_MS = 2_000L
        private const val PROCESS_CLEANUP_TIMEOUT_MS = 2_000L
    }
}
