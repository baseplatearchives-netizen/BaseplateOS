package com.baseplateos.mobile.runtime

import android.content.Context
import android.os.StatFs
import java.io.File
import java.nio.file.Files

/**
 * Owns app-private Linux userspace storage and discovers the PRoot engine
 * extracted by Android from the APK's arm64-v8a native library directory.
 *
 * Android may mount writable app data without execute permission. Therefore
 * native executables must not be copied into filesDir and run from there.
 */
class RuntimeManager(context: Context) {
    val runtimeDirectory = File(context.filesDir, "baseplate")
    val rootfsDirectory = File(runtimeDirectory, "rootfs")
    val tempDirectory = File(context.cacheDir, "baseplate-proot-tmp")
    val nativeLibraryDirectory = File(context.applicationInfo.nativeLibraryDir)

    private val downloads = File(runtimeDirectory, "downloads")
    private val logs = File(runtimeDirectory, "logs")
    private val config = File(runtimeDirectory, "config")
    private val proot = File(nativeLibraryDirectory, "libproot.so")
    private val prootLoader = File(nativeLibraryDirectory, "libproot-loader.so")
    private val tallocLibrary = File(nativeLibraryDirectory, "libtalloc.so")
    private val shmemLibrary = File(nativeLibraryDirectory, "libandroid-shmem.so")

    data class Status(
        val workspaceReady: Boolean,
        val debianInstalled: Boolean,
        val debianVersion: String?,
        val prootAvailable: Boolean,
        val missingNativeFiles: List<String>,
        val storagePath: String,
        val rootfsBytes: Long,
        val availableBytes: Long
    )

    fun prepareWorkspace(): Status {
        listOf(runtimeDirectory, downloads, logs, config, tempDirectory).forEach { directory ->
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("Could not create BaseplateOS directory: ${directory.name}")
            }
        }
        recoverInterruptedInstall()
        return status()
    }

    /**
     * If Android stops the app while the installer is swapping rootfs folders,
     * recover the last verified filesystem rather than leaving the runtime
     * without a Debian root.
     */
    private fun recoverInterruptedInstall() {
        val previous = File(runtimeDirectory, "rootfs.previous")
        if (!previous.exists()) return

        val activeValid = isValidRootfs(rootfsDirectory)
        val previousValid = isValidRootfs(previous)

        when {
            activeValid -> deleteTreeWithoutFollowingLinks(previous)
            previousValid -> {
                deleteTreeWithoutFollowingLinks(rootfsDirectory)
                if (!previous.renameTo(rootfsDirectory)) {
                    throw IllegalStateException("Could not restore the previous Debian filesystem.")
                }
            }
            else -> {
                // Neither folder is a validated Debian install. Keep the app
                // recoverable and let the user start a clean installation.
                deleteTreeWithoutFollowingLinks(previous)
            }
        }
    }

    private fun isValidRootfs(directory: File): Boolean =
        File(directory, "etc/debian_version").isFile &&
            File(directory, ".baseplate-image.json").isFile &&
            File(directory, "bin/sh").isFile &&
            File(directory, "usr/bin/env").isFile &&
            File(directory, "usr/bin/apt-get").isFile

    private fun deleteTreeWithoutFollowingLinks(file: File) {
        val path = file.toPath()
        if (!Files.exists(path) && !Files.isSymbolicLink(path)) return
        if (Files.isSymbolicLink(path) || !file.isDirectory) {
            Files.deleteIfExists(path)
            return
        }
        file.listFiles()?.forEach(::deleteTreeWithoutFollowingLinks)
        Files.deleteIfExists(path)
    }

    fun status(): Status {
        val imageMarker = File(rootfsDirectory, ".baseplate-image.json")
        val version = if (File(rootfsDirectory, "etc/debian_version").isFile) {
            runCatching { File(rootfsDirectory, "etc/debian_version").readText().trim() }.getOrNull()
        } else null
        val installed = version != null && imageMarker.isFile &&
            File(rootfsDirectory, "bin/sh").isFile &&
            File(rootfsDirectory, "usr/bin/env").isFile &&
            File(rootfsDirectory, "usr/bin/apt-get").isFile
        val requiredNative = listOf(proot, prootLoader, tallocLibrary, shmemLibrary)
        val missing = requiredNative.filterNot { it.isFile && it.canRead() }.map { it.name }
        val executableFilesReady = proot.canExecute() && prootLoader.canExecute()
        val stat = StatFs(contextStoragePath())
        return Status(
            workspaceReady = runtimeDirectory.isDirectory && downloads.isDirectory &&
                logs.isDirectory && config.isDirectory && tempDirectory.isDirectory,
            debianInstalled = installed,
            debianVersion = if (installed) version else null,
            prootAvailable = missing.isEmpty() && executableFilesReady,
            missingNativeFiles = missing,
            storagePath = runtimeDirectory.absolutePath,
            rootfsBytes = if (rootfsDirectory.isDirectory) directorySize(rootfsDirectory) else 0L,
            availableBytes = stat.availableBytes
        )
    }

    fun prootExecutable(): File? =
        proot.takeIf { it.isFile && it.canExecute() }

    fun prootLoader(): File? =
        prootLoader.takeIf { it.isFile && it.canExecute() }

    private fun contextStoragePath(): String =
        runtimeDirectory.parentFile?.absolutePath ?: runtimeDirectory.absolutePath

    private fun directorySize(directory: File): Long {
        var total = 0L
        directory.walkTopDown().forEach { file ->
            if (file.isFile) total += file.length()
        }
        return total
    }
}
