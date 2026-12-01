package io.github.jcastell7.modernt9.engine.trie

import java.io.File

/**
 * Dictionary words the user deleted from the suggestion strip.
 *
 * The bundled dictionaries are read-only assets, so "delete this word" for one of their
 * entries means hiding it: it is never offered, never learned and not considered known,
 * until the user saves it again. One word per line in `hidden-words.txt`, so the list can
 * be read and edited by hand like the other stores.
 */
internal class HiddenStore(private val dir: File) {

    private val words = LinkedHashSet<String>()
    private val file get() = File(dir, "hidden-words.txt")

    operator fun contains(word: String): Boolean = word in words

    fun all(): List<String> = words.sorted()

    fun load() {
        runCatching {
            if (file.exists()) file.forEachLine { line ->
                val w = line.trim()
                if (w.isNotEmpty() && !w.startsWith('#')) words += w
            }
        }
    }

    fun add(word: String): Boolean = words.add(word).also { if (it) flush() }

    fun remove(word: String): Boolean = words.remove(word).also { if (it) flush() }

    fun clear() {
        if (words.isEmpty()) return
        words.clear()
        flush()
    }

    private fun flush() {
        runCatching {
            dir.mkdirs()
            file.bufferedWriter().use { w ->
                w.write("# words hidden from suggestions — one per line\n")
                words.forEach { w.write(it); w.newLine() }
            }
        }
    }
}
