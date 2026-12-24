package com.baseplateos.mobile.runtime

import java.io.File

data class RootfsEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

/**
 * Read-only browser for the installed Debian filesystem. Canonical path
 * checks prevent a symlink from exposing files outside the Debian rootfs.
 */
class RootfsFileRepository(private val rootfs: File) {
    fun list(relativePath: String): List<RootfsEntry> {
        require(rootfs.isDirectory) { "Install Debian before browsing Linux files." }
        val root = rootfs.canonicalFile
        val current = File(root, relativePath).canonicalFile
        require(current.path == root.path || current.path.startsWith(root.path + File.separator)) {
            "That path is outside the Debian filesystem."
        }
        require(current.isDirectory) { "This location is not a directory." }

        return current.listFiles()
            .orEmpty()
            .mapNotNull { file ->
                val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return@mapNotNull null
                if (canonical.path != root.path && !canonical.path.startsWith(root.path + File.separator)) {
                    return@mapNotNull null
                }
                val path = root.toPath().relativize(file.toPath()).toString()
                RootfsEntry(
                    name = file.name,
                    relativePath = path,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L
                )
            }
            .sortedWith(compareByDescending<RootfsEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun readSmallTextFile(relativePath: String, maxBytes: Int = 64 * 1024): String {
        require(maxBytes in 1..256 * 1024) { "Invalid preview size." }
        val root = rootfs.canonicalFile
        val target = File(root, relativePath).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) {
            "That file is outside the Debian filesystem."
        }
        require(target.isFile && target.length() <= maxBytes) {
            "Only small text files can be previewed."
        }
        return target.readText(Charsets.UTF_8)
    }
}
