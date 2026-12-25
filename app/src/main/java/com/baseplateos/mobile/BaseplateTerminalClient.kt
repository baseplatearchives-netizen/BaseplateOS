package com.baseplateos.mobile

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * Adapter between Termux's Apache-2.0 terminal components and the BaseplateOS
 * Compose shell. It does not import or depend on the Termux application.
 */
internal class BaseplateTerminalClient(
    private val onSessionFinished: (TerminalSession, Int) -> Unit,
    private val onTitleChanged: (TerminalSession) -> Unit
) : TerminalSessionClient, TerminalViewClient {

    @Volatile
    private var attachedView: TerminalView? = null

    @Volatile
    var controlKeyDown: Boolean = false

    @Volatile
    var altKeyDown: Boolean = false

    fun attachView(view: TerminalView) {
        attachedView = view
        view.setTerminalViewClient(this)
        view.onScreenUpdated()
    }

    fun detachView(view: TerminalView) {
        if (attachedView === view) attachedView = null
    }

    private fun invalidateTerminal() {
        attachedView?.let { view ->
            view.post {
                if (attachedView === view) view.onScreenUpdated()
            }
        }
    }

    // TerminalSessionClient
    override fun onTextChanged(changedSession: TerminalSession) = invalidateTerminal()

    override fun onTitleChanged(changedSession: TerminalSession) {
        onTitleChanged.invoke(changedSession)
    }

    override fun onSessionFinished(finishedSession: TerminalSession) {
        onSessionFinished.invoke(finishedSession, finishedSession.exitStatus)
        invalidateTerminal()
    }

    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        // Clipboard writes from guest escape sequences are intentionally ignored.
        // Users can still select and copy text through TerminalView's native menu.
    }

    override fun onPasteTextFromClipboard(session: TerminalSession) {
        // Guest applications cannot read the Android clipboard without an explicit UI action.
    }

    override fun onBell(session: TerminalSession) = Unit

    override fun onColorsChanged(session: TerminalSession) = invalidateTerminal()

    override fun onTerminalCursorStateChange(state: Boolean) = invalidateTerminal()

    override fun getTerminalCursorStyle(): Int? = null

    // TerminalViewClient
    override fun onScale(scale: Float): Float = scale.coerceIn(0.65f, 2.0f)

    override fun onSingleTapUp(e: MotionEvent) {
        attachedView?.let { view ->
            view.requestFocus()
            val inputMethodManager = view.context
                .getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            inputMethodManager?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = true

    override fun shouldEnforceCharBasedInput(): Boolean = false

    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

    override fun isTerminalViewSelected(): Boolean = true

    override fun copyModeChanged(copyMode: Boolean) = Unit

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean = controlKeyDown

    override fun readAltKey(): Boolean = altKeyDown

    override fun readShiftKey(): Boolean = false

    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false

    override fun onEmulatorSet() = invalidateTerminal()

    // Logging hooks are deliberately no-ops: terminal contents may contain private commands.
    override fun logError(tag: String, message: String) = Unit
    override fun logWarn(tag: String, message: String) = Unit
    override fun logInfo(tag: String, message: String) = Unit
    override fun logDebug(tag: String, message: String) = Unit
    override fun logVerbose(tag: String, message: String) = Unit
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) = Unit
    override fun logStackTrace(tag: String, e: Exception) = Unit
}
