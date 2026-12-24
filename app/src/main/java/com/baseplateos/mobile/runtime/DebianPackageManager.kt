package com.baseplateos.mobile.runtime

/**
 * Small APT facade. All package names are validated before becoming shell
 * arguments, and every operation runs inside the Debian rootfs via PRoot.
 */
class DebianPackageManager(private val runner: ProotCommandRunner) {
    fun updateIndex(): ProotCommandRunner.Result =
        runner.execute("apt-get update", PACKAGE_TIMEOUT_MS)

    fun search(query: String): ProotCommandRunner.Result {
        val normalized = query.trim()
        require(normalized.isNotEmpty()) { "Enter a package name to search." }
        require(normalized.length <= 80) { "Search text is too long." }
        require(normalized.matches(Regex("[A-Za-z0-9 ._+-]+"))) {
            "Use letters, numbers, spaces, dots, underscores, plus signs or hyphens."
        }
        val quoted = "'" + normalized.replace("'", "'\\''") + "'"
        return runner.execute("apt-cache search --names-only -- $quoted | head -n 80", SEARCH_TIMEOUT_MS)
    }

    fun install(packageName: String): ProotCommandRunner.Result {
        val name = validatePackageName(packageName)
        return runner.execute(
            "apt-get install -y --no-install-recommends -- $name",
            PACKAGE_TIMEOUT_MS
        )
    }

    fun remove(packageName: String): ProotCommandRunner.Result {
        val name = validatePackageName(packageName)
        return runner.execute("apt-get remove -y -- $name", PACKAGE_TIMEOUT_MS)
    }

    private fun validatePackageName(value: String): String {
        val name = value.trim()
        require(name.length in 1..80 && name.matches(Regex("[a-z0-9][a-z0-9+.-]*"))) {
            "Invalid Debian package name."
        }
        return name
    }

    companion object {
        private const val SEARCH_TIMEOUT_MS = 30_000L
        private const val PACKAGE_TIMEOUT_MS = 300_000L
    }
}
