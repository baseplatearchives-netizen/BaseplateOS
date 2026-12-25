package com.baseplateos.mobile.runtime

/**
 * APT facade for the Debian userspace. Package identifiers are validated
 * before they become shell arguments. Output can be streamed for live UI
 * progress without exposing an interactive host shell.
 */
class DebianPackageManager(private val runner: ProotCommandRunner) {
    fun updateIndex(onOutput: ((String) -> Unit)? = null): ProotCommandRunner.Result =
        runner.execute(
            "apt-get -o Acquire::Retries=3 -o Acquire::http::No-Cache=true " +
                "-o Acquire::https::No-Cache=true update",
            PACKAGE_TIMEOUT_MS,
            onOutput
        )

    fun search(
        query: String,
        onOutput: ((String) -> Unit)? = null
    ): ProotCommandRunner.Result {
        val normalized = query.trim()
        require(normalized.isNotEmpty()) { "Enter a package name to search." }
        require(normalized.length <= 80) { "Search text is too long." }
        require(normalized.matches(Regex("[A-Za-z0-9 ._+-]+"))) {
            "Use letters, numbers, spaces, dots, underscores, plus signs or hyphens."
        }
        val quoted = "'" + normalized.replace("'", "'\\''") + "'"
        return runner.execute(
            "apt-cache search --names-only -- $quoted | head -n 80",
            SEARCH_TIMEOUT_MS,
            onOutput
        )
    }

    fun listInstalledPackages(
        onOutput: ((String) -> Unit)? = null
    ): ProotCommandRunner.Result = runner.execute(
        "dpkg-query -W -f='\${Package} - \${Version}\\n' 2>/dev/null | head -n 200",
        SEARCH_TIMEOUT_MS,
        onOutput
    )

    fun install(
        packageName: String,
        onOutput: ((String) -> Unit)? = null
    ): ProotCommandRunner.Result {
        val name = validatePackageName(packageName)
        return runner.execute(
            "apt-get install -y --no-install-recommends -- $name",
            PACKAGE_TIMEOUT_MS,
            onOutput
        )
    }

    fun remove(
        packageName: String,
        onOutput: ((String) -> Unit)? = null
    ): ProotCommandRunner.Result {
        val name = validatePackageName(packageName)
        return runner.execute(
            "apt-get remove -y -- $name",
            PACKAGE_TIMEOUT_MS,
            onOutput
        )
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
