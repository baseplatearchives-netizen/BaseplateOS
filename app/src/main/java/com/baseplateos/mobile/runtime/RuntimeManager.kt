package com.baseplateos.mobile.runtime

import android.content.Context
import java.io.File

/**
 * Owns BaseplateOS runtime storage inside the Android app sandbox.
 *
 * This deliberately does not claim that Debian or proot is installed.
 * It only prepares the directories required by the future bootstrapper.
 */
class RuntimeManager(context: Context) {
    private val root = File(context.filesDir, "baseplate")
    private val rootfs = File(root, "rootfs")
    private val downloads = File(root, "downloads")
    private val logs = File(root, "logs")
    private val config = File(root, "config")

    data class Status(
        val workspaceReady: Boolean,
        val debianInstalled: Boolean,
        val prootAvailable: Boolean,
        val storagePath: String
    )

    fun prepareWorkspace(): Status {
        listOf(root, rootfs, downloads, logs, config).forEach { directory ->
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("Could not create BaseplateOS directory: ${directory.name}")
            }
        }
        return status()
    }

    fun status(): Status = Status(
        workspaceReady = root.isDirectory &&
            rootfs.isDirectory &&
            downloads.isDirectory &&
            logs.isDirectory &&
            config.isDirectory,
        debianInstalled = File(rootfs, "etc/debian_version").isFile,
        prootAvailable = File(root, "bin/proot").canExecute(),
        storagePath = root.absolutePath
    )
}
