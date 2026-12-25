package com.baseplateos.mobile

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.baseplateos.mobile.runtime.DebianPackageManager
import com.baseplateos.mobile.runtime.OciDebianInstaller
import com.baseplateos.mobile.runtime.ProotCommandRunner
import com.baseplateos.mobile.runtime.RuntimeManager
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PackageSearchItem(
    val name: String,
    val description: String
)

data class LauncherState(
    val runtime: RuntimeManager.Status? = null,
    val isPreparing: Boolean = false,
    val isInstalling: Boolean = false,
    val installProgress: Int = 0,
    val installPhase: String = "",
    val installDetail: String = "",
    val error: String? = null,
    val notice: String? = null,
    val totalMemoryBytes: Long = 0L,
    val availableMemoryBytes: Long = 0L,
    val appStorageAvailableBytes: Long = 0L,
    val terminalOutput: String = "BaseplateOS console\nLinux command execution requires the native PRoot runtime.",
    val terminalBusy: Boolean = false,
    val terminalExitCode: Int? = null,
    val terminalGeneration: Int = 0,
    val terminalTitle: String = "Debian shell",
    val packageBusy: Boolean = false,
    val packageItems: List<PackageSearchItem> = emptyList(),
    val installedPackageItems: List<PackageSearchItem> = emptyList(),
    val packageOutput: String = ""
)

class BaseplateViewModel(application: Application) : AndroidViewModel(application) {
    private val runtimeManager = RuntimeManager(application)
    private val commandRunner = ProotCommandRunner(runtimeManager)
    private var interactiveSession: TerminalSession? = null
    private var terminalClient: BaseplateTerminalClient? = null
    private var restartAfterSessionExit = false
    private val _state = MutableStateFlow(LauncherState())
    val state: StateFlow<LauncherState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_state.value.isPreparing || _state.value.isInstalling ||
            _state.value.packageBusy || _state.value.terminalBusy || commandRunner.hasActiveProcess()
        ) return
        viewModelScope.launch {
            _state.update { it.copy(isPreparing = true, error = null) }
            try {
                val status = withContext(Dispatchers.IO) { runtimeManager.prepareWorkspace() }
                val memory = readMemory()
                _state.update {
                    it.copy(
                        runtime = status,
                        totalMemoryBytes = memory.first,
                        availableMemoryBytes = memory.second,
                        appStorageAvailableBytes = status.availableBytes,
                        error = null
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(error = error.message ?: "Could not refresh BaseplateOS status.")
                }
            } finally {
                _state.update { it.copy(isPreparing = false) }
            }
        }
    }

    fun prepareWorkspace() {
        if (_state.value.isPreparing || _state.value.isInstalling ||
            _state.value.packageBusy || _state.value.terminalBusy || commandRunner.hasActiveProcess()
        ) return
        viewModelScope.launch {
            _state.update { it.copy(isPreparing = true, error = null, notice = null) }
            try {
                val status = withContext(Dispatchers.IO) { runtimeManager.prepareWorkspace() }
                _state.update {
                    it.copy(
                        runtime = status,
                        appStorageAvailableBytes = status.availableBytes,
                        notice = "BaseplateOS workspace prepared."
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { it.copy(error = error.message ?: "Could not prepare the workspace.") }
            } finally {
                _state.update { it.copy(isPreparing = false) }
            }
        }
    }

    private fun userFacingInstallError(error: Exception): String {
        val message = error.message.orEmpty()
        val runtimePath = runtimeManager.runtimeDirectory.absolutePath
        return when {
            message.contains(runtimePath) ||
                message.contains("rootfs.installing") ||
                message.contains(" -> ") -> {
                "Android storage could not unpack one of Debian's files. The temporary install was cleaned up; try again. Your existing installation was preserved."
            }
            message.isBlank() -> {
                "Debian installation failed. The temporary install was cleaned up; your existing installation was preserved."
            }
            else -> message.take(240)
        }
    }

    fun installDebian() {
        if (_state.value.isInstalling || _state.value.isPreparing ||
            _state.value.packageBusy || _state.value.terminalBusy || commandRunner.hasActiveProcess()
        ) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isInstalling = true,
                    installProgress = 0,
                    installPhase = "Starting",
                    installDetail = "Preparing a private Debian installation",
                    error = null,
                    notice = null
                )
            }
            try {
                withContext(Dispatchers.IO) { runtimeManager.prepareWorkspace() }
                val installer = OciDebianInstaller(runtimeManager.runtimeDirectory) { progress ->
                    _state.update {
                        it.copy(
                            installProgress = progress.percent,
                            installPhase = progress.phase,
                            installDetail = progress.detail
                        )
                    }
                }
                val result = installer.install()
                val status = withContext(Dispatchers.IO) { runtimeManager.status() }
                _state.update {
                    it.copy(
                        runtime = status,
                        appStorageAvailableBytes = status.availableBytes,
                        notice = "Debian " + (status.debianVersion ?: "stable") + " installed and verified.",
                        installProgress = 100,
                        installDetail = "Installed " + result.image
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(error = userFacingInstallError(error))
                }
            } finally {
                val status = withContext(Dispatchers.IO) { runtimeManager.status() }
                _state.update {
                    it.copy(
                        runtime = status,
                        appStorageAvailableBytes = status.availableBytes,
                        isInstalling = false
                    )
                }
            }
        }
    }

    fun getOrCreateInteractiveTerminal(): TerminalSession? {
        val currentState = _state.value
        if (currentState.runtime?.debianInstalled != true ||
            currentState.runtime.prootAvailable != true
        ) return null
        if (currentState.isPreparing || currentState.isInstalling || currentState.packageBusy ||
            (currentState.terminalBusy && interactiveSession == null) || commandRunner.hasActiveProcess()
        ) return null

        interactiveSession?.let { existing ->
            if (existing.isRunning || currentState.terminalBusy) return existing
        }

        val proot = runtimeManager.prootExecutable()
            ?: throw IllegalStateException("The Android PRoot executable is missing.")
        val loader = runtimeManager.prootLoader()
            ?: throw IllegalStateException("The PRoot loader is missing.")
        require(runtimeManager.tempDirectory.isDirectory || runtimeManager.tempDirectory.mkdirs()) {
            "Could not prepare the Linux temporary directory."
        }

        val guestArguments = arrayOf(
            proot.absolutePath,
            "--link2symlink",
            "-0",
            "-r", runtimeManager.rootfsDirectory.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-w", "/root",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "SHELL=/bin/sh",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "LANG=C.UTF-8",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "TMPDIR=/tmp",
            "/bin/sh", "-i"
        )
        val hostEnvironment = arrayOf(
            "ANDROID_ROOT=/system",
            "ANDROID_DATA=/data",
            "HOME=" + runtimeManager.runtimeDirectory.absolutePath,
            "TMPDIR=" + runtimeManager.tempDirectory.absolutePath,
            "PATH=/system/bin:/system/xbin",
            "LANG=C",
            "TERM=xterm-256color",
            "LD_LIBRARY_PATH=" + runtimeManager.nativeLibraryDirectory.absolutePath,
            "PROOT_LOADER=" + loader.absolutePath,
            "PROOT_TMP_DIR=" + runtimeManager.tempDirectory.absolutePath
        )

        val client = BaseplateTerminalClient(
            onSessionFinished = { finished, exitCode ->
                if (interactiveSession === finished) {
                    val shouldRestart = restartAfterSessionExit
                    if (shouldRestart) {
                        restartAfterSessionExit = false
                        interactiveSession = null
                        terminalClient = null
                    }
                    _state.update {
                        it.copy(
                            terminalBusy = false,
                            terminalExitCode = exitCode,
                            terminalGeneration = if (shouldRestart) it.terminalGeneration + 1 else it.terminalGeneration,
                            notice = if (shouldRestart) {
                                "Previous shell stopped. Starting a fresh Debian shell..."
                            } else {
                                "Debian shell closed (exit $exitCode)."
                            }
                        )
                    }
                }
            },
            onTitleChanged = { changed ->
                if (interactiveSession === changed) {
                    _state.update { it.copy(terminalTitle = changed.title ?: "Debian shell") }
                }
            }
        )
        val session = TerminalSession(
            proot.absolutePath,
            runtimeManager.runtimeDirectory.absolutePath,
            guestArguments,
            hostEnvironment,
            1_500,
            client
        )
        terminalClient = client
        interactiveSession = session
        _state.update {
            it.copy(
                terminalBusy = true,
                terminalExitCode = null,
                terminalTitle = "Debian shell",
                notice = "Interactive Debian PTY session created.",
                error = null
            )
        }
        return session
    }

    fun attachTerminalView(view: TerminalView, session: TerminalSession) {
        val client = terminalClient ?: return
        if (interactiveSession !== session) return
        client.attachView(view)
        view.setTextSize(12)
        view.setTypeface(android.graphics.Typeface.MONOSPACE)
        view.attachSession(session)
    }

    fun detachTerminalView(view: TerminalView) {
        terminalClient?.detachView(view)
    }

    fun setTerminalModifiers(control: Boolean, alt: Boolean) {
        terminalClient?.controlKeyDown = control
        terminalClient?.altKeyDown = alt
    }

    fun sendTerminalInput(text: String) {
        val session = interactiveSession?.takeIf { it.isRunning } ?: return
        val bytes = text.toByteArray(Charsets.UTF_8)
        session.write(bytes, 0, bytes.size)
    }

    /**
     * TerminalSession launches its PTY child in a new session (setsid). Signal
     * the whole process group first so foreground guest jobs are not left
     * behind when BaseplateOS closes the terminal. Fall back to the library's
     * own PID cleanup if the group is already gone or cannot be signalled.
     */
    private fun terminateInteractiveSession(session: TerminalSession) {
        val pid = session.pid
        val groupStopped = if (pid > 1) {
            runCatching {
                Os.kill(-pid, OsConstants.SIGKILL)
                true
            }.getOrDefault(false)
        } else false

        if (!groupStopped) session.finishIfRunning()
    }

    fun restartInteractiveTerminal() {
        val session = interactiveSession
        if (session?.isRunning == true) {
            restartAfterSessionExit = true
            terminateInteractiveSession(session)
            _state.update { it.copy(notice = "Stopping the previous shell before restart...") }
            return
        }

        interactiveSession = null
        terminalClient = null
        restartAfterSessionExit = false
        _state.update {
            it.copy(
                terminalBusy = false,
                terminalExitCode = null,
                terminalGeneration = it.terminalGeneration + 1,
                terminalTitle = "Debian shell",
                notice = null
            )
        }
    }

    fun searchPackages(query: String) {
        runPackageOperation("Searching Debian packages") { manager, onOutput ->
            manager.search(query, onOutput)
        }
    }

    fun updatePackageIndex() {
        runPackageOperation("Updating APT package index") { manager, onOutput ->
            manager.updateIndex(onOutput)
        }
    }

    fun loadInstalledPackages() {
        runPackageOperation("Loading installed packages") { manager, onOutput ->
            manager.listInstalledPackages(onOutput)
        }
    }

    fun installPackage(packageName: String) {
        runPackageOperation("Installing " + packageName, reloadInstalledPackages = true) { manager, onOutput ->
            manager.install(packageName, onOutput)
        }
    }

    fun removePackage(packageName: String) {
        runPackageOperation("Removing " + packageName, reloadInstalledPackages = true) { manager, onOutput ->
            manager.remove(packageName, onOutput)
        }
    }

    private fun runPackageOperation(
        label: String,
        reloadInstalledPackages: Boolean = false,
        operation: (DebianPackageManager, (String) -> Unit) -> ProotCommandRunner.Result
    ) {
        if (_state.value.packageBusy || _state.value.terminalBusy ||
            _state.value.isInstalling || _state.value.isPreparing || commandRunner.hasActiveProcess()
        ) return

        viewModelScope.launch {
            _state.update {
                it.copy(
                    packageBusy = true,
                    packageOutput = label + "...\n",
                    error = null,
                    notice = null
                )
            }
            val liveOutput = StringBuilder(label + "...\n")
            try {
                val (result, installedResult) = withContext(Dispatchers.IO) {
                    val manager = DebianPackageManager(commandRunner)
                    val commandResult = operation(manager) { chunk ->
                        val snapshot = synchronized(liveOutput) {
                            liveOutput.append(chunk)
                            if (liveOutput.length > MAX_PACKAGE_OUTPUT_CHARS) {
                                liveOutput.delete(0, liveOutput.length - MAX_PACKAGE_OUTPUT_CHARS)
                            }
                            liveOutput.toString()
                        }
                        _state.update { it.copy(packageOutput = snapshot) }
                    }
                    val refreshedInstalled = if (
                        reloadInstalledPackages &&
                        commandResult.exitCode == 0 &&
                        !commandResult.timedOut &&
                        !commandResult.cancelled
                    ) {
                        manager.listInstalledPackages()
                    } else null
                    commandResult to refreshedInstalled
                }

                fun parsePackageLines(output: String): List<PackageSearchItem> =
                    output.lineSequence().mapNotNull { line ->
                        val separator = line.indexOf(" - ")
                        if (separator <= 0) return@mapNotNull null
                        val name = line.substring(0, separator).trim()
                        if (!name.matches(Regex("[a-z0-9][a-z0-9+.-]*"))) return@mapNotNull null
                        PackageSearchItem(name, line.substring(separator + 3).trim())
                    }.distinctBy { it.name }.take(200).toList()

                val parsedItems = parsePackageLines(result.output)
                val finalText = synchronized(liveOutput) {
                    val status = when {
                        result.cancelled -> "Operation cancelled by user."
                        result.timedOut -> "Operation timed out."
                        else -> "Exit code: " + result.exitCode
                    }
                    liveOutput.append("\n").append(status)
                    if (installedResult != null && installedResult.exitCode != 0) {
                        liveOutput.append("\nInstalled package list could not be refreshed.")
                    }
                    liveOutput.toString().takeLast(MAX_PACKAGE_OUTPUT_CHARS)
                }
                _state.update {
                    it.copy(
                        packageItems = if (
                            label.startsWith("Searching") &&
                            result.exitCode == 0 &&
                            !result.cancelled &&
                            !result.timedOut
                        ) parsedItems else it.packageItems,
                        installedPackageItems = when {
                            label.startsWith("Loading installed") &&
                                result.exitCode == 0 &&
                                !result.cancelled &&
                                !result.timedOut -> parsedItems
                            installedResult != null && installedResult.exitCode == 0 ->
                                parsePackageLines(installedResult.output)
                            else -> it.installedPackageItems
                        },
                        packageOutput = finalText
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(packageOutput = "Error: " + (error.message ?: "Package operation failed."))
                }
            } finally {
                _state.update { it.copy(packageBusy = false) }
            }
        }
    }

    fun executeTerminalCommand(command: String) {
        if (_state.value.terminalBusy || _state.value.packageBusy ||
            _state.value.isPreparing || _state.value.isInstalling || commandRunner.hasActiveProcess()
        ) return
        viewModelScope.launch {
            _state.update { it.copy(terminalBusy = true, error = null, terminalExitCode = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    commandRunner.execute(command)
                }
                val suffix = when {
                    result.cancelled -> "\n[Command cancelled]"
                    result.timedOut -> "\n[Command timed out]"
                    else -> "\n[Exit code: " + result.exitCode + "]"
                }
                _state.update {
                    val combined = it.terminalOutput + "\n$ " + command + "\n" + result.output + suffix
                    it.copy(
                        terminalOutput = combined.takeLast(64 * 1024),
                        terminalExitCode = if (result.cancelled) null else result.exitCode
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(terminalOutput = (it.terminalOutput + "\n$ " + command + "\nError: " +
                        (error.message ?: "Command failed.")).takeLast(64 * 1024))
                }
            } finally {
                _state.update { it.copy(terminalBusy = false) }
            }
        }
    }

    fun cancelLinuxOperation() {
        val commandCancelled = commandRunner.cancelActive()
        val session = interactiveSession
        val terminalWasActive = _state.value.terminalBusy && session != null
        if (terminalWasActive) {
            if (session?.isRunning == true) {
                terminateInteractiveSession(session)
            } else {
                interactiveSession = null
                terminalClient = null
                _state.update { it.copy(terminalBusy = false, terminalExitCode = null) }
            }
        }
        val accepted = commandCancelled || terminalWasActive
        _state.update {
            it.copy(
                notice = if (accepted) {
                    "Stop requested for the active Linux operation."
                } else {
                    "There is no active Linux operation to stop."
                }
            )
        }
    }

    override fun onCleared() {
        commandRunner.cancelActive()
        interactiveSession?.let(::terminateInteractiveSession)
        interactiveSession = null
        terminalClient = null
        super.onCleared()
    }

    fun clearTerminal() {
        _state.update {
            it.copy(
                terminalOutput = "BaseplateOS console\nLinux command execution requires the native PRoot runtime.",
                terminalExitCode = null
            )
        }
    }

    private companion object {
        const val MAX_PACKAGE_OUTPUT_CHARS = 12 * 1024
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
