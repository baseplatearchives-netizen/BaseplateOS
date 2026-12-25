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
import java.security.SecureRandom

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
    val packageOutput: String = "",
    val desktopInstalled: Boolean = false,
    val desktopInstalling: Boolean = false,
    val desktopInstallOutput: String = "",
    val desktopRunning: Boolean = false,
    val desktopGeneration: Int = 0,
    val desktopError: String? = null,
    val desktopPassword: String = ""
)

class BaseplateViewModel(application: Application) : AndroidViewModel(application) {
    private val runtimeManager = RuntimeManager(application)
    private val commandRunner = ProotCommandRunner(runtimeManager)
    private var interactiveSession: TerminalSession? = null
    private var terminalClient: BaseplateTerminalClient? = null
    private var restartAfterSessionExit = false
    private var desktopSession: TerminalSession? = null
    private var desktopClient: BaseplateTerminalClient? = null
    private var desktopStopRequested = false
    private val _state = MutableStateFlow(LauncherState())
    val state: StateFlow<LauncherState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_state.value.isPreparing || _state.value.isInstalling ||
            _state.value.packageBusy || _state.value.terminalBusy ||
            _state.value.desktopInstalling || commandRunner.hasActiveProcess()
        ) return
        viewModelScope.launch {
            _state.update { it.copy(isPreparing = true, error = null) }
            try {
                val status = withContext(Dispatchers.IO) { runtimeManager.prepareWorkspace() }
                val desktopInstalled = withContext(Dispatchers.IO) {
                    if (!status.debianInstalled || !status.prootAvailable) {
                        false
                    } else if (_state.value.desktopRunning) {
                        true
                    } else {
                        runCatching {
                            val result = commandRunner.execute(DESKTOP_CHECK_COMMAND, 30_000L)
                            result.exitCode == 0 && !result.timedOut && !result.cancelled
                        }.getOrDefault(false)
                    }
                }
                val memory = readMemory()
                _state.update {
                    it.copy(
                        runtime = status,
                        totalMemoryBytes = memory.first,
                        availableMemoryBytes = memory.second,
                        appStorageAvailableBytes = status.availableBytes,
                        desktopInstalled = desktopInstalled,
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
            _state.value.packageBusy || _state.value.terminalBusy ||
            _state.value.desktopInstalling || commandRunner.hasActiveProcess()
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


    /**
     * Install a real lightweight Linux desktop and its local display bridge.
     * All files stay inside Debian's app-private rootfs; no Android storage
     * permission or root access is required.
     */
    fun installDesktopEnvironment() {
        val current = _state.value
        if (current.desktopInstalling || current.desktopRunning || current.isInstalling ||
            current.isPreparing || current.packageBusy || current.terminalBusy ||
            current.runtime?.debianInstalled != true || current.runtime.prootAvailable != true ||
            commandRunner.hasActiveProcess()
        ) return

        viewModelScope.launch {
            _state.update {
                it.copy(
                    desktopInstalling = true,
                    desktopInstallOutput = "Preparing LXQt desktop packages...\n",
                    desktopError = null,
                    notice = null
                )
            }
            val liveOutput = StringBuilder("Preparing LXQt desktop packages...\n")
            try {
                val result = withContext(Dispatchers.IO) {
                    commandRunner.execute(
                        DESKTOP_INSTALL_COMMAND,
                        DESKTOP_INSTALL_TIMEOUT_MS
                    ) { chunk ->
                        val snapshot = synchronized(liveOutput) {
                            liveOutput.append(chunk)
                            if (liveOutput.length > MAX_DESKTOP_OUTPUT_CHARS) {
                                liveOutput.delete(0, liveOutput.length - MAX_DESKTOP_OUTPUT_CHARS)
                            }
                            liveOutput.toString()
                        }
                        _state.update { it.copy(desktopInstallOutput = snapshot) }
                    }
                }
                val success = result.exitCode == 0 && !result.timedOut && !result.cancelled
                _state.update {
                    it.copy(
                        desktopInstalled = success,
                        desktopError = when {
                            result.cancelled -> "Desktop package installation was cancelled."
                            result.timedOut -> "Desktop package installation timed out. Check the output and retry."
                            success -> null
                            else -> "APT could not finish installing the desktop. Check the output below."
                        },
                        notice = if (success) {
                            "LXQt desktop installed. You can now start Desktop."
                        } else null,
                        desktopInstallOutput = synchronized(liveOutput) {
                            liveOutput.toString().takeLast(MAX_DESKTOP_OUTPUT_CHARS) +
                                "\n\n" + when {
                                    result.cancelled -> "Installation cancelled."
                                    result.timedOut -> "Installation timed out."
                                    else -> "APT exit code: " + result.exitCode
                                }
                        }
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        desktopInstalled = false,
                        desktopError = error.message ?: "Could not install the LXQt desktop."
                    )
                }
            } finally {
                _state.update { it.copy(desktopInstalling = false) }
            }
        }
    }

    /** Start LXQt, TigerVNC and noVNC inside one stoppable PRoot PTY session. */
    fun startDesktop() {
        val current = _state.value
        if (current.desktopRunning) {
            _state.update { it.copy(desktopGeneration = it.desktopGeneration + 1) }
            return
        }
        if (current.desktopInstalled != true || current.runtime?.debianInstalled != true ||
            current.runtime.prootAvailable != true || current.desktopInstalling ||
            current.packageBusy || current.terminalBusy || current.isInstalling ||
            current.isPreparing || commandRunner.hasActiveProcess()
        ) {
            _state.update {
                it.copy(desktopError = "Install Debian and the LXQt desktop before starting the graphical session.")
            }
            return
        }

        try {
            val password = createDesktopPassword()
            val launchCommand = DESKTOP_SESSION_COMMAND.replace("__BASEPLATE_VNC_PASSWORD__", password)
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
                "/bin/sh", "-lc", launchCommand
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
                    if (desktopSession === finished) {
                        desktopSession = null
                        desktopClient = null
                        val wasRequestedStop = desktopStopRequested
                        desktopStopRequested = false
                        _state.update {
                            it.copy(
                                desktopRunning = false,
                                desktopError = if (wasRequestedStop || exitCode == 0) null else {
                                    "The Linux desktop session exited (code $exitCode). Check Debian packages and retry."
                                },
                                desktopPassword = "",
                                notice = "Linux desktop session stopped."
                            )
                        }
                    }
                },
                onTitleChanged = { }
            )
            val session = TerminalSession(
                proot.absolutePath,
                runtimeManager.runtimeDirectory.absolutePath,
                guestArguments,
                hostEnvironment,
                1_500,
                client
            )
            desktopClient = client
            desktopSession = session
            desktopStopRequested = false
            _state.update {
                it.copy(
                    desktopRunning = true,
                    desktopGeneration = it.desktopGeneration + 1,
                    desktopPassword = password,
                    desktopError = null,
                    notice = "Starting LXQt desktop and local display bridge..."
                )
            }
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    desktopRunning = false,
                    desktopError = error.message ?: "Could not start the Linux desktop."
                )
            }
        }
    }

    fun stopDesktop() {
        val session = desktopSession
        if (session == null) {
            _state.update { it.copy(desktopRunning = false, desktopPassword = "") }
            return
        }
        if (session.isRunning) {
            desktopStopRequested = true
            terminateInteractiveSession(session)
            _state.update { it.copy(notice = "Stopping LXQt and its display bridge...") }
        } else {
            desktopSession = null
            desktopClient = null
            _state.update { it.copy(desktopRunning = false, desktopPassword = "") }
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
            _state.value.desktopRunning || _state.value.desktopInstalling ||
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
        desktopSession?.let(::terminateInteractiveSession)
        interactiveSession = null
        terminalClient = null
        desktopSession = null
        desktopClient = null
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

    private fun createDesktopPassword(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val random = SecureRandom()
        return buildString(8) {
            repeat(8) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    private companion object {
        const val MAX_PACKAGE_OUTPUT_CHARS = 12 * 1024
        const val MAX_DESKTOP_OUTPUT_CHARS = 8 * 1024
        const val DESKTOP_INSTALL_TIMEOUT_MS = 1_200_000L

        const val DESKTOP_CHECK_COMMAND =
            "command -v startlxqt >/dev/null 2>&1 && command -v Xtigervnc >/dev/null 2>&1 && " +
            "command -v websockify >/dev/null 2>&1 && command -v dbus-run-session >/dev/null 2>&1 && " +
            "command -v tigervncpasswd >/dev/null 2>&1 && test -f /usr/share/novnc/vnc.html"

        const val DESKTOP_INSTALL_COMMAND =
            "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y " +
            "--no-install-recommends -o Dpkg::Use-Pty=0 " +
            "lxqt-core openbox dbus-daemon dbus-x11 tigervnc-standalone-server tigervnc-tools novnc websockify " +
            "qterminal fonts-dejavu-core"

        val DESKTOP_SESSION_COMMAND = """
set -eu
export DISPLAY=:1
export XDG_RUNTIME_DIR=/tmp/baseplate-xdg-runtime
mkdir -p "${'

if ! command -v Xtigervnc >/dev/null 2>&1; then
    echo "TigerVNC server binary (Xtigervnc) is missing."
    exit 127
fi
if ! command -v startlxqt >/dev/null 2>&1 || ! command -v websockify >/dev/null 2>&1 ||
   ! command -v tigervncpasswd >/dev/null 2>&1 || ! command -v dbus-run-session >/dev/null 2>&1; then
    echo "LXQt, TigerVNC authentication tools, or D-Bus are missing. Install the desktop packages first."
    exit 127
fi

Xtigervnc :1 -localhost yes -SecurityTypes VncAuth -rfbauth "${'
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE" -geometry 1280x720 -depth 16 -rfbport 5901 -dpi 96 -AlwaysShared >/tmp/baseplate-xvnc.log 2>&1 &
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}XDG_RUNTIME_DIR" /tmp/.X11-unix
chmod 700 "${'

if ! command -v Xtigervnc >/dev/null 2>&1; then
    echo "TigerVNC server binary (Xtigervnc) is missing."
    exit 127
fi
if ! command -v startlxqt >/dev/null 2>&1 || ! command -v websockify >/dev/null 2>&1; then
    echo "LXQt or websockify is missing. Install the desktop packages first."
    exit 127
fi

Xtigervnc :1 -localhost yes -SecurityTypes VncAuth -rfbauth "${'
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE" -geometry 1280x720 -depth 16 -rfbport 5901 -dpi 96 -AlwaysShared >/tmp/baseplate-xvnc.log 2>&1 &
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}XDG_RUNTIME_DIR"
rm -f /tmp/.X1-lock /tmp/.X11-unix/X1
VNC_PASSWORD_FILE=/tmp/baseplate-vnc.pass
printf '%s\n' '__BASEPLATE_VNC_PASSWORD__' | tigervncpasswd -f > "${'

if ! command -v Xtigervnc >/dev/null 2>&1; then
    echo "TigerVNC server binary (Xtigervnc) is missing."
    exit 127
fi
if ! command -v startlxqt >/dev/null 2>&1 || ! command -v websockify >/dev/null 2>&1; then
    echo "LXQt or websockify is missing. Install the desktop packages first."
    exit 127
fi

Xtigervnc :1 -localhost yes -SecurityTypes VncAuth -rfbauth "${'
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE" -geometry 1280x720 -depth 16 -rfbport 5901 -dpi 96 -AlwaysShared >/tmp/baseplate-xvnc.log 2>&1 &
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE"
chmod 600 "${'

if ! command -v Xtigervnc >/dev/null 2>&1; then
    echo "TigerVNC server binary (Xtigervnc) is missing."
    exit 127
fi
if ! command -v startlxqt >/dev/null 2>&1 || ! command -v websockify >/dev/null 2>&1; then
    echo "LXQt or websockify is missing. Install the desktop packages first."
    exit 127
fi

Xtigervnc :1 -localhost yes -SecurityTypes VncAuth -rfbauth "${'
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE" -geometry 1280x720 -depth 16 -rfbport 5901 -dpi 96 -AlwaysShared >/tmp/baseplate-xvnc.log 2>&1 &
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE"

if ! command -v Xtigervnc >/dev/null 2>&1; then
    echo "TigerVNC server binary (Xtigervnc) is missing."
    exit 127
fi
if ! command -v startlxqt >/dev/null 2>&1 || ! command -v websockify >/dev/null 2>&1; then
    echo "LXQt or websockify is missing. Install the desktop packages first."
    exit 127
fi

Xtigervnc :1 -localhost yes -SecurityTypes VncAuth -rfbauth "${'
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
}VNC_PASSWORD_FILE" -geometry 1280x720 -depth 16 -rfbport 5901 -dpi 96 -AlwaysShared >/tmp/baseplate-xvnc.log 2>&1 &
XVNC_PID=${'$'}!
LXQT_PID=
cleanup() {
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true
    wait "${'$'}LXQT_PID" 2>/dev/null || true
    wait "${'$'}XVNC_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

attempt=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}XVNC_PID" 2>/dev/null; then
        cat /tmp/baseplate-xvnc.log
        exit 1
    fi
    if [ -S /tmp/.X11-unix/X1 ]; then break; fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ ! -S /tmp/.X11-unix/X1 ]; then
    echo "TigerVNC did not create the X11 display socket."
    cat /tmp/baseplate-xvnc.log
    exit 1
fi

dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
sleep 1
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
""".trimIndent()
    }

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
