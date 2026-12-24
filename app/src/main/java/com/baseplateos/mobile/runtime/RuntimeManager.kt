package com.baseplateos.mobile.runtime

import android.content.Context
import android.os.StatFs
import java.io.File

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
                throw IllegalStateException("Could not create BaseplateOS directory: \${directory.name}")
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
