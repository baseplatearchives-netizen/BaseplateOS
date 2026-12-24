package com.baseplateos.mobile.runtime

import java.io.ByteArrayOutputStream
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
        val truncated: Boolean
    )

    fun execute(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Result {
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

        // Keep host Android paths available to the Bionic-linked PRoot binary,
        // but do not leak the Android app's full inherited environment into it.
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

        val process = processBuilder.start()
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
