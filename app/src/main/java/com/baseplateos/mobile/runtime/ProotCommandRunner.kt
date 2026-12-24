package com.baseplateos.mobile.runtime

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Executes non-interactive commands inside the Debian userspace once a
 * compatible PRoot executable is bundled. No Android root access is used.
 *
 * This is intentionally a command runner, not a PTY terminal emulator;
 * full-screen terminal applications need a real pseudo-terminal integration.
 */
class ProotCommandRunner(private val runtime: RuntimeManager) {
    data class Result(
        val output: String,
        val exitCode: Int,
        val timedOut: Boolean,
        val truncated: Boolean
    )

    fun execute(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Result {
        require(command.isNotBlank()) { "Enter a command first." }
        require(command.length <= MAX_COMMAND_LENGTH) { "Command is too long." }
        require(timeoutMs in 1_000L..MAX_TIMEOUT_MS) { "Invalid command timeout." }

        val proot = runtime.prootExecutable()
            ?: throw IllegalStateException("The native PRoot runtime has not been installed.")
        val rootfs = runtime.rootfsDirectory
        require(File(rootfs, "etc/debian_version").isFile) {
            "Install Debian before opening the Linux terminal."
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
            "/bin/sh", "-lc", command
        )

        val process = ProcessBuilder(args)
            .directory(runtime.runtimeDirectory)
            .redirectErrorStream(true)
            .start()

        process.outputStream.close()
        val output = ByteArrayOutputStream()
        val truncated = booleanArrayOf(false)
        val reader = Thread {
            process.inputStream.use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    synchronized(output) {
                        val remaining = MAX_OUTPUT_BYTES - output.size()
                        if (remaining > 0) {
                            output.write(buffer, 0, minOf(count, remaining))
                        }
                        if (count > remaining) truncated[0] = true
                    }
                }
            }
        }.apply {
            name = "BaseplateOS-CommandOutput"
            isDaemon = true
            start()
        }

        val finished = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            process.destroyForcibly()
            Thread.currentThread().interrupt()
            throw IllegalStateException("Command execution was interrupted.", interrupted)
        }

        if (!finished) process.destroyForcibly()
        reader.join(2_000L)

        val text = synchronized(output) { output.toString(Charsets.UTF_8.name()) }
        return Result(
            output = text + if (truncated[0]) "\n[Output truncated by BaseplateOS]" else "",
            exitCode = if (finished) process.exitValue() else -1,
            timedOut = !finished,
            truncated = truncated[0]
        )
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val MAX_COMMAND_LENGTH = 4_096
        private const val MAX_TIMEOUT_MS = 300_000L
        private const val MAX_OUTPUT_BYTES = 128 * 1024
    }
}
