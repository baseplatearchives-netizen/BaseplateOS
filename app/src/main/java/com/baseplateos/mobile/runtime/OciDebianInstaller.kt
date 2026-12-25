package com.baseplateos.mobile.runtime

import android.os.StatFs
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

/**
 * Installs the official Debian stable-slim ARM64 OCI image into an app-private
 * rootfs. Layers are digest-checked and extracted into a staging directory;
 * the existing installation is replaced only after the new rootfs validates.
 *
 * This installs a filesystem only. It does not install or emulate a Linux
 * kernel, and it cannot start a shell until a compatible native PRoot runtime
 * has been packaged and validated separately.
 */
class OciDebianInstaller(
    private val runtimeRoot: File,
    private val onProgress: (Progress) -> Unit = {}
) {
    data class Progress(
        val phase: String,
        val percent: Int,
        val detail: String
    )

    data class Result(
        val image: String,
        val manifestDigest: String,
        val installedBytes: Long
    )

    private data class Descriptor(
        val digest: String,
        val size: Long,
        val mediaType: String
    )

    private data class Layer(val descriptor: Descriptor)

    private val rootfs = File(runtimeRoot, "rootfs")
    private val staging = File(runtimeRoot, "rootfs.installing")
    private val previous = File(runtimeRoot, "rootfs.previous")
    private val downloads = File(runtimeRoot, "downloads")
    private val repository = "library/debian"
    private val reference = "stable-slim"
    private val registry = "https://registry-1.docker.io"
    private val userAgent = "BaseplateOS/0.1 (Android; ARM64)"

    suspend fun install(): Result = withContext(Dispatchers.IO) {
        ensureDirectories()
        checkStorageSpace()

        val token = fetchRegistryToken()
        emit("Preparing", 2, "Resolving Debian stable-slim for ARM64")
        val indexResponse = registryJson(
            "/v2/$repository/manifests/$reference",
            token,
            INDEX_ACCEPT
        )
        val index = JSONObject(indexResponse.body)
        val imageManifestDigest: String
        val imageManifest: JSONObject

        if (index.has("manifests")) {
            val selected = selectArm64Manifest(index.getJSONArray("manifests"))
            imageManifestDigest = selected.getString("digest")
            require(imageManifestDigest.matches(Regex("sha256:[a-fA-F0-9]{64}"))) { "Invalid Debian manifest digest" }
            imageManifest = JSONObject(
                registryJson(
                    "/v2/$repository/manifests/$imageManifestDigest",
                    token,
                    MANIFEST_ACCEPT
                ).body
            )
        } else {
            imageManifest = index
            imageManifestDigest = indexResponse.digest.ifBlank {
                sha256(indexResponse.body.toByteArray(Charsets.UTF_8))
            }
            require(imageManifestDigest.matches(Regex("sha256:[a-fA-F0-9]{64}"))) {
                "The Debian registry did not return a valid manifest digest"
            }
        }

        val configDescriptor = descriptor(imageManifest.getJSONObject("config"))
        val config = JSONObject(
            registryJson("/v2/$repository/blobs/${configDescriptor.digest}", token, CONFIG_ACCEPT).body
        )
        val architecture = config.optString("architecture", "")
        val operatingSystem = config.optString("os", "")
        require(operatingSystem == "linux" && architecture == "arm64") {
            "Debian image platform mismatch: expected linux/arm64, got $operatingSystem/$architecture"
        }

        val layerDescriptors = imageManifest.getJSONArray("layers")
        require(layerDescriptors.length() in 1..32) { "Unexpected Debian image layer count" }
        val layers = (0 until layerDescriptors.length()).map { index ->
            Layer(descriptor(layerDescriptors.getJSONObject(index)))
        }
        val compressedBytes = layers.sumOf { it.descriptor.size }
        checkStorageSpace(compressedBytes)

        downloads.listFiles()?.filter { it.name.endsWith(".layer") }?.forEach(::deleteTree)
        deleteTree(staging)
        check(staging.mkdirs()) { "Could not create the temporary Debian rootfs" }

        try {
            var downloadedBefore = 0L
            layers.forEachIndexed { index, layer ->
                coroutineContext.ensureActive()
                val descriptor = layer.descriptor
                val number = index + 1
                val archive = File(downloads, descriptor.digest.removePrefix("sha256:") + ".layer")
                emit("Downloading", 5 + (downloadedBefore * 65 / compressedBytes).toInt(),
                    "Starting Debian layer $number of ${layers.size}")
                downloadBlob(descriptor, token, archive) { layerBytesReceived ->
                    val totalReceived = (downloadedBefore + layerBytesReceived).coerceAtMost(compressedBytes)
                    val percent = 5 + (totalReceived * 65 / compressedBytes).toInt()
                    emit(
                        "Downloading",
                        percent,
                        "Layer $number of ${layers.size} · ${formatBytes(totalReceived)} / ${formatBytes(compressedBytes)}"
                    )
                }
                downloadedBefore += descriptor.size
                val extractionPercent = 72 + (index * 15 / layers.size)
                emit("Extracting", extractionPercent, "Applying Debian layer $number of ${layers.size}")
                extractLayer(archive, descriptor.mediaType, staging) { entry ->
                    emit("Extracting", extractionPercent, entry)
                }
                archive.delete()
            }

            coroutineContext.ensureActive()
            validateRootfs(staging)
            emit("Finalizing", 94, "Validating Debian filesystem")

            val version = File(staging, "etc/debian_version").readText().trim()
            File(staging, ".baseplate-image.json").writeText(
                JSONObject()
                    .put("image", "docker.io/$repository:$reference")
                    .put("manifestDigest", imageManifestDigest)
                    .put("architecture", "arm64")
                    .put("os", "linux")
                    .put("debianVersion", version)
                    .put("installedAtEpochMs", System.currentTimeMillis())
                    .toString(2)
            )

            replaceRootfsTransactionally()
            val installedBytes = directorySize(rootfs)
            emit("Complete", 100, "Debian $version is installed")
            Result("docker.io/$repository:$reference", imageManifestDigest, installedBytes)
        } catch (error: Throwable) {
            deleteTree(staging)
            throw error
        }
    }

    private fun ensureDirectories() {
        listOf(runtimeRoot, downloads).forEach {
            if (!it.exists() && !it.mkdirs()) {
                throw IllegalStateException("Could not prepare BaseplateOS storage")
            }
        }
    }

    private fun checkStorageSpace(compressedBytes: Long = 0L) {
        val available = StatFs(runtimeRoot.absolutePath).availableBytes
        val estimate = maxOf(300L * MIB, compressedBytes * 3L)
        require(available >= estimate) {
            "Not enough free storage. BaseplateOS needs about ${estimate / MIB} MB free; ${available / MIB} MB is available."
        }
    }

    private fun fetchRegistryToken(): String {
        val url = URL("https://auth.docker.io/token?service=registry.docker.io&scope=repository:$repository:pull")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            require(code in 200..299) { "Docker registry authentication failed (HTTP $code)" }
            val body = stream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_AUTH_BYTES) {
                        "Registry token response is unexpectedly large"
                    }
                    output.write(buffer, 0, count)
                }
                String(output.toByteArray(), Charsets.UTF_8)
            }
            return JSONObject(body).optString("token").ifBlank {
                JSONObject(body).optString("access_token")
            }.also { require(it.isNotBlank()) { "Registry did not provide a pull token" } }
        } finally {
            connection.disconnect()
        }
    }

    private data class RegistryResponse(val body: String, val digest: String)

    private fun registryJson(path: String, token: String, accept: String): RegistryResponse {
        val connection = (URL(registry + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", accept)
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Debian registry request failed (HTTP $code)" }
            val announcedLength = connection.contentLengthLong
            require(announcedLength < 0L || announcedLength <= MAX_JSON_BYTES) {
                "Registry metadata response is unexpectedly large"
            }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_JSON_BYTES) {
                        "Registry metadata response is unexpectedly large"
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val body = String(bytes, Charsets.UTF_8)
            val headerDigest = connection.getHeaderField("Docker-Content-Digest").orEmpty()
            val pathDigest = path.substringAfterLast('/').takeIf { it.startsWith("sha256:") }.orEmpty()
            val expectedDigest = pathDigest.ifBlank { headerDigest }
            if (expectedDigest.isNotBlank()) {
                val actualDigest = sha256(bytes)
                require(actualDigest == expectedDigest) { "Registry metadata checksum mismatch" }
            }
            return RegistryResponse(body, headerDigest)
        } finally {
            connection.disconnect()
        }
    }

    private fun selectArm64Manifest(manifests: JSONArray): JSONObject {
        for (index in 0 until manifests.length()) {
            val candidate = manifests.getJSONObject(index)
            val platform = candidate.optJSONObject("platform") ?: continue
            if (platform.optString("os") == "linux" &&
                platform.optString("architecture") == "arm64"
            ) {
                return candidate
            }
        }
        throw IllegalStateException("The selected Debian image has no linux/arm64 manifest")
    }

    private fun descriptor(json: JSONObject): Descriptor {
        val digest = json.getString("digest")
        require(digest.matches(Regex("sha256:[a-fA-F0-9]{64}"))) {
            "Unsupported or invalid OCI digest"
        }
        val size = json.getLong("size")
        require(size in 1..MAX_LAYER_BYTES) { "OCI layer size is outside the supported limit" }
        return Descriptor(digest.lowercase(Locale.ROOT), size, json.getString("mediaType"))
    }

    private suspend fun downloadBlob(
        descriptor: Descriptor,
        token: String,
        target: File,
        onBytesReceived: (Long) -> Unit
    ) {
        val url = URL("$registry/v2/$repository/blobs/${descriptor.digest}")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 45_000
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", userAgent)
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Debian layer download failed (HTTP $code)" }
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            var lastProgressReport = 0L
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        received += count
                        require(received <= descriptor.size) { "Layer exceeded its declared size" }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        if (received - lastProgressReport >= PROGRESS_UPDATE_BYTES ||
                            received == descriptor.size
                        ) {
                            onBytesReceived(received)
                            lastProgressReport = received
                        }
                    }
                }
            }
            require(received == descriptor.size) { "Layer download was incomplete" }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require("sha256:$actual" == descriptor.digest) { "Debian layer checksum mismatch" }
        } catch (error: Throwable) {
            target.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun extractLayer(
        archive: File,
        mediaType: String,
        destination: File,
        onEntryProgress: (String) -> Unit
    ) {
        val input: InputStream = BufferedInputStream(FileInputStream(archive))
        val tarInput = when {
            mediaType.contains("gzip") || mediaType.endsWith("+gzip") -> {
                TarArchiveInputStream(GZIPInputStream(input))
            }
            mediaType.contains(".tar") -> TarArchiveInputStream(input)
            else -> {
                input.close()
                throw IllegalStateException("Unsupported Debian layer compression: $mediaType")
            }
        }

        tarInput.use { tar ->
            val pendingHardLinks = ArrayList<Triple<File, File, Int>>()
            var processedEntries = 0
            var lastProgressAt = System.currentTimeMillis()

            fun reportProgress(force: Boolean = false) {
                val now = System.currentTimeMillis()
                if (force || processedEntries == 1 || processedEntries % 24 == 0 ||
                    now - lastProgressAt >= 750L
                ) {
                    onEntryProgress("Applying Debian files · ${processedEntries} entries")
                    lastProgressAt = now
                }
            }

            while (true) {
                coroutineContext.ensureActive()
                val entry = tar.nextTarEntry ?: break
                val name = entry.name.removePrefix("./").trimStart('/')
                if (name.isBlank()) continue

                val relative = Paths.get(name).normalize()
                require(!relative.isAbsolute && !relative.startsWith("..")) {
                    "Rejected unsafe path in Debian archive"
                }

                val baseName = relative.fileName?.toString().orEmpty()
                val parentPath = relative.parent ?: Paths.get("")
                val parent = safePath(destination, parentPath.toString())
                val output = safePath(destination, relative.toString())

                processedEntries++
                reportProgress()

                if (baseName == ".wh..wh..opq") {
                    clearDirectory(parent)
                    continue
                }
                if (baseName.startsWith(".wh.")) {
                    val victimName = baseName.removePrefix(".wh.")
                    if (victimName.isNotBlank()) {
                        deleteTree(safePath(destination, parentPath.resolve(victimName).toString()))
                    }
                    continue
                }

                when {
                    entry.isDirectory -> {
                        if (output.exists() && !output.isDirectory) deleteTree(output)
                        if (!output.exists() && !output.mkdirs()) {
                            throw IllegalStateException("Could not create rootfs directory")
                        }
                    }
                    entry.isSymbolicLink -> {
                        ensureParent(output)
                        deleteTree(output)
                        val link = safeLinkTarget(destination, output, entry.linkName)
                        Files.createSymbolicLink(output.toPath(), link)
                    }
                    entry.isLink -> {
                        ensureParent(output)
                        deleteTree(output)
                        val linkPath = Paths.get(entry.linkName.removePrefix("./").trimStart('/')).normalize()
                        require(!linkPath.isAbsolute && !linkPath.startsWith("..")) {
                            "Rejected unsafe hard link in Debian archive"
                        }
                        val source = safePath(destination, linkPath.toString())
                        val mode = entry.mode and 0x1FF
                        if (source.isFile) {
                            // Android app filesystems do not consistently permit hard-link
                            // creation. Materializing the target bytes preserves the guest
                            // filesystem contents without requiring a host hard-link syscall.
                            copyHardLink(source, output, mode)
                        } else if (!source.exists() && !Files.isSymbolicLink(source.toPath())) {
                            // Some TAR writers place a hard-link entry before its target.
                            // Resolve those links after all regular entries have been unpacked.
                            pendingHardLinks += Triple(output, source, mode)
                        } else {
                            throw IllegalStateException("Debian archive contains an invalid hard-link target")
                        }
                    }
                    entry.isFile -> {
                        ensureParent(output)
                        deleteTree(output)
                        var copiedForEntry = 0L
                        var lastReportedBytes = 0L
                        val buffer = ByteArray(64 * 1024)
                        FileOutputStream(output).use { out ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val count = tar.read(buffer)
                                if (count < 0) break
                                out.write(buffer, 0, count)
                                copiedForEntry += count
                                if (copiedForEntry - lastReportedBytes >= 4L * MIB) {
                                    onEntryProgress(
                                        "Applying Debian files · ${formatBytes(copiedForEntry)} in current file"
                                    )
                                    lastReportedBytes = copiedForEntry
                                }
                            }
                        }
                        applyMode(output, entry.mode and 0x1FF)
                    }
                    else -> {
                        // Device nodes, sockets and FIFOs are not needed for a
                        // rootless userspace; never create host-side special files.
                        continue
                    }
                }
            }

            while (pendingHardLinks.isNotEmpty()) {
                coroutineContext.ensureActive()
                var resolvedThisPass = 0
                val iterator = pendingHardLinks.iterator()
                while (iterator.hasNext()) {
                    val (output, source, mode) = iterator.next()
                    if (source.isFile) {
                        copyHardLink(source, output, mode)
                        iterator.remove()
                        resolvedThisPass++
                    }
                }
                if (resolvedThisPass == 0) {
                    throw IllegalStateException(
                        "Debian archive contains an unresolved hard-link target"
                    )
                }
            }

            onEntryProgress("Applied ${processedEntries} Debian archive entries")
        }
    }

    private suspend fun copyHardLink(source: File, output: File, mode: Int) {
        require(source.isFile) { "Debian hard-link target is not a regular file" }
        ensureParent(output)
        deleteTree(output)
        FileInputStream(source).use { input ->
            FileOutputStream(output).use { destination ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    destination.write(buffer, 0, count)
                }
            }
        }
        applyMode(output, mode)
    }

    private fun safePath(root: File, relative: String): File {
        val rootPath = root.toPath().toRealPath()
        val normalized = Paths.get(relative.ifBlank { "." }).normalize()
        require(!normalized.isAbsolute && !normalized.startsWith("..")) { "Unsafe rootfs path" }
        val target = rootPath.resolve(normalized).normalize()
        require(target.startsWith(rootPath)) { "Rootfs path escaped its destination" }

        var cursor: Path? = target.parent
        while (cursor != null && cursor.startsWith(rootPath)) {
            if (Files.exists(cursor)) {
                val real = cursor.toRealPath()
                require(real.startsWith(rootPath)) { "Rootfs symlink escaped its destination" }
            }
            cursor = cursor.parent
        }
        return target.toFile()
    }

    private fun safeLinkTarget(root: File, link: File, rawTarget: String): Path {
        require(rawTarget.isNotBlank()) { "Empty symlink target in Debian archive" }
        val rootPath = root.toPath().toRealPath()
        val desired = if (rawTarget.startsWith("/")) {
            rootPath.resolve(rawTarget.removePrefix("/")).normalize()
        } else {
            link.parentFile.toPath().resolve(rawTarget).normalize()
        }
        require(desired.startsWith(rootPath)) { "Symlink escaped Debian rootfs" }
        var cursor: Path? = desired
        while (cursor != null && cursor.startsWith(rootPath)) {
            if (Files.exists(cursor)) {
                require(cursor.toRealPath().startsWith(rootPath)) {
                    "Symlink resolved outside Debian rootfs"
                }
            }
            cursor = cursor.parent
        }
        return link.parentFile.toPath().relativize(desired)
    }

    private fun ensureParent(file: File) {
        val parent = file.parentFile ?: throw IllegalStateException("Invalid rootfs file path")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("Could not create rootfs parent directory")
        }
    }

    private fun applyMode(file: File, mode: Int) {
        try {
            Os.chmod(file.absolutePath, mode)
        } catch (_: Exception) {
            // Android filesystems may ignore some Unix mode bits. PRoot can
            // still operate with the app's effective permissions.
        }
    }

    private fun clearDirectory(directory: File) {
        if (!directory.exists()) return
        directory.listFiles()?.forEach(::deleteTree)
    }

    private fun validateRootfs(directory: File) {
        require(File(directory, "etc/debian_version").isFile) {
            "Downloaded image is not a valid Debian root filesystem"
        }
        require(File(directory, "bin/sh").isFile) {
            "Debian root filesystem is missing /bin/sh"
        }
        require(File(directory, "usr/bin/env").isFile) {
            "Debian root filesystem is missing /usr/bin/env"
        }
        require(File(directory, "usr/bin/apt-get").isFile) {
            "Debian root filesystem is missing APT"
        }
    }

    private fun replaceRootfsTransactionally() {
        deleteTree(previous)
        if (rootfs.exists() && !rootfs.renameTo(previous)) {
            throw IllegalStateException("Could not preserve the current Debian installation")
        }
        if (!staging.renameTo(rootfs)) {
            if (previous.exists()) previous.renameTo(rootfs)
            throw IllegalStateException("Could not activate the new Debian installation")
        }
        deleteTree(previous)
    }

    private fun deleteTree(file: File) {
        if (!file.exists() && !Files.isSymbolicLink(file.toPath())) return
        if (Files.isSymbolicLink(file.toPath()) || !file.isDirectory) {
            Files.deleteIfExists(file.toPath())
            return
        }
        file.listFiles()?.forEach(::deleteTree)
        Files.deleteIfExists(file.toPath())
    }

    private fun directorySize(directory: File): Long {
        if (!directory.exists()) return 0L
        var total = 0L
        directory.walkTopDown().forEach { file ->
            if (file.isFile && !Files.isSymbolicLink(file.toPath())) total += file.length()
        }
        return total
    }

    private fun sha256(bytes: ByteArray): String {
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        return "sha256:$hex"
    }

    private fun formatBytes(bytes: Long): String {
        val mib = bytes / MIB
        return if (mib >= 1024L) {
            String.format(Locale.ROOT, "%.1f GB", mib / 1024.0)
        } else {
            "$mib MB"
        }
    }

    private fun emit(phase: String, percent: Int, detail: String) {
        onProgress(Progress(phase, percent.coerceIn(0, 100), detail))
    }

    private companion object {
        const val MIB = 1024L * 1024L
        const val PROGRESS_UPDATE_BYTES = 512L * 1024L
        const val MAX_LAYER_BYTES = 2L * 1024L * 1024L * 1024L
        const val MAX_JSON_BYTES = 8 * 1024 * 1024
        const val MAX_AUTH_BYTES = 128 * 1024
        const val INDEX_ACCEPT =
            "application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.docker.distribution.manifest.v2+json"
        const val MANIFEST_ACCEPT =
            "application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json"
        const val CONFIG_ACCEPT =
            "application/vnd.oci.image.config.v1+json, application/vnd.docker.container.image.v1+json"
    }
}
