# The Prediction Engine

This document covers the engine contract in `:engine-api` and the built-in `TrieEngine`
in `:engine-trie`. Both modules are pure Kotlin with no Android imports.

- [1. The contract](#1-the-contract)
- [2. The keypad and encoding](#2-the-keypad-and-encoding)
- [3. TrieEngine](#3-trieengine)
- [4. Ranking](#4-ranking)
- [5. Learning](#5-learning)
- [6. Phrases](#6-phrases)
- [7. Editing inside a word](#7-editing-inside-a-word)
- [8. Languages and bilingual mode](#8-languages-and-bilingual-mode)
- [9. Persistence](#persistence)
- [10. Adding an engine](#adding-an-engine)

---

## 1. The contract

### `InputEngine`

```kotlin
interface InputEngine : AutoCloseable {
    val descriptor: EngineDescriptor

    fun initialize()                                  // once, off the main thread; throw = unusable
    fun startSession(context: EditorContext)          // a field gains focus
    fun endSession()                                  // flush anything persistent

    val availableLanguages: List<String>
    val activeLanguage: String                        // "en", "es" or "en+es"
    fun switchLanguage(languageTag: String): Boolean  // must be cheap

    fun onDigit(digit: Char): Composition
    fun onLiteralDigit(digit: Char): Composition?     // the digit itself; null = unsupported
    fun onBackspace(): Composition
    fun reset(): Composition
    fun onSymbolKey(): Composition?                   // '@' key: continue a phrase, or null
    fun isKnown(text: String): Boolean                // decides the save-this-word offer
    fun lastKeyLetters(): List<String>                // the left strip
    fun lockLetter(letter: String): Composition?      // pin a letter at the caret
    fun resumeEditing(word: String, caretOffset: Int = word.length): Composition?
    fun composition(): Composition

    fun selectCandidate(index: Int): String?
    fun commitInline(): String?                       // what space/enter commit
    fun learn(text: String)
    fun predictNextWord(): List<Candidate>

    val userDictionary: UserDictionary
}
```

Implementations are called from one thread (the IME main thread) and do not need to be
thread-safe. Anything slow belongs in `initialize()`.

`commitInline()` is separate from `selectCandidate(0)` on purpose. The inline text is
the best **exact-length** candidate, and that is not always the top-ranked entry on the
strip. Space must commit what the user can see.

### Data model (`Model.kt`)

| Type | Purpose |
|---|---|
| `Composition` | `digits` (pending sequence), `composing` (inline text), `candidates`, `cursor` (caret inside `composing`). `Composition.Empty` when nothing is pending |
| `Candidate` | `text`, `score` (meaningful only within one list), `source`, `isExactLength` |
| `CandidateSource` | `DICTIONARY`, `USER`, `COMPLETION`, `NEXT_WORD`, `LITERAL`, `PHRASE`, `PUNCTUATION`, `LETTER`, `EDITING`. Lets the UI style entries |
| `EditorContext` | `fieldType`, `precedingText` (for next-word context), `languageTag`, `incognito` |
| `FieldType` | `TEXT`, `PASSWORD`, `EMAIL`, `URI`, `NUMBER`, `PHONE`, `SEARCH` |
| `EngineDescriptor` | `id`, `displayName`, `version`, `supportedLanguages`, `supportsLearning`, `supportsNextWordPrediction`. Shown in the engine picker |

### `UserDictionary`

Split from `InputEngine` so the settings screen can manage the user's vocabulary
without knowing which engine is active.

| Method | Behaviour |
|---|---|
| `add(word, weight)` | Learn a plain word (lower-cased, letters and apostrophe only) |
| `remove(word)` | Forget a learned word and every bigram it appears in. Dictionary words are never deleted |
| `contains` / `entries()` | Learned words, highest use first |
| `novelWords()` | Learned words that **no** dictionary contains: names, slang. This is what "My words" lists |
| `addPhrase` / `removePhrase` / `phrases()` | Verbatim, case-preserving tokens (emails, URLs, handles). Removing a phrase also forgets the same text as a learned word |
| `importWord` / `importPhrase` | Merge an exported entry, keeping the higher use count and the earlier date. Importing the same file twice changes nothing |
| `delete(word)` | Take a word out of the suggestions whatever its origin: removes a phrase, forgets a learned word, and **hides** a bundled-dictionary word (the asset cannot be edited). Used by long-press on the strip |
| `hidden()` / `restore(word)` | List and un-hide dictionary words removed with `delete`. Saving the word again (`add`/`addPhrase`/import) also un-hides it |
| `clear()` | Wipe learned words, bigrams, phrases and hidden words |

`UserWord(word, weight, addedAt, uses)`. `uses` can be compared across words and
phrases, while `weight` is engine-internal.

### `EngineFactory` and `EngineResources`

```kotlin
interface EngineFactory {
    val descriptor: EngineDescriptor          // listable without building the engine
    fun create(resources: EngineResources): InputEngine
}

interface EngineResources {
    fun openAsset(path: String): InputStream? // e.g. "dict/en.txt"; null when absent
    fun dataDir(): File                       // private, writable, per engine
    val languageTag: String                   // UI language, e.g. "en"
}
```

---

## 2. The keypad and encoding

`Keypad` (in `engine-api`) describes the keyboard itself, so both the UI and every
engine share it.

| Key | Meaning |
|---|---|
| `2`–`9` | E.161 letters: `abc def ghi jkl mno pqrs tuv wxyz` |
| `1` | `PUNCTUATION_KEY`. It has no letters, and the UI shows `@` on it |
| `0` | `SPACE_KEY` |

`letterHints(digit, lang)` adds `ñ` to key 6 for Spanish. Hints fold to a base letter,
so they never change a digit sequence.

### `encode(word)`: plain words

```
"hello" → "43556"      "gold" → "4653"
"señor" → "73667"      (same as "senor": accents fold first)
"don't" → "3668"       (apostrophes are silent: ' ’ ʼ)
"x@y"   → null         (any character without a letter key)
```

Returning null is how the dictionary loader and the learner reject non-words.
`foldToAscii` maps Latin diacritics (`à á â ã ä å ā ă ą → a`, `ñ ń ņ ň → n`, `ç → c`,
`ł → l`, …) to plain letters. **Folding is used only for encoding.** The accented
spelling is what gets stored and offered, so a Spanish user sees `mañana`, not
`manana`.

### `encodeExtended(token)`: phrases

```
letters a–z     → 2..9   (after folding)
digits 0–9      → themselves
anything else   → 1      (@ . : / - _ + …)

"user@gmail.com" → "87371462451266"
```

This never returns null. No one types the whole sequence. What matters is that the
**prefix** matches early, so the first few letter keys bring up the whole phrase.

### `Punctuation`

| Set | Contents | Used for |
|---|---|---|
| `cycleFor(fieldType, lang)` | Default, Spanish (`¿ ¡` early, plus `ñ`), Email (`@` first) and URL (`. / :` first) cycles | `PunctuationCycler` |
| `SENTENCE_ENDING` | `. ? ! …` | arming shift for the next letter |
| `CLOSING` | `. , ? ! : ; ) ] } … %` | swallowing the automatic space before the mark |
| `ATTACHES_LEFT` / `ATTACHES_RIGHT` | marks that take no space before / after | spacing rules |

Field type takes priority over language: an email address uses the email cycle in any
language.

---

## 3. TrieEngine

`TrieEngine` (descriptor id `trie`, display name "Built-in (trie)", version 1.1) layers
learned words, learned bigrams and saved phrases on top of per-language,
frequency-ranked word lists.

```
TrieEngine
 ├── tries: Map<lang, DigitTrie>   one per dictionary ("en", "es"), learned words folded in
 ├── phraseTrie: DigitTrie         language-independent, keyed by encodeExtended
 ├── learned: LearnedStore         use counts, first-seen dates, bigrams → TSV
 └── phraseStore: PhraseStore      phrases, weights, dates, uses → TSV
```

### `DigitTrie`

A trie keyed by digit sequences:

- **Children are a 10-slot array**, not a map. Lookup by digit is the hot path, and an
  array avoids hashing and boxing.
- Each node holds the `Entry(word, weight, learned)` list whose encoding ends there,
  kept **sorted by weight, highest first**. `"43556"` → `hello, gekko, …`.
- Each node tracks `best`, the heaviest weight anywhere in its subtree. Insert and
  reinforce update `best` along the path.
- `exact(digits, limit)` returns the top entries at a node.
- `completions(digits, limit)` returns the heaviest *longer* words under a prefix with a
  **best-first search**: a priority queue ordered by `best`, which stops as soon as no
  unvisited subtree can beat the lightest word already kept. Common long words (such
  as `this` after two keys) appear early however many rare words share the prefix.
- `remove` drops only `learned` entries. Forgetting a use count must never delete
  `the` from the dictionary. `best` is left as it was, which can only make pruning a
  little less aggressive, never wrong.

### Initialization

`initialize()`:

1. Parses every language in `CONFIGURED_LANGUAGES = ["en", "es"]` from
   `dict/<tag>.txt`. A missing file is skipped, and if none exist an empty `en` trie is
   used, so the engine still offers literals.
2. Selects the device UI language if it is loaded, otherwise the first loaded one.
3. Loads `learned-words.tsv` and inserts every learned word into **every** trie.
4. Loads `user-phrases.tsv` and builds the phrase trie.

Dictionary line format is `word⇥weight`, and lines starting with `#` are comments. A
line without a tab gets weight 1. Words go through the same `normalise` as learning:
trimmed, lower-cased, and kept only if their folded form is `a–z` or apostrophe.

### Composition state

| Field | Meaning |
|---|---|
| `digits` | the pending sequence |
| `caret` | caret position within `digits`. Keys insert here and backspace deletes just before it |
| `locked` | `index → letter` pins from the left strip |
| `editing`, `editingDigits` | the word re-opened for correction, and its encoding |
| `lastCommitted` | previous word, for bigrams and next-word prediction. Seeded from `precedingText` at `startSession` |

`onDigit` composes only `2`–`9`. `1` and `0` are handled by the UI as `@` and space.
Lock positions shift as digits are inserted or deleted before them.

---

## 4. Ranking

Ranking uses **tiers**. A candidate's score breaks ties only within its tier, and the
gap between tiers (`TIER = 250,000,000`) is larger than any frequency plus usage, so
nothing crosses into the tier above.

| Tier | Score | Who |
|---|---|---|
| Editing | `5 × TIER` | the word re-opened for correction, while its digits are unchanged |
| Words | `2 × TIER + frequency + usage` | dictionary words, learned words, saved phrases, exact and completions together |
| Letters | `0 (+ pin) + usage − index` | a single key's letters, or the plain reading of the keys pressed |
| Literal | `Int.MIN_VALUE` | the digits themselves, always last, so numbers stay typeable |

Inside the word tier:

| Candidate | frequency term | usage term |
|---|---|---|
| exact-length dictionary/learned word | dictionary weight (1…1,000,000) | `usageBonus(uses)` |
| completion (longer word) | dictionary weight **÷ 2** | `usageBonus(uses)`, in full |
| saved phrase | 0 | `usageBonus(uses + 1)`. Saving counts as one use |

A phrase has no dictionary frequency, so it starts where a word used once starts and
climbs only as it is chosen. Saving something does not make it beat the common words
on the same keys.

### The usage bonus

```
usageBonus(u) = u² × 2,000                                 for u ≤ 22
              = 22² × 2,000 + (u − 22) × 20,000            for u > 22
              capped at USAGE_MAX = TIER − 1,000,000 − 1
```

Growth is quadratic at first. A word typed once or twice moves only a little. One used
about a dozen times overtakes a very common rival on the same keys. By 22 uses
(968,000) it matches the heaviest dictionary weight. After that it keeps growing
linearly, so two habitual words on the same keys still sort by which is used more. A
single use (2,000) already outweighs most of the long tail.

### Building the list

**One key pressed** (`seq.length == 1`):

1. completions of that key (words), sorted by score
2. then the key's letters (`a b c`, plus `ñ` on 6 in Spanish), sorted by
   `usage − keypad index`. Letters that are words (`I`, `y`, `a`, `o`) rise as they
   are used. A letter pinned from the left strip gets `PIN_BONUS` and comes first
3. then the literal digit

The letters are the exact-length entries, so **space commits a bare letter** while the
word suggestions stay one tap away.

**Several keys pressed** (or one literal digit):

1. phrases: exact matches, then completions (up to 4 of each), filtered by pins
2. exact-length words from every active trie (all of them, up to 200 per trie; merged
   by highest weight, filtered by pins, hidden words removed)
3. completions from every active trie (8 per trie, pin-filtered, hidden removed)
4. sort by score. **Every exact-length word is kept** — the strip scrolls, and the word
   the user is looking for must never be cut for a likelier longer guess. Completions
   fill what is left of 12 slots, with at least 4 always kept. If no exact-length word
   exists, the plain letter reading of the keys (`defaultLetters`, with pins applied) is
   added
5. append the literal digits (unless that text is already listed)

**Inline text** is the first exact-length, non-literal candidate, or the plain
letters. Only an exact-length word is ever shown inline, because showing a completion
would make one key press look like a whole word appearing. `commitInline()` commits
exactly that text.

### Constants

| Constant | Value | Meaning |
|---|---:|---|
| `MAX_CANDIDATES` | 12 | strip length that completions may fill up to |
| `MAX_EXACT` | 200 | exact-length words fetched per dictionary |
| `MIN_COMPLETIONS_SHOWN` | 4 | completions kept however many exact-length words there are |
| `MAX_COMPLETIONS` | 8 | per dictionary |
| `MAX_PHRASES` | 4 | exact and completion phrases each |
| `MAX_NEXT_WORDS` | 3 | next-word suggestions |
| `MAX_PREDICTED_STRIP` | 6 | extra (accented) letters added to the left strip |
| `WEIGHT_CAP` | 1,000,000 | dictionary weight ceiling |
| `USE_CAP` | 100,000 | learned use-count ceiling |
| `LEARN_DELTA` | 8 | trie weight of a learned word: enough to be retrieved, not to rank |
| `PHRASE_USE_DELTA` | 50 | phrase weight added per pick |

---

## 5. Learning

`learn(text)` is called for every committed word, whether the engine produced it or
not, so next-word context stays accurate.

1. `normalise` the text. A non-word clears `lastCommitted` and stops.
2. If the field may not learn (`PASSWORD`, `NUMBER`, or incognito), only
   `lastCommitted` is updated.
3. **Only known words are learned**: a word in a bundled dictionary, or one already in
   the learned store (because the user saved it). Anything else — a typo, a name, a run
   of plain letters — is not stored, clears `lastCommitted`, and records no bigram.
   New words enter only through the keyboard's ⊕ save offer, Settings → My words, or
   import. Hidden words are never learned.
4. Otherwise: increment the word's use count, insert it into **every** language's trie
   (a borrowed word belongs to the user whatever dictionary is active), and record the
   `(lastCommitted → word)` bigram when the previous word is also learnable.

`selectCandidate` learns the chosen word, **except phrases**. A picked phrase has its
weight and use count bumped in the phrase store and is never re-learned as a plain
word. This test is pinned by `PhraseTest`.

**Next-word prediction.** `predictNextWord()` returns the top 3 learned successors of
`lastCommitted`, by bigram count. There is no built-in bigram model. Suggestions come
only from the user's own writing.

Learned data is written to disk on `endSession()`/`close()` (and immediately by the
explicit `UserDictionary` operations). It is not written on every key press.

---

## 6. Phrases

Phrases are for tokens that no word list will ever contain: email addresses, URLs,
handles and codes.

- Stored **verbatim**, with case preserved (`MyBank.com`), in their own trie keyed by
  `encodeExtended`.
- **Language-independent.**
- **Never learned automatically.** They are added only on purpose: from Settings → My
  words, from the ⊕ save offer on the keyboard, or by import.
- Reached by typing the letter prefix. `8737` (`u-s-e-r`) offers `user@gmail.com`.
- **The `@` key continues a phrase.** While composing, `onSymbolKey()` checks whether
  `digits + "1"` still matches a phrase. If it does, the `1` is appended and the
  composition continues into the phrase. If not, it returns null and the UI inserts a
  literal `@`.
- `isKnown()` treats phrases, learned words and active-dictionary words as known. The
  keyboard uses it to decide whether to offer saving the word just typed.

**Numbers and mixed tokens.** `onLiteralDigit(d)` puts the digit itself into the
composition and pins that position to the digit (a literal digit never matches a letter
on the same key). Letters already composed are frozen as shown, so `hello` + literal `2`
is `hello2`. Phrase matching uses the extended encoding, where a digit is itself, so
saved numbers (`12345`) and tokens starting with a digit (`2fa@x.com`) are reached from
their first keys; a saved number made only of 2–9 is also reached by plain key taps.
A token made only of literal digits skips the single-key letter list.

**Tokens that start with a symbol.** `startWithSymbol(c)` starts a composition of its
own: `1` (every symbol is the punctuation key in the extended encoding) pinned to `c`.
`onSymbolKey()` with nothing composed calls it with `@`; the keyboard calls it with `#`
and `+` from the left strip. A saved phrase only answers its own symbol — `#trabajo`
is not offered after `@`. A run of leading symbol pins is treated as a
prefix: saved phrases are matched on the whole sequence and listed **first** (having
typed `@`, a saved `@juan` is the likeliest meaning), and the keys after the prefix are
predicted as an ordinary word with the prefix put back in front (`@` + 43556 →
`@hello`). Choosing `@hello` learns `hello`. Phrases that match only the keys after the
prefix are not offered with the symbol glued on.

So `#` + 87 offers a saved `#trabajo`, and `+` + flicked 155 a saved `+15551234`.

Limitation: a phrase that begins with any other symbol cannot be reached by typing.

---

## 7. Editing inside a word

`resumeEditing(word, caretOffset)` re-opens a committed word: it encodes the word back
to digits, places the caret, and pins the original spelling at the top of the list
(`EDITING`) for as long as the digits are unchanged. Choosing it again does nothing,
and the user's casing is never changed silently. Once a key is added or removed, the
pin is dropped and normal ranking resumes.

**The first change keeps the rest of the word.** On the first key or backspace after
`resumeEditing`, every letter of the original word is pinned where it is, so typing
key 8 at the caret of `he|llo` gives `hetllo` with only the new letter open — not a
fresh decoding of `438556`. A dictionary word that matches the pinned letters still
wins (`goo` + 3 → `good`).

A word containing digits (`abc123`) can be re-opened too: its letters are encoded as
keys and each non-letter position is pinned to its character. Tokens with other
symbols (`user@mail.com`) are refused; they are phrases, reached by typing.

`lockLetter(letter)` pins a letter at `caret − 1`. Candidates are then filtered to words
with that letter at that position (accent-insensitive), so choosing `ñ` from the strip
means "this key was ñ" and does not append an `ñ`.

`lastKeyLetters()` feeds the left strip: the letters of the key **just before the
caret** (not the word's last key, which differs when typing mid-word), plus up to six other
characters that the current candidates actually have at that position. This is how
`í`, `ñ` and similar forms appear when a real word uses them there.

---

## 8. Languages and bilingual mode

- `activeLanguage` is a single tag (`"en"`, `"es"`) or several joined with `+`
  (`"en+es"`).
- `switchLanguage` accepts either form, taking the first two characters of each tag. It
  parses any dictionary that is not loaded yet (adding learned words to it), then
  switches and discards the pending digits. It returns false when a language is
  unavailable, and changes nothing in that case.
- In **bilingual mode** every active trie contributes. Words shared by both languages
  are merged and keep the higher weight.
- Spanish hints (`ñ` on 6, richer multi-tap) apply whenever `es` is among the active
  languages.

---

## Persistence

All files live in `EngineResources.dataDir()` (`files/engines/trie/` on Android). They
are plain TSV and are **rewritten whole on flush**. That is cheaper than any incremental
scheme at this size, and each file stays readable and easy to diff. Parse errors are
swallowed: a malformed line is skipped, never fatal.

### `learned-words.tsv`

```
# modern-t9 learned words v3 (word<TAB>uses<TAB>added-epoch-ms)
tomasito	14	1757590323000
spotify	2	1758355200000
```

Sorted by use count. A file **without** the versioned header comes from an earlier
format that stored `8 × uses`. On load those values are divided by 8 (minimum 1) and
the file is marked for rewrite.

### `hidden-words.txt`

```
# words hidden from suggestions — one per line
bas
```

Bundled-dictionary words the user deleted from the strip. Rewritten on every change.

### `learned-bigrams.tsv`

```
good	morning	12
```

`previous⇥next⇥count`, with counts capped at `WEIGHT_CAP`.

### `user-phrases.tsv`

```
# user phrases — phrase<TAB>weight<TAB>added-epoch-ms<TAB>uses
user@gmail.com	10050	1757590323000	1
```

### Export / import format (`WordsFile`, app module)

Settings → My words exports the user's novel words and phrases in a format meant for
hand editing:

```
# Modern T9 — my words
# One entry per line: text<TAB>kind<TAB>uses<TAB>added
user@example.com	phrase	4	2026-09-11T10:12:03Z
tomasito	word	2	2026-09-20T08:00:00Z
karcher
```

Everything after the text is optional. `kind` is `word` or `phrase`. When it is
missing, anything that needs a symbol or digit key is treated as a phrase. `added`
accepts ISO-8601 or epoch milliseconds. Lines with an unknown kind are counted as
skipped. Import merges and never removes anything.

---

## Adding an engine

1. Create a module (for example `engine-yours`) whose `build.gradle.kts` applies
   `kotlin.jvm`, targets JVM 17 the same way `engine-trie` does, and declares
   `api(project(":engine-api"))`.
2. Implement `InputEngine` and an `EngineFactory` with a unique `descriptor.id`.
3. Add `include(":engine-yours")` to `settings.gradle.kts` and
   `implementation(project(":engine-yours"))` to `app/build.gradle.kts`.
4. Add the factory to `Engines.factories` in `app/.../Engines.kt`.

That is the whole integration. The engine appears in the settings picker, gets its own
`files/engines/<id>/` directory, and if its `initialize()` throws, the keyboard falls
back to the default. The R8 rules already keep every `EngineFactory` implementation.

Because `EngineResources` is the only host dependency, an engine can be developed and
tested entirely on the JVM. The engine tests use a small filesystem-backed
`EngineResources` to do this.

Things an engine should respect:

- Keep `switchLanguage` cheap. Load in `initialize()`.
- Honour `EditorContext.fieldType` and `incognito` when learning.
- Always offer something typeable. The trie engine's literal-digits candidate is the
  model.
- Return an exact-length candidate as `composing`, and make `commitInline()` commit
  exactly that text.
