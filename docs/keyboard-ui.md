# Keyboard UI and Typing Behaviour

The UI is Jetpack Compose and **stateless**. `KeyboardScreen` renders the state the
service passes in and reports `KeyAction`s back. All behaviour below is implemented in
`T9InputMethodService.dispatch()`, unless a section names another file.

## Overall structure

```
┌──────────────────────────────────────────────┐
│ TopStrip            (44 dp, on every pane)   │  icons · candidates · save-word offer
├──────────────────────────────────────────────┤
│ Pane: MAIN | SYMBOLS_1 | SYMBOLS_2 |         │  same height on every pane:
│       EDIT | EMOJI | CLIPBOARD               │  3 × row + bottom row
└──────────────────────────────────────────────┘
   bottom padding = max(nav-bar inset, 28 dp) + user "lift"
```

Every pane has the same height (`KeyboardMetrics.paneHeight`), so switching panes never
moves or resizes the keyboard. Content panes (emoji, clipboard, editing) use a compact
44 dp toolbar and give the extra space to their content.

## Main pane

```
┌──────┬─────────┬─────────┬─────────┬────────┐
│ left │  @   1  │ abc  2  │ def  3  │   ⌫    │
│ strip├─────────┼─────────┼─────────┼────────┤
│      │ ghi  4  │ jkl  5  │ mno  6  │ a✓   ? │
│(scrl)├─────────┼─────────┼─────────┼────────┤
│      │ pqrs 7  │ tuv  8  │ wxyz 9  │ ⇧    ! │
├──────┼───┬─────┴─────────┴───┬─────┼────────┤
│ 12#  │ , │   EN  (space)   0 │  .  │  ↵   ☺ │
└──────┴───┴───────────────────┴─────┴────────┘
```

Column weights: side 1.0, letter columns 1.55 each. Bottom row: `12#` 1.55, `,` and
`.` 1.0, space 5.2, enter 1.57. The bottom row is 85% of a key row's height.

### Keys and gestures

Every key uses one gesture recogniser (`ui/KeyGestures.kt`), so tap, hold, swipe and
repeat never fight over the same pointer stream:

1. **flicked clearly downward** (more than 5 × touch slop, and at least twice as far
   down as sideways) → swipe action
2. **held past the long-press timeout** → repeat (if the key repeats) or long-press
3. **lifted before either** → tap

| Key | Tap | Long-press | Swipe down |
|---|---|---|---|
| `2`–`9` | compose the digit (ABC mode: multi-tap letter) | alternates panel: digit, letters, accented forms | the digit itself, **composed** (see below) |
| `1` (`@`) | with nothing pending, **start an `@` token** (saved `@handles` are offered from the next keys, others get their word predicted: `@hello`); while composing, continue a saved phrase, or type `@` | `@ 1 & ＠` | `1`, composed |
| `⌫` | backspace | **repeats**, accelerating from 180 ms to 22 ms | — |
| `a✓` / `a` | toggle prediction (T9 ↔ ABC) | — | `?` |
| `⇧` | shift: off → once → lock | — | `!` |
| `12#` | symbols page 1 | — | — |
| `,` | `,` | **switch language** | `;` |
| space (`EN`, `ES`, `EN·ES`) | space / accept word | — | `0`, composed |
| `.` | `.` | — | `:` |
| `↵` | enter / accept word | emoji pane | — |

Letter keys show the plain E.161 letters in every language, in upper case while shift
is on. Accented forms (including `ñ`) are not printed. They are reachable by holding
the key, from the left strip, and in ABC mode.

**Flicked digits are composed.** With prediction on, a digit flicked down joins the
composition as a literal digit (`engine.onLiteralDigit`) rather than being committed
on its own: `hello` + flick 2 is `hello2`, and `1 2 3 4 5` flicked is the composition
`12345`. Saved numbers and alphanumeric phrases are then offered from the first keys,
and an unknown number gets the ⊕ save offer like any new word.

**Number fields.** In a `NUMBER`, `PHONE` or date/time field the keypad shows its
digits large (letters small in the corner) and every tap types the digit directly: `1`
types `1`, and the space bar shows and types `0`. No prediction, no automatic spaces,
no capitals, no save offer.

### The left strip

- **Idle:** quick symbols `! ? ' # ~ - _ : ; " ( ) / & % + =`. Tapping one inserts it,
  except `#` and `+`, which **start a token** the way the `@` key does: saved hashtags
  and phone numbers (`#trabajo`, `+15551234`) are offered first from the keys that
  follow, and anything else gets its word predicted after the symbol (`#good`). In a
  number field they are typed directly. While a token is only its symbol the strip
  shows these symbols again, and tapping one types it.
- **Composing:** the letters of the key just before the caret, plus any accented forms
  the current candidates use at that position (from `engine.lastKeyLetters()`). The
  letter the word currently has there is drawn in the accent colour. Tapping a letter
  **pins** it at that position (`lockLetter`), and the candidates re-filter around it.
  It is not appended. Pins persist for the rest of the composition, so an unknown word
  can be spelled key by key: 4 → `h`, 6 → `m`, 2 → `c` gives `hmc`.

It is a plain scrolling column, not a `LazyColumn`, because recycling made a strip this
small feel sticky when dragged.

### The top strip

It has three states, in priority order:

1. **Save offer:** `⊕ word ✕`, shown as soon as a word the engine does not know is
   committed — by space or by choosing it from the strip (2–64 characters, surrounding
   punctuation trimmed). ⊕ saves it as a phrase, with case kept, and ✕ dismisses it.
   **This is the only way a new word enters the dictionary**; nothing is learned
   silently. Pressing space again right after a word re-offers it. Never shown in
   password, number or incognito fields.
2. **Candidates:** a horizontally scrolling list. The entry drawn in the accent colour
   is what space will commit (the inline text). Phrases and the word being edited are
   also accented, and literal digits are grey. Chevrons `‹` `›` appear on whichever
   side the list continues, and tapping one scrolls a screenful; a new composition
   starts at the front. **Long-pressing** a word asks *Remove from the dictionary?* —
   Accept deletes it (`UserDictionary.delete`: a phrase is removed, a learned word
   forgotten, a bundled word hidden), while Cancel or a touch anywhere else dismisses
   the prompt without changing anything. Letters and literal digits cannot be deleted.
   When nothing is being composed, the strip shows next-word predictions instead, and
   tapping one commits it.
3. **Icon bar** (idle): `⌶` editing pane · `∿` resize · `❖` settings · `☺` emoji.

## Typing behaviour

### Composing and committing

- Each digit updates the composition, and the inline text appears in the editor as
  composing text, with the caret placed where the engine says.
- **Space** commits the inline word and inserts a space. If the word was edited in the
  middle and a space already follows it, space steps over that space instead of adding
  another. On the first space after a word the strip offers next words. A second space
  clears them.
- **Choosing a candidate** commits it plus a space (unless a separator already follows
  the caret), then clears the strip.
- **Enter** commits a pending word. With nothing pending it sends a real
  `KEYCODE_ENTER`.
- **Backspace**, in priority order: delete a selection, then cancel a pending multi-tap
  letter, then delete a just-cycled punctuation mark, then shorten the composition at
  the caret. With nothing pending it deletes one character, and if that leaves the
  caret at the end of a word, the word is re-opened so typing continues it. When the
  last key is removed, the composing text is removed too and is not left behind as
  plain text. Backspace also cancels a temporary capital (see below).
- **Literals** (symbols, strip picks, swipe-downs) first accept any pending word —
  **in place**: the word is finished where it stands, so with the caret inside it the
  literal goes in at the caret, not after the word. Turning prediction off accepts a
  pending word the same way, so the caret does not jump to the end of the word.

### Closing punctuation attaches to the word

With prediction on, every accepted word gets an automatic trailing space. When a
`CLOSING` mark (`. , ? ! : ; ) ] } … %`) follows, the keyboard deletes that single
auto-space, inserts the mark, and puts a space back after it (unless a separator is
already there). This avoids `word .`. The space after the mark is added **only when the
mark follows a letter** and ends a word: `3.14`, `1,000` and `12:30` get none, and a
mark typed with the caret inside a word (`he.llo`, `e.g`) neither splits it with a space
nor arms the capital for a new sentence. In ABC mode and in
number fields there are no automatic spaces, so marks are inserted exactly at the
caret.

Whether the space before the mark was added automatically is known from the keyboard's
own commit, not read back from the editor, because many editors (Compose text fields
among them) apply an IME's edits asynchronously.

### Shift and capitalisation

`ShiftState` cycles `OFF → ONCE → LOCK → OFF`. ONCE capitalises the next word's first
letter, and LOCK upper-cases everything. The key face shows each state: plain, filled
accent, and filled accent with an underline. Pressing shift while composing redraws
the word in progress straight away.

Shift is armed automatically:

- at input start, **only** if the field requests sentence caps **and** the caret
  actually sits at a sentence start (empty, or after `. ? ! …`)
- after inserting a sentence-ending mark

ONCE is used up when a word, a letter or a long-press letter is committed, and
**cancelled by backspace** — deleting a mistyped `.` must not capitalise what is typed
next. A re-opened word keeps its own case (`Hello` stays capitalised, `hello` is never
capitalised by a shift armed for something else) until shift is pressed explicitly.

### ABC mode (prediction off)

The `a✓` key toggles `predictionOn`. With prediction off, letter keys use classic
multi-tap (`MultiTap.kt`). Tapping `2` gives `a`, `b`, `c` in turn. A different key,
or a pause longer than **900 ms**, settles the letter. The pending letter is held as
composing text, so a repeat tap replaces it. Its case is fixed when the letter starts,
so cycling `A → B → C` keeps the capital. Spanish adds `ñ` on 6. Switching modes
commits anything pending, so no half-finished word is left behind.

### Re-editing a word

Placing the caret inside an existing word (two or more letters/apostrophes) re-opens
it. The service calls `engine.resumeEditing(word, caretOffset)` and sets that word as
the composing region. Alternatives appear with the original spelling pinned first, and
choosing a different one replaces the word in place.

- Keys and backspace act **at the caret**, not at the end of the word, and the first
  change keeps the word's other letters (`he|llo` + key 8 → `hetllo`).
- Moving the caret within the composing word moves the engine's caret too, so the next
  backspace deletes the right letter.
- Moving the caret out of the word closes it before any other word is opened.
- A selection (start ≠ end) closes any open word, so the next key acts on the selection.
- Ignored in ABC mode and number fields. Words with digits (`abc123`) re-open too.

**Telling a caret move from a late report.** Android reports selection changes to an IME
asynchronously; by the time a report arrives the keyboard may have sent more edits.
Acting on such a report as if the user had moved the caret was what made the caret jump
to the end of a word and dropped letters pinned from the strip. `SelectionTracker`
mirrors every edit the keyboard makes (composing, commits, deletes, `setSelection`) and
classifies each `onUpdateSelection` as *expected* (the editor caught up), *belated* (a
superseded report — ignored) or *moved* (the caret was where expected and is now
elsewhere — only then is a word re-opened). Key events and menu actions, whose effect
cannot be predicted, make the next report authoritative. If the editor goes quiet while
still disagreeing (an emoji deleted as two characters), the tracker adopts its latest
report after 250 ms.

### Keys pressed during loading

Loading both dictionaries takes a moment when the process starts (about 2.5 s on a
debug build). Key actions that arrive before the engine is ready are queued (up to
256) and replayed in order, so the first taps are not lost. **Backspace is never
queued**: it cancels the last queued key, or, with nothing queued, deletes from the text
immediately. Queueing it used to let a held backspace fill the queue and push out the
keys typed after it.

## Languages

Long-pressing `,` cycles **each language on its own, then all together**, then back:
`EN → ES → EN·ES → EN`. The choice is saved in preferences and restored on next start.
The space bar shows the active mode. Switching updates the punctuation context, closes
any pending composition and refreshes next-word predictions.

The system IME picker is available from Settings → "Switch to Modern T9". Both
subtypes (`en-US`, `es-419`) are declared, so Android's own language switcher lists
them.

## Other panes

### Symbols (`12#`)

Two pages, with long-press for each key's corner glyph:

```
Page 1/2                                          Page 2/2
1 2 3 + -_ @& $€ (< )>                            [ ] { } < > & _ % √
4 5 6 * /  '‹ "« :; #%                            |¦ \§ ~ •° ` … €$ ¥ £ ¢
7 8 9 , =  !¡ ?¿  ⌫                               α β ^Δ ® © ™ πΠ ¤Φ  ⌫
abc  0  .  [space]  2/2  ↵                        abc  ☺  [space]  1/2  ↵
```

Page 1 keeps the digits in the left three columns, so it also works as a number pad.
A downward flick types a key's corner glyph (`-` → `_`, `?` → `¿`); keys without one
type themselves.
Backspace fills the gap at the end of the short last row.

### Editing (`⌶`)

```
┌───────────┬────────┬───────┬───────┬─────┐
│ ClipBoard │   ⌃    │  All  │ Copy  │  ⌫  │
│     ‹     │ Select │   ›   │  Cut  │  ␣  │
│   Home    │   ⌄    │  End  │ Paste │  ↰  │
├───────────┴────────┴───────┴───────┴─────┤
│ abc                                    ↵ │
└──────────────────────────────────────────┘
```

- Arrows send D-pad key events. **Select** is a mode (lit while on): the arrows and
  Home/End then extend a selection from the anchor using `setSelection` on the
  extracted text. That works where synthetic shift+arrow events do not, because most
  editors ignore the shift flag on IME key events. If the editor cannot provide its
  text (some WebViews), the keyboard falls back to shift-modified key events.
- All / Copy / Cut / Paste use `performContextMenuAction`.
- **Undo** (`↰`) uses the editor's `android.R.id.undo` where it has one, and falls back
  to Ctrl+Z. A bare `KEYCODE_Z` would just type "z".

### Clipboard

Opened from ClipBoard in the editing pane. Tapping an entry inserts it, and ✕ forgets
it. `ClipboardHistory` listens for clipboard changes while the IME is running, keeps
the **25** most recent distinct entries (each up to 2,000 characters, most recent
first), holds them **in memory only**, and can be cleared.

### Emoji

Opened from `☺` in the top strip, from symbols page 2, or by holding enter. The pane is
`androidx.emoji2`'s `EmojiPickerView` (a 9-column grid with categories, recents and
skin tones), embedded through `AndroidView`.

### Long-press panel

A horizontally scrolling row over the keyboard, with chevrons on any side that has more
content. Letter keys list the digit, then the letters, then every accented form (for
example `2 a b c ä à â á ã å ā ç ć č`). Tapping outside the panel dismisses it. A picked
letter takes the current shift state.

## Resizing

The `∿` icon replaces the top strip with a resize bar:

- **Height:** `−` / `+` in 6% steps, or drag the handle. Range 72%–145%, base row
  60 dp.
- **Lift:** `▼` / `▲` in 6 dp steps (0–72 dp). This is extra clearance above the system
  navigation bar.

Both are saved straight away (`keyboard_scale`, `keyboard_bottom_inset`).

## Theme

`ui/T9Theme.kt` holds fixed values rather than a Material theme. The keyboard is a
dense, fixed layout, and dynamic colour would fight it.

| Token | Colour | Use |
|---|---|---|
| `background` | `#16191C` | backdrop, key gaps |
| `key` | `#2A2F33` | key face |
| `keyPressed` | `#4A5054` | held key |
| `keyFlat` | `#1E2225` | function keys, strip |
| `accent` | `#26D0C4` | function labels, accepted candidate |
| `textPrimary` | `#ECEFF1` | labels |
| `textSecondary` | `#8B9296` | corner digits, hints |
| `shiftActive` | `#12433F` | armed shift, Select mode |
| `popup` | `#3C4247` | long-press panel |

Key gap 3 dp, corner radius 6 dp, strip height 44 dp.

## Settings screen

`SettingsActivity` is the launcher activity, built with Material 3. From top to bottom:

1. **Enable keyboard in system settings** (`ACTION_INPUT_METHOD_SETTINGS`) and
   **Switch to Modern T9** (the IME picker).
2. **Prediction engine:** a radio list built from `Engines.factories`, showing version,
   languages and capabilities. A change takes effect after the keyboard restarts.
3. **My words** (`PhrasesViewModel`):
   - add a phrase by hand
   - **Export…** / **Import…** through the Storage Access Framework, so no storage
     permission is needed. See the file format in
     [engine.md](engine.md#export--import-format-wordsfile-app-module). The result
     reports how many entries were added, unchanged or skipped
   - sort chips: Newest (default), Oldest, A–Z, Z–A, Most used, Least used. Alphabetical
     sorting uses a primary-strength `Collator`, so `ñ` sorts with `n`
   - each row shows the entry, its digit code (`keys: 8737…`), saved/learned, the use
     count and the date added, plus **Remove**
   - the list shows saved phrases plus learned words that **no dictionary contains**
4. **Diagnostics:** the debug-log switch, the `adb pull` command for this device, the
   last 40 lines, and Refresh/Clear. See
   [build-and-test.md](build-and-test.md#diagnostics).
5. **About & licences** (`AboutSection.kt`, strings in `res/values/strings.xml`): the
   version, source link, GPL-3.0, CC BY-SA 4.0 dictionary attribution and the
   Apache-2.0 libraries. The CC BY-SA attribution is a licence requirement, which is why
   it appears in the app.
