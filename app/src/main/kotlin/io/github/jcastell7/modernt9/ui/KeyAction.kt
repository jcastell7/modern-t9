package io.github.jcastell7.modernt9.ui

import io.github.jcastell7.modernt9.engine.Candidate

/** Everything the keyboard UI can ask the service to do. */
sealed interface KeyAction {
    data class Digit(val digit: Char) : KeyAction

    /** A key's digit itself (downward flick): composed as a literal digit when predicting. */
    data class LiteralDigit(val digit: Char) : KeyAction
    data class SelectCandidate(val index: Int) : KeyAction
    data class NextWord(val candidate: Candidate) : KeyAction

    /** A literal string typed directly — symbol keys, long-press picks, the strip. */
    data class Literal(val text: String) : KeyAction

    /** A letter chosen from the left strip, pinned at the caret's position. */
    data class LockLetter(val letter: String) : KeyAction

    /** The `@`/1 key: extends a phrase match when one exists, else inserts `@`. */
    data object SymbolDigit : KeyAction

    data object Space : KeyAction
    data object Backspace : KeyAction
    data object Shift : KeyAction
    data object Enter : KeyAction
    data object SwitchIme : KeyAction
    data object SwitchLanguage : KeyAction
    data object TogglePrediction : KeyAction
    data object OpenSettings : KeyAction
    data object ToggleGestures : KeyAction
    /** Enter or leave live-resize mode. */
    data object ToggleResize : KeyAction
    data object ExpandCandidates : KeyAction

    data class ShowLayer(val layer: KeyboardLayer) : KeyAction

    /** Add-to-dictionary offer for an unrecognised word (`new-word.png`). */
    data class SaveNewWord(val word: String) : KeyAction
    data object DismissNewWord : KeyAction

    /** Long-press on a suggestion: ask whether to delete it from the dictionary. */
    data class RequestDelete(val text: String) : KeyAction
    data class ConfirmDelete(val text: String) : KeyAction
    data object CancelDelete : KeyAction

    // Editing pane (`arrows-view.png`)
    data class Cursor(val dx: Int, val dy: Int) : KeyAction
    data object SelectToggle : KeyAction
    data object SelectAll : KeyAction
    data object Copy : KeyAction
    data object Cut : KeyAction
    data object Paste : KeyAction
    data object Undo : KeyAction
    data object Home : KeyAction
    data object End : KeyAction
    data object Clipboard : KeyAction
    data class ForgetClip(val text: String) : KeyAction
    data object ClearClips : KeyAction

    /**
     * The action's name for the diagnostic log — the *kind* of action only. Anything
     * the user typed or chose (a literal, a word, a clip) is deliberately left out.
     */
    fun name(): String = when (this) {
        is Digit -> "Digit"
        is LiteralDigit -> "LiteralDigit"
        is RequestDelete -> "RequestDelete"
        is ConfirmDelete -> "ConfirmDelete"
        is Literal -> "Literal(${text.length})"
        is Cursor -> "Cursor($dx,$dy)"
        is ShowLayer -> "ShowLayer($layer)"
        is SelectCandidate -> "SelectCandidate($index)"
        else -> this::class.simpleName ?: "?"
    }
}
