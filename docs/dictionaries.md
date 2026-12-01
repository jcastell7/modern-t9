# Dictionaries

The baseline word lists are `app/src/main/assets/dict/en.txt` and `es.txt`. Each holds
**80,000 words** (about 830 KB and 920 KB). They are stored uncompressed in the APK
(`androidResources { noCompress += "txt" }`) because compression would add startup time.

## Format

```
# Modern T9 dictionary — word<TAB>weight, highest first
# language: es-419
# source: es_full.txt (OpenSubtitles 2018, CC BY-SA 4.0)
# entries: 80000
que	1000000
de	…
```

- One `word⇥weight` per line, highest weight first. Weights are rescaled to
  **1…1,000,000**.
- Lines starting with `#` are comments, and the header records provenance.
- Words are lower-case and **keep their accents** (`mañana`, `señor`). The engine folds
  accents only to compute digit sequences.
- Any file in this format works. The engine has no other requirements.

## Source corpus

**[HermitDave / FrequencyWords](https://github.com/hermitdave/FrequencyWords)**: word
frequencies from the **OpenSubtitles 2018** corpus (OPUS).

| | |
|---|---|
| Code licence | MIT |
| **Data licence** | **CC BY-SA 4.0** |
| Files used | `content/2018/en/en_full.txt`, `content/2018/es/es_full.txt` |

It was chosen because it is large, has real corpus counts rather than ranks, covers
both languages from one consistent source, and is **conversational**. Subtitle text is
much closer to what people type on a phone than news or encyclopedia text.

Other `word count` sources that work as input: [wordfreq](https://github.com/rspeer/wordfreq)
(CC BY-SA 4.0), [Norvig `count_1w.txt`](https://norvig.com/ngrams/) (English),
SUBTLEX-US/ESP, the [Leipzig Corpora](https://wortschatz.uni-leipzig.de/) (note: it has a
non-commercial clause). Hunspell lists such as
[titoBouzout/Dictionaries](https://github.com/titoBouzout/Dictionaries) give spelling
coverage but no frequencies.

### Licensing obligations

The generated dictionaries are **derivative works under CC BY-SA 4.0**:

- `tools/corpus/` is gitignored (`*.txt`). The raw data is downloaded, not
  redistributed.
- Each generated file has a provenance header.
- Attribution appears in `README.md`, the store description and **in the app** (Settings
  → About & licences). Keep all three if the dictionaries change.

## Building

```bash
cd tools
./fetch-wordlists.sh        # downloads en_full.txt and es_full.txt into corpus/ (skips existing)

./build-dictionary.py --lang en --freq corpus/en_full.txt \
    -o ../app/src/main/assets/dict/en.txt

./build-dictionary.py --lang es --freq corpus/es_full.txt --region 419 \
    -o ../app/src/main/assets/dict/es.txt
```

The script needs only Python 3 and its standard library.

### What `build-dictionary.py` does

1. **Reads** `word⇥count` or `word count` lines.
2. **Normalises** each word: lower-case, at most 24 characters, and its *folded* form
   must match `^[a-z][a-z']*$`, meaning letters plus an internal apostrophe (keypad
   typeable). Single letters are kept only for `a i y o e u`. Tokens with digits or
   symbols are dropped. Those belong to user phrases.
3. **Merges accent variants.** Spellings that differ only in accents are summed, and
   the **most frequent surface form** becomes the entry. `mañana` far outweighs
   `manana` in the corpus, so the accented form is kept.
4. **Drops corpus noise** below `--min-count` (default 3). This removes typos and OCR
   errors.
5. **Applies the regional preference** (`--region 419`, below).
6. **Rescales** counts to 1…1,000,000 relative to the top word, sorts by weight (then
   alphabetically), and truncates to `--limit`.

### Options

| Flag | Default | Purpose |
|---|---|---|
| `--lang` | required | tag written in the header (and the filename the engine loads) |
| `--freq` | required | input frequency list |
| `--region` | — | `419` applies the Latin American preference |
| `--limit` | 80000 | words kept (0 = all). More words give more coverage and a larger APK |
| `--min-count` | 3 | noise floor |
| `-o` | required | output path |

## Latin American Spanish (`--region 419`)

OpenSubtitles Spanish mixes Latin American and Peninsular usage. It leans Latin
American on grammatical markers (`ustedes` far outnumbers `vosotros`), but some
Peninsular vocabulary still dominates (`coche` outranks `carro`). The corpus alone is
not enough.

`--region 419` multiplies the frequency of words in `LATAM_PREFERRED` by **×4** and of
words in `PENINSULAR_ONLY` by **×0.25**, comparing folded forms. Both forms stay in the
dictionary. This changes **ranking, not coverage**. Typical effect:

| Latin American | | Peninsular |
|---|---|---|
| `ustedes` | ≫ | `vosotros` |
| `carro` | > | `coche` |
| `computadora` | ≫ | `ordenador` |
| `jugo` | ≫ | `zumo` |
| `papa` | ≫ | `patata` |

The two lists are at the top of `tools/build-dictionary.py`. They express a preference,
not a rule, and can be edited freely. A word in both sets (`ascensor`, `nevera`,
`piscina`, `ducha`) gets the boost, because `LATAM_PREFERRED` is checked first.

## Adding a language

1. Build `app/src/main/assets/dict/<xx>.txt` with `--lang xx`.
2. Add `"xx"` to `TrieEngine.CONFIGURED_LANGUAGES` in `engine-trie`.
3. Optionally add an IME `<subtype>` in `res/xml/method.xml` with its label in
   `strings.xml`.
4. If the language needs extra letters on the keys, extend `Keypad.letterHints` and
   `Keypad.foldToAscii`. If it needs its own punctuation order, extend
   `Punctuation.cycleFor`.
5. Update the attribution if the source corpus is different.

The language key picks up the new language automatically: it cycles through
`availableLanguages` and then all of them together.

All configured dictionaries are parsed in `initialize()`, so each extra language adds
to the first-open load time and to memory use.
