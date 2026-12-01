package io.github.jcastell7.modernt9

/**
 * Where the keyboard expects the editor's caret and composing region to be.
 *
 * Android reports selection changes to an IME **asynchronously**: by the time
 * `onUpdateSelection` arrives for one keystroke, the keyboard may already have sent the
 * next one. Treating every report as fact made a late report look like the user moving
 * the caret — the word was re-opened at the wrong offset, which threw away letters
 * pinned from the left strip and sent the caret to the end of the word.
 *
 * So every edit the keyboard makes is mirrored here, and each report is classified:
 *
 *  * [Update.EXPECTED] — the editor has caught up with what we did;
 *  * [Update.BELATED]  — a report of one of our own earlier edits, already superseded;
 *  * [Update.MOVED]    — the caret was where we expected and is now somewhere else,
 *    which only the user (or the app) can have done.
 *
 * Positions are absolute offsets in the editor's text. When they are not known — after a
 * key event or a context-menu action, whose effect the keyboard cannot predict — the next
 * report is simply adopted as the truth.
 *
 * Pure Kotlin, so it is unit-tested on the JVM.
 */
class SelectionTracker {

    /** Expected selection; -1 when unknown. */
    var selStart = -1
        private set
    var selEnd = -1
        private set

    /** Start of the composing region we created, or -1 when there is none. */
    var composeStart = -1
        private set

    val isKnown: Boolean get() = selStart >= 0 && selEnd >= 0

    /** The last selection the editor reported. */
    private var reportedStart = -1
    private var reportedEnd = -1
    private var reportedCandidatesStart = -1

    /**
     * True when the editor has reported every edit we made: its last reported selection
     * is the one we expect. Only then does reading its text reflect our own edits —
     * editors such as Compose text fields apply an IME's edits asynchronously, so text
     * read straight after an edit can still be the text from before it.
     */
    val isSettled: Boolean get() = isKnown && reportedStart == selStart && reportedEnd == selEnd

    /** Record what the editor reported, whatever it turns out to mean. */
    fun reported(start: Int, end: Int, candidatesStart: Int = -1) {
        reportedStart = start; reportedEnd = end; reportedCandidatesStart = candidatesStart
    }

    /**
     * The editor has gone quiet but disagrees with us: trust its **latest** report. Never
     * an older one — a stale report adopted after the editor caught up is exactly what
     * would put the tracker out of step.
     *
     * @return true if the tracker changed.
     */
    fun resyncToLatestReport(): Boolean {
        if (isSettled || reportedStart < 0) return false
        adopt(reportedStart, reportedEnd, reportedCandidatesStart)
        return true
    }

    /** Bumped on every change, so a deferred resync can tell whether anything happened since. */
    var generation = 0
        private set

    enum class Update { EXPECTED, BELATED, MOVED }

    fun reset(start: Int, end: Int) {
        selStart = start; selEnd = end; composeStart = -1; generation++
        reportedStart = start; reportedEnd = end
    }

    /** An edit whose effect on the caret cannot be predicted (key events, menu actions). */
    fun unknown() {
        selStart = -1; selEnd = -1; composeStart = -1; generation++
    }

    /** `setComposingText` with a text of [length], caret then placed at [cursor] inside it. */
    fun setComposing(length: Int, cursor: Int) {
        if (!isKnown) return
        val start = if (composeStart >= 0) composeStart else minOf(selStart, selEnd)
        composeStart = start
        selStart = start + cursor.coerceIn(0, length)
        selEnd = selStart
        generation++
    }

    /** `setComposingRegion` over existing text: the caret does not move. */
    fun setComposingRegion(start: Int) {
        composeStart = start; generation++
    }

    /** `commitText` of [length] characters, replacing the composing region or the selection. */
    fun commit(length: Int) {
        if (!isKnown) return
        val start = if (composeStart >= 0) composeStart else minOf(selStart, selEnd)
        selStart = start + length
        selEnd = selStart
        composeStart = -1
        generation++
    }

    fun finishComposing() {
        composeStart = -1; generation++
    }

    /** `deleteSurroundingText(n, 0)` with a collapsed caret and nothing composing. */
    fun deleteBefore(n: Int) {
        if (!isKnown) return
        selStart = maxOf(0, selStart - n)
        selEnd = selStart
        generation++
    }

    /** `setSelection`. */
    fun select(start: Int, end: Int) {
        selStart = start; selEnd = end; generation++
    }

    fun classify(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int): Update = when {
        !isKnown -> Update.MOVED
        newStart == selStart && newEnd == selEnd -> Update.EXPECTED
        // The editor was exactly where we left it and has moved on its own.
        oldStart == selStart && oldEnd == selEnd -> Update.MOVED
        else -> Update.BELATED
    }

    /** Take a report as the truth: after a real move, or when nothing else is pending. */
    fun adopt(newStart: Int, newEnd: Int, candidatesStart: Int) {
        selStart = newStart; selEnd = newEnd
        composeStart = if (candidatesStart >= 0) candidatesStart else -1
        generation++
    }
}
