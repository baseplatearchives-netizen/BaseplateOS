package com.baseplateos.mobile.runtime

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootfsFileRepositoryTest {
    private val root = Files.createTempDirectory("baseplate-rootfs-test").toFile()
    private val outside = Files.createTempDirectory("baseplate-outside-test").toFile()

    @After
    fun cleanUp() {
        root.deleteRecursively()
        outside.deleteRecursively()
    }

    @Test
    fun listsRootfsDirectoriesBeforeFiles() {
        File(root, "etc").mkdirs()
        File(root, "etc/os-release").writeText("ID=debian")
        File(root, "hello.txt").writeText("hello")

        val entries = RootfsFileRepository(root).list("")

        assertEquals("etc", entries.first().name)
        assertTrue(entries.first().isDirectory)
        assertEquals("hello.txt", entries.last().name)
    }

    @Test
    fun rejectsParentTraversal() {
        File(outside, "private.txt").writeText("not part of rootfs")
        val repository = RootfsFileRepository(root)

        val error = runCatching { repository.list("../" + outside.name) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun hidesSymlinksThatResolveOutsideRootfs() {
        File(outside, "secret.txt").writeText("outside")
        Files.createSymbolicLink(File(root, "escape").toPath(), outside.toPath())

        val entries = RootfsFileRepository(root).list("")

        assertFalse(entries.any { it.name == "escape" })
    }

    @Test
    fun previewsSmallUtf8TextFiles() {
        File(root, "etc").mkdirs()
        File(root, "etc/os-release").writeText("ID=debian")
        val preview = RootfsFileRepository(root).readSmallTextFile("etc/os-release")

        assertEquals("ID=debian", preview)
    }
    @Test
    fun rejectsTextPreviewOutsideRootfs() {
        File(outside, "secret.txt").writeText("outside")
        val error = runCatching {
            RootfsFileRepository(root).readSmallTextFile("../${outside.name}/secret.txt")
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun rejectsTextPreviewLargerThanLimit() {
        File(root, "large.txt").writeText("x".repeat(1_024))
        val error = runCatching {
            RootfsFileRepository(root).readSmallTextFile("large.txt", maxBytes = 100)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun rejectsFileSymlinkThatLeavesRootfs() {
        File(outside, "secret.txt").writeText("outside")
        Files.createSymbolicLink(File(root, "escape.txt").toPath(), File(outside, "secret.txt").toPath())
        val error = runCatching {
            RootfsFileRepository(root).readSmallTextFile("escape.txt")
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

}
