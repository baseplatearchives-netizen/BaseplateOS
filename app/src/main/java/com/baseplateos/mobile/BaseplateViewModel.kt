package com.baseplateos.mobile

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
    val terminalOutput: String = "BaseplateOS console\\nLinux command execution requires the native PRoot runtime.",
    val terminalBusy: Boolean = false,
    val terminalExitCode: Int? = null
)

class BaseplateViewModel(application: Application) : AndroidViewModel(application) {
    private val runtimeManager = RuntimeManager(application)
    private val _state = MutableStateFlow(LauncherState())
    val state: StateFlow<LauncherState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { runtimeManager.status() }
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
        }
    }

    fun prepareWorkspace() {
        if (_state.value.isPreparing || _state.value.isInstalling) return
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
            } catch (error: Exception) {
                _state.update { it.copy(error = error.message ?: "Could not prepare the workspace.") }
            } finally {
                _state.update { it.copy(isPreparing = false) }
            }
        }
    }

    fun installDebian() {
        if (_state.value.isInstalling || _state.value.isPreparing) return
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

    fun clearMessages() {
        _state.update { it.copy(error = null, notice = null) }
    }

    fun executeTerminalCommand(command: String) {
        if (_state.value.terminalBusy) return
        viewModelScope.launch {
            _state.update { it.copy(terminalBusy = true, error = null, terminalExitCode = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    ProotCommandRunner(runtimeManager).execute(command)
                }
                val suffix = if (result.timedOut) "\\n[Command timed out]" else "\\n[Exit code: " + result.exitCode + "]"
                _state.update {
                    val combined = it.terminalOutput + "\\n$ " + command + "\\n" + result.output + suffix
                    it.copy(
                        terminalOutput = combined.takeLast(64 * 1024),
                        terminalExitCode = result.exitCode
                    )
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(terminalOutput = (it.terminalOutput + "\\n$ " + command + "\\nError: " +
                        (error.message ?: "Command failed.")).takeLast(64 * 1024))
                }
            } finally {
                _state.update { it.copy(terminalBusy = false) }
            }
        }
    }

    fun clearTerminal() {
        _state.update {
            it.copy(
                terminalOutput = "BaseplateOS console\\nLinux command execution requires the native PRoot runtime.",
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
