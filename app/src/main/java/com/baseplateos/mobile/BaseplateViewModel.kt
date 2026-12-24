package com.baseplateos.mobile

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.baseplateos.mobile.runtime.DebianPackageManager
import com.baseplateos.mobile.runtime.OciDebianInstaller
import com.baseplateos.mobile.runtime.ProotCommandRunner
import com.baseplateos.mobile.runtime.RuntimeManager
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
    val packageBusy: Boolean = false,
    val packageItems: List<PackageSearchItem> = emptyList(),
    val packageOutput: String = ""
)

class BaseplateViewModel(application: Application) : AndroidViewModel(application) {
    private val runtimeManager = RuntimeManager(application)
    private val commandRunner = ProotCommandRunner(runtimeManager)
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
                    it.copy(error = error.message ?: "Debian installation failed. The previous installation was kept.")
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

    fun searchPackages(query: String) {
        runPackageOperation("Searching Debian packages") { it.search(query) }
    }

    fun updatePackageIndex() {
        runPackageOperation("Updating APT package index") { it.updateIndex() }
    }

    fun installPackage(packageName: String) {
        runPackageOperation("Installing " + packageName) { it.install(packageName) }
    }

    fun removePackage(packageName: String) {
        runPackageOperation("Removing " + packageName) { it.remove(packageName) }
    }

    private fun runPackageOperation(
        label: String,
        operation: (DebianPackageManager) -> ProotCommandRunner.Result
    ) {
        if (_state.value.packageBusy || _state.value.terminalBusy ||
            _state.value.isInstalling || _state.value.isPreparing || commandRunner.hasActiveProcess()
        ) return
        viewModelScope.launch {
            _state.update { it.copy(packageBusy = true, packageOutput = label + "...", error = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    operation(DebianPackageManager(commandRunner))
                }
                val parsed = result.output.lineSequence().mapNotNull { line ->
                    val separator = line.indexOf(" - ")
                    if (separator <= 0) return@mapNotNull null
                    val name = line.substring(0, separator).trim()
                    if (!name.matches(Regex("[a-z0-9][a-z0-9+.-]*"))) return@mapNotNull null
                    PackageSearchItem(name, line.substring(separator + 3).trim())
                }.distinctBy { it.name }.take(80).toList()
                _state.update {
                    it.copy(
                        packageItems = if (label.startsWith("Searching") && !result.cancelled) parsed else it.packageItems,
                        packageOutput = when {
                            result.cancelled -> label + "\nOperation cancelled by user."
                            result.timedOut -> result.output + "\nOperation timed out."
                            else -> result.output + "\nExit code: " + result.exitCode
                        }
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
        val accepted = commandRunner.cancelActive()
        _state.update {
            it.copy(
                notice = if (accepted) {
                    "Cancellation requested for the active Linux process."
                } else {
                    "There is no active Linux process to stop."
                }
            )
        }
    }

    override fun onCleared() {
        commandRunner.cancelActive()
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

    private fun readMemory(): Pair<Long, Long> {
        val activityManager = getApplication<Application>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return info.totalMem to info.availMem
    }
}
