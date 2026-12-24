package com.baseplateos.mobile.runtime

import android.content.Context
import android.os.StatFs
import java.io.File
import org.json.JSONObject

/**
 * Owns app-private storage for the BaseplateOS Linux userspace.
 * The Android host OS and its kernel are never modified.
 */
class RuntimeManager(context: Context) {
    val runtimeDirectory = File(context.filesDir, "baseplate")
    val rootfsDirectory = File(runtimeDirectory, "rootfs")
    private val downloads = File(runtimeDirectory, "downloads")
    private val logs = File(runtimeDirectory, "logs")
    private val config = File(runtimeDirectory, "config")
    private val proot = File(runtimeDirectory, "bin/proot")

    data class Status(
        val workspaceReady: Boolean,
        val debianInstalled: Boolean,
        val debianVersion: String?,
        val prootAvailable: Boolean,
        val storagePath: String,
        val rootfsBytes: Long,
        val availableBytes: Long
    )

    fun prepareWorkspace(): Status {
        listOf(runtimeDirectory, downloads, logs, config).forEach { directory ->
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("Could not create BaseplateOS directory: ${directory.name}")
            }
        }
        return status()
    }

    fun status(): Status {
        val imageMarker = File(rootfsDirectory, ".baseplate-image.json")
        val version = if (File(rootfsDirectory, "etc/debian_version").isFile) {
            runCatching { File(rootfsDirectory, "etc/debian_version").readText().trim() }.getOrNull()
        } else null
        val installed = version != null && imageMarker.isFile
        val stat = StatFs(runtimeDirectory.parentFile?.absolutePath ?: runtimeDirectory.absolutePath)
        return Status(
            workspaceReady = runtimeDirectory.isDirectory && downloads.isDirectory &&
                logs.isDirectory && config.isDirectory,
            debianInstalled = installed,
            debianVersion = if (installed) version else null,
            prootAvailable = proot.isFile && proot.canExecute(),
            storagePath = runtimeDirectory.absolutePath,
            rootfsBytes = if (rootfsDirectory.isDirectory) directorySize(rootfsDirectory) else 0L,
            availableBytes = stat.availableBytes
        )
    }

    fun prootExecutable(): File? =
        proot.takeIf { it.isFile && it.canExecute() }

    private fun directorySize(directory: File): Long {
        var total = 0L
        directory.walkTopDown().forEach { file ->
            if (file.isFile) total += file.length()
        }
        return total
    }
}
