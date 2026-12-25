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
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.security.SecureRandom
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
    val packageOutput: String = "",
    val desktopInstalled: Boolean = false,
    val desktopInstalling: Boolean = false,
    val desktopInstallOutput: String = "",
    val desktopRunning: Boolean = false,
    val desktopReady: Boolean = false,
    val desktopPassword: String? = null,
    val desktopGeneration: Int = 0,
    val desktopError: String? = null
)

class BaseplateViewModel(application: Application) : AndroidViewModel(application) {
    private val runtimeManager = RuntimeManager(application)
    private val commandRunner = ProotCommandRunner(runtimeManager)
    private var interactiveSession: TerminalSession? = null
    private var terminalClient: BaseplateTerminalClient? = null
    private var restartAfterSessionExit = false
    private var debianInstallJob: Job? = null
    private var desktopSession: TerminalSession? = null
    private var desktopClient: BaseplateTerminalClient? = null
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
            _state.value.desktopInstalling || _state.value.desktopRunning ||
            commandRunner.hasActiveProcess()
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

    fun installDebian(installDesktopAfter: Boolean = false) {
        if (debianInstallJob?.isActive == true ||
            _state.value.isInstalling || _state.value.isPreparing ||
            _state.value.packageBusy || _state.value.terminalBusy ||
            _state.value.desktopInstalling || _state.value.desktopRunning ||
            commandRunner.hasActiveProcess()
        ) return
        val job = viewModelScope.launch {
            var installedSuccessfully = false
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
                installedSuccessfully = true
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
                val status = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { runtimeManager.status() }.getOrNull()
                }
                _state.update {
                    it.copy(
                        runtime = status ?: it.runtime,
                        appStorageAvailableBytes = status?.availableBytes ?: it.appStorageAvailableBytes,
                        isInstalling = false
                    )
                }
                debianInstallJob = null
            }

            if (installedSuccessfully && installDesktopAfter) {
                if (_state.value.runtime?.prootAvailable == true) {
                    installDesktopEnvironment()
                } else {
                    _state.update {
                        it.copy(
                            desktopError = "Debian was installed, but the native PRoot runtime is not ready. Refresh System and try installing Desktop again."
                        )
                    }
                }
            }
        }
        debianInstallJob = job
    }

    fun getOrCreateInteractiveTerminal(): TerminalSession? {
        val currentState = _state.value
        if (currentState.runtime?.debianInstalled != true ||
            currentState.runtime.prootAvailable != true
        ) return null
        if (currentState.isPreparing || currentState.isInstalling || currentState.packageBusy ||
            currentState.desktopInstalling || currentState.desktopRunning ||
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

    fun attachDesktopTerminalView(view: TerminalView) {
        val session = desktopSession ?: return
        val client = desktopClient ?: return
        client.attachView(view)
        view.setTextSize(12)
        view.setTypeface(android.graphics.Typeface.MONOSPACE)
        view.attachSession(session)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.requestFocus()
    }

    fun detachDesktopTerminalView(view: TerminalView) {
        desktopClient?.detachView(view)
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
    private fun terminateInteractiveSession(
        session: TerminalSession,
        graceful: Boolean = true
    ) {
        val pid = session.pid
        if (pid <= 1) {
            session.finishIfRunning()
            return
        }

        if (!graceful) {
            runCatching { Os.kill(-pid, OsConstants.SIGKILL) }
            session.finishIfRunning()
            return
        }

        val groupSignalled = runCatching {
            Os.kill(-pid, OsConstants.SIGTERM)
            true
        }.getOrDefault(false)

        if (!groupSignalled) {
            session.finishIfRunning()
            return
        }

        viewModelScope.launch {
            delay(2_500L)
            if (session.isRunning) {
                runCatching { Os.kill(-pid, OsConstants.SIGKILL) }
                session.finishIfRunning()
            }
        }
    }

    fun restartInteractiveTerminal() {
        if (_state.value.desktopRunning || _state.value.desktopInstalling) return
        val session = interactiveSession
        if (session != null) {
            restartAfterSessionExit = true
            terminateInteractiveSession(session)
            _state.update { it.copy(notice = "Stopping the previous shell before restart...") }
            return
        }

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
                val aptInstallSucceeded =
                    result.exitCode == 0 && !result.timedOut && !result.cancelled
                val validationResult = if (aptInstallSucceeded) {
                    withContext(Dispatchers.IO) {
                        commandRunner.execute(DESKTOP_CHECK_COMMAND, 30_000L)
                    }
                } else null
                val success = aptInstallSucceeded &&
                    validationResult != null &&
                    validationResult.exitCode == 0 &&
                    !validationResult.timedOut &&
                    !validationResult.cancelled
                val validationOutput = validationResult?.output.orEmpty()
                val aptOutput = synchronized(liveOutput) { liveOutput.toString() }
                val expiredRepositoryMetadata =
                    aptOutput.contains("Release file", ignoreCase = true) &&
                        (aptOutput.contains("expired", ignoreCase = true) ||
                            aptOutput.contains("invalid since", ignoreCase = true))
                val failureMessage = when {
                    result.cancelled -> "Desktop package installation was cancelled."
                    result.timedOut -> "Desktop package installation timed out. Check the output and retry."
                    aptInstallSucceeded && !success ->
                        "APT finished, but the desktop package validation check failed. Review the installed commands and retry."
                    success -> null
                    expiredRepositoryMetadata ->
                        "Debian's signed repository metadata is still expired. BaseplateOS refreshed the local APT cache and retried without disabling expiry or signature checks. Check Android Settings > Date & time > Set time automatically, then retry. If the clock is already correct, the Debian mirror may need to refresh."
                    else -> "APT could not finish installing the desktop. Check the output below."
                }
                _state.update {
                    it.copy(
                        desktopInstalled = success,
                        desktopError = failureMessage,
                        notice = if (success) {
                            "LXQt desktop installed. You can now start Desktop."
                        } else null,
                        desktopInstallOutput = synchronized(liveOutput) {
                            (
                                liveOutput.toString() +
                                    if (aptInstallSucceeded && !success && validationOutput.isNotBlank()) {
                                        "\n\nDesktop validation:\n" + validationOutput
                                    } else ""
                                ).takeLast(MAX_DESKTOP_OUTPUT_CHARS) +
                                "\n\n" + when {
                                    result.cancelled -> "Installation cancelled."
                                    result.timedOut -> "Installation timed out."
                                    aptInstallSucceeded && !success -> "Desktop package validation failed."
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

    private fun generateDesktopVncPassword(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val random = SecureRandom()
        return buildString(8) {
            repeat(8) { append(alphabet[random.nextInt(alphabet.length)]) }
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
            val vncPassword = generateDesktopVncPassword()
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
                "BASEPLATE_VNC_PASSWORD=$vncPassword",
                "/bin/sh", "-lc", DESKTOP_SESSION_COMMAND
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
                        _state.update {
                            it.copy(
                                desktopRunning = false,
                                desktopReady = false,
                                desktopPassword = null,
                                desktopError = if (exitCode == 0) null else {
                                    "The Linux desktop session exited (code $exitCode). Check Debian packages and retry."
                                },
                                notice = "Linux desktop session stopped."
                            )
                        }
                    }
                },
                onTitleChanged = { changed ->
                    if (desktopSession === changed && changed.title == "BASEPLATE_DESKTOP_READY") {
                        _state.update { current ->
                            if (current.desktopRunning) {
                                current.copy(
                                    desktopReady = true,
                                    notice = "LXQt is running. Connect to the local desktop below."
                                )
                            } else current
                        }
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
            desktopClient = client
            desktopSession = session
            _state.update {
                it.copy(
                    desktopRunning = true,
                    desktopReady = false,
                    desktopPassword = vncPassword,
                    desktopGeneration = it.desktopGeneration + 1,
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
            _state.update {
                it.copy(
                    desktopRunning = false,
                    desktopReady = false,
                    desktopPassword = null
                )
            }
            return
        }
        terminateInteractiveSession(session)
        _state.update {
            it.copy(
                desktopReady = false,
                desktopPassword = null,
                notice = "Stopping LXQt and its display bridge..."
            )
        }

        viewModelScope.launch {
            delay(3_200L)
            if (desktopSession === session) {
                desktopSession = null
                desktopClient = null
                terminateInteractiveSession(session, graceful = false)
                _state.update {
                    it.copy(
                        desktopRunning = false,
                        desktopReady = false,
                        desktopPassword = null,
                        notice = "Linux desktop session stopped."
                    )
                }
            }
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
        val installJob = debianInstallJob
        val debianInstallWasActive = installJob?.isActive == true
        if (debianInstallWasActive) {
            installJob?.cancel(CancellationException("Debian installation cancelled by user."))
        }

        val commandCancelled = commandRunner.cancelActive()
        val session = interactiveSession
        val terminalWasActive = _state.value.terminalBusy && session != null
        if (terminalWasActive) {
            session?.let(::terminateInteractiveSession)
        }

        val accepted = debianInstallWasActive || commandCancelled || terminalWasActive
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
        interactiveSession?.let { terminateInteractiveSession(it, graceful = false) }
        desktopSession?.let { terminateInteractiveSession(it, graceful = false) }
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

    private companion object {
        const val MAX_PACKAGE_OUTPUT_CHARS = 12 * 1024
        const val MAX_DESKTOP_OUTPUT_CHARS = 8 * 1024
        const val DESKTOP_INSTALL_TIMEOUT_MS = 1_200_000L

        const val DESKTOP_CHECK_COMMAND =
            "set -eu; " +
            "for command_name in startlxqt lxqt-panel openbox xsetroot pcmanfm-qt qterminal Xtigervnc websockify dbus-run-session tigervncpasswd; do " +
            "if ! command -v \"\$command_name\" >/dev/null 2>&1; then " +
            "echo \"Missing required desktop command: \$command_name\"; exit 1; fi; done; " +
            "test -f /usr/share/novnc/vnc.html || { echo \"Missing noVNC client: /usr/share/novnc/vnc.html\"; exit 1; }; " +
            "echo \"All required Linux desktop components are installed.\""

        const val DESKTOP_INSTALL_COMMAND =
            "set -eu; " +
            "echo 'Android host UTC clock:'; date -u -R; " +
            "rm -rf /var/lib/apt/lists/*; mkdir -p /var/lib/apt/lists/partial; " +
            "apt-get -o Acquire::Retries=3 -o Acquire::http::No-Cache=true " +
            "-o Acquire::https::No-Cache=true update; " +
            "DEBIAN_FRONTEND=noninteractive apt-get install -y " +
            "--no-install-recommends -o Dpkg::Use-Pty=0 " +
            "lxqt-core openbox pcmanfm-qt dbus-daemon dbus-x11 " +
            "tigervnc-standalone-server tigervnc-tools novnc websockify " +
            "qterminal xterm x11-xserver-utils fonts-dejavu-core && apt-get clean"

        val DESKTOP_SESSION_COMMAND = """
set -eu
umask 077
export DISPLAY=:1
export XDG_CURRENT_DESKTOP=LXQt
export XDG_SESSION_DESKTOP=lxqt
export XDG_SESSION_TYPE=x11
export DESKTOP_SESSION=LXQt
export QT_QPA_PLATFORM=xcb
export GDK_BACKEND=x11
printf "\n[BaseplateOS] Starting Linux graphical machine...\n"
printf "[1/4] Preparing X11 runtime...\n"
export XDG_RUNTIME_DIR=/tmp/baseplate-xdg-runtime
rm -f /tmp/baseplate-vnc.passwd
mkdir -p "${'$'}XDG_RUNTIME_DIR" /tmp/.X11-unix
chmod 700 "${'$'}XDG_RUNTIME_DIR"
rm -f /tmp/.X1-lock /tmp/.X11-unix/X1

PASSWORD_FILE=/tmp/baseplate-vnc.passwd
XVNC_PID=
LXQT_PID=
WEBSOCKIFY_PID=
cleanup() {
    if [ -n "${'$'}WEBSOCKIFY_PID" ]; then kill -TERM "${'$'}WEBSOCKIFY_PID" 2>/dev/null || true; fi
    if [ -n "${'$'}LXQT_PID" ]; then kill -TERM "${'$'}LXQT_PID" 2>/dev/null || true; fi
    if [ -n "${'$'}XVNC_PID" ]; then kill -TERM "${'$'}XVNC_PID" 2>/dev/null || true; fi
    if [ -n "${'$'}WEBSOCKIFY_PID" ]; then wait "${'$'}WEBSOCKIFY_PID" 2>/dev/null || true; fi
    if [ -n "${'$'}LXQT_PID" ]; then wait "${'$'}LXQT_PID" 2>/dev/null || true; fi
    if [ -n "${'$'}XVNC_PID" ]; then wait "${'$'}XVNC_PID" 2>/dev/null || true; fi
    rm -f "${'$'}PASSWORD_FILE"
}
trap cleanup EXIT INT TERM

if [ -z "${'$'}BASEPLATE_VNC_PASSWORD" ]; then
    echo "A temporary VNC password was not provided."
    exit 2
fi
printf '%s\n' "${'$'}BASEPLATE_VNC_PASSWORD" | tigervncpasswd -f > "${'$'}PASSWORD_FILE"
unset BASEPLATE_VNC_PASSWORD
chmod 600 "${'$'}PASSWORD_FILE"

if ! command -v Xtigervnc >/dev/null 2>&1; then
    echo "TigerVNC server binary (Xtigervnc) is missing."
    exit 127
fi
if ! command -v startlxqt >/dev/null 2>&1 || ! command -v websockify >/dev/null 2>&1; then
    echo "LXQt or websockify is missing. Install the desktop packages first."
    exit 127
fi

printf "[2/4] Starting virtual X11 display...\n"
Xtigervnc :1 -localhost yes -SecurityTypes VncAuth -rfbauth "${'$'}PASSWORD_FILE" -geometry 1280x720 -depth 16 -rfbport 5901 -dpi 96 -AlwaysShared >/tmp/baseplate-xvnc.log 2>&1 &
XVNC_PID=${'$'}!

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

printf "[3/4] Starting LXQt desktop, window manager and panel...\n"
dbus-run-session -- startlxqt >/tmp/baseplate-lxqt.log 2>&1 &
LXQT_PID=${'$'}!
attempt=0
LXQT_READY=0
while [ "${'$'}attempt" -lt 80 ]; do
    if ! kill -0 "${'$'}LXQT_PID" 2>/dev/null; then
        echo "LXQt session exited during startup."
        cat /tmp/baseplate-lxqt.log
        exit 1
    fi
    if pgrep -x lxqt-panel >/dev/null 2>&1 && pgrep -x openbox >/dev/null 2>&1; then
        LXQT_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}LXQT_READY" -ne 1 ]; then
    echo "LXQt did not start its panel and Openbox window manager."
    echo "Processes currently running:"
    ps -ef | grep -E 'lxqt|openbox|Xvnc' | grep -v grep || true
    cat /tmp/baseplate-lxqt.log
    exit 1
fi
xsetroot -cursor_name left_ptr
printf "[4/4] Starting local noVNC display bridge...\n"
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 >/tmp/baseplate-websockify.log 2>&1 &
WEBSOCKIFY_PID=${'$'}!
attempt=0
WEB_READY=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; then
        echo "The noVNC web server failed to start."
        cat /tmp/baseplate-websockify.log
        exit 1
    fi
    if /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/5901" 2>/dev/null &&
       /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/6080" 2>/dev/null; then
        WEB_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}WEB_READY" -ne 1 ]; then
    echo "The VNC and noVNC ports did not become ready."
    cat /tmp/baseplate-xvnc.log
    cat /tmp/baseplate-websockify.log
    exit 1
fi

printf '\033]0;BASEPLATE_DESKTOP_READY\007'
# Keep the session alive only while every core desktop process is alive.
# If LXQt, VNC, or websockify exits, terminate the session instead of
# leaving the Android UI connected to a blank or frozen display.
while kill -0 "${'$'}XVNC_PID" 2>/dev/null &&
      kill -0 "${'$'}LXQT_PID" 2>/dev/null &&
      kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; do
    sleep 1
done
echo "A required graphical desktop process exited. Recent service logs:"
cat /tmp/baseplate-xvnc.log 2>/dev/null || true
cat /tmp/baseplate-lxqt.log 2>/dev/null || true
cat /tmp/baseplate-websockify.log 2>/dev/null || true
exit 1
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
}!
attempt=0
LXQT_READY=0
while [ "${'
printf "[4/4] Starting local noVNC display bridge...\n"
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 >/tmp/baseplate-websockify.log 2>&1 &
WEBSOCKIFY_PID=${'$'}!
attempt=0
WEB_READY=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; then
        echo "The noVNC web server failed to start."
        cat /tmp/baseplate-websockify.log
        exit 1
    fi
    if /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/5901" 2>/dev/null &&
       /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/6080" 2>/dev/null; then
        WEB_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}WEB_READY" -ne 1 ]; then
    echo "The VNC and noVNC ports did not become ready."
    cat /tmp/baseplate-xvnc.log
    cat /tmp/baseplate-websockify.log
    exit 1
fi

printf '\033]0;BASEPLATE_DESKTOP_READY\007'
# Keep the session alive only while every core desktop process is alive.
# If LXQt, VNC, or websockify exits, terminate the session instead of
# leaving the Android UI connected to a blank or frozen display.
while kill -0 "${'$'}XVNC_PID" 2>/dev/null &&
      kill -0 "${'$'}LXQT_PID" 2>/dev/null &&
      kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; do
    sleep 1
done
echo "A required graphical desktop process exited. Recent service logs:"
cat /tmp/baseplate-xvnc.log 2>/dev/null || true
cat /tmp/baseplate-lxqt.log 2>/dev/null || true
cat /tmp/baseplate-websockify.log 2>/dev/null || true
exit 1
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
}attempt" -lt 80 ]; do
    if ! kill -0 "${'
printf "[4/4] Starting local noVNC display bridge...\n"
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 >/tmp/baseplate-websockify.log 2>&1 &
WEBSOCKIFY_PID=${'$'}!
attempt=0
WEB_READY=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; then
        echo "The noVNC web server failed to start."
        cat /tmp/baseplate-websockify.log
        exit 1
    fi
    if /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/5901" 2>/dev/null &&
       /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/6080" 2>/dev/null; then
        WEB_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}WEB_READY" -ne 1 ]; then
    echo "The VNC and noVNC ports did not become ready."
    cat /tmp/baseplate-xvnc.log
    cat /tmp/baseplate-websockify.log
    exit 1
fi

printf '\033]0;BASEPLATE_DESKTOP_READY\007'
# Keep the session alive only while every core desktop process is alive.
# If LXQt, VNC, or websockify exits, terminate the session instead of
# leaving the Android UI connected to a blank or frozen display.
while kill -0 "${'$'}XVNC_PID" 2>/dev/null &&
      kill -0 "${'$'}LXQT_PID" 2>/dev/null &&
      kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; do
    sleep 1
done
echo "A required graphical desktop process exited. Recent service logs:"
cat /tmp/baseplate-xvnc.log 2>/dev/null || true
cat /tmp/baseplate-lxqt.log 2>/dev/null || true
cat /tmp/baseplate-websockify.log 2>/dev/null || true
exit 1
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
}LXQT_PID" 2>/dev/null; then
        echo "LXQt session exited during startup."
        cat /tmp/baseplate-lxqt.log
        exit 1
    fi
    if pgrep -x lxqt-panel >/dev/null 2>&1 && pgrep -x openbox >/dev/null 2>&1; then
        LXQT_READY=1
        break
    fi
    attempt=${'
printf "[4/4] Starting local noVNC display bridge...\n"
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 >/tmp/baseplate-websockify.log 2>&1 &
WEBSOCKIFY_PID=${'$'}!
attempt=0
WEB_READY=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; then
        echo "The noVNC web server failed to start."
        cat /tmp/baseplate-websockify.log
        exit 1
    fi
    if /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/5901" 2>/dev/null &&
       /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/6080" 2>/dev/null; then
        WEB_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}WEB_READY" -ne 1 ]; then
    echo "The VNC and noVNC ports did not become ready."
    cat /tmp/baseplate-xvnc.log
    cat /tmp/baseplate-websockify.log
    exit 1
fi

printf '\033]0;BASEPLATE_DESKTOP_READY\007'
# Keep the session alive only while every core desktop process is alive.
# If LXQt, VNC, or websockify exits, terminate the session instead of
# leaving the Android UI connected to a blank or frozen display.
while kill -0 "${'$'}XVNC_PID" 2>/dev/null &&
      kill -0 "${'$'}LXQT_PID" 2>/dev/null &&
      kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; do
    sleep 1
done
echo "A required graphical desktop process exited. Recent service logs:"
cat /tmp/baseplate-xvnc.log 2>/dev/null || true
cat /tmp/baseplate-lxqt.log 2>/dev/null || true
cat /tmp/baseplate-websockify.log 2>/dev/null || true
exit 1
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
}((attempt + 1))
    sleep 0.25
done
if [ "${'
printf "[4/4] Starting local noVNC display bridge...\n"
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 >/tmp/baseplate-websockify.log 2>&1 &
WEBSOCKIFY_PID=${'$'}!
attempt=0
WEB_READY=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; then
        echo "The noVNC web server failed to start."
        cat /tmp/baseplate-websockify.log
        exit 1
    fi
    if /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/5901" 2>/dev/null &&
       /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/6080" 2>/dev/null; then
        WEB_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}WEB_READY" -ne 1 ]; then
    echo "The VNC and noVNC ports did not become ready."
    cat /tmp/baseplate-xvnc.log
    cat /tmp/baseplate-websockify.log
    exit 1
fi

printf '\033]0;BASEPLATE_DESKTOP_READY\007'
# Keep the session alive only while every core desktop process is alive.
# If LXQt, VNC, or websockify exits, terminate the session instead of
# leaving the Android UI connected to a blank or frozen display.
while kill -0 "${'$'}XVNC_PID" 2>/dev/null &&
      kill -0 "${'$'}LXQT_PID" 2>/dev/null &&
      kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; do
    sleep 1
done
echo "A required graphical desktop process exited. Recent service logs:"
cat /tmp/baseplate-xvnc.log 2>/dev/null || true
cat /tmp/baseplate-lxqt.log 2>/dev/null || true
cat /tmp/baseplate-websockify.log 2>/dev/null || true
exit 1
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
}LXQT_READY" -ne 1 ]; then
    echo "LXQt did not start its panel and Openbox window manager."
    echo "Processes currently running:"
    ps -ef | grep -E 'lxqt|openbox|Xvnc' | grep -v grep || true
    cat /tmp/baseplate-lxqt.log
    exit 1
fi
# Set a visible X11 pointer cursor instead of leaving the default root cursor.
xsetroot -cursor_name left_ptr

printf "[4/4] Starting local noVNC display bridge...\n"
websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901 >/tmp/baseplate-websockify.log 2>&1 &
WEBSOCKIFY_PID=${'$'}!
attempt=0
WEB_READY=0
while [ "${'$'}attempt" -lt 40 ]; do
    if ! kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; then
        echo "The noVNC web server failed to start."
        cat /tmp/baseplate-websockify.log
        exit 1
    fi
    if /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/5901" 2>/dev/null &&
       /bin/bash -c "exec 3<>/dev/tcp/127.0.0.1/6080" 2>/dev/null; then
        WEB_READY=1
        break
    fi
    attempt=${'$'}((attempt + 1))
    sleep 0.25
done
if [ "${'$'}WEB_READY" -ne 1 ]; then
    echo "The VNC and noVNC ports did not become ready."
    cat /tmp/baseplate-xvnc.log
    cat /tmp/baseplate-websockify.log
    exit 1
fi

printf '\033]0;BASEPLATE_DESKTOP_READY\007'
# Keep the session alive only while every core desktop process is alive.
# If LXQt, VNC, or websockify exits, terminate the session instead of
# leaving the Android UI connected to a blank or frozen display.
while kill -0 "${'$'}XVNC_PID" 2>/dev/null &&
      kill -0 "${'$'}LXQT_PID" 2>/dev/null &&
      kill -0 "${'$'}WEBSOCKIFY_PID" 2>/dev/null; do
    sleep 1
done
echo "A required graphical desktop process exited. Recent service logs:"
cat /tmp/baseplate-xvnc.log 2>/dev/null || true
cat /tmp/baseplate-lxqt.log 2>/dev/null || true
cat /tmp/baseplate-websockify.log 2>/dev/null || true
exit 1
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
