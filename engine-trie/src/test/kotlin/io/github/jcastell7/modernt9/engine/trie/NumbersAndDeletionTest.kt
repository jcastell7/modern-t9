package io.github.jcastell7.modernt9.engine.trie

import io.github.jcastell7.modernt9.engine.CandidateSource
import io.github.jcastell7.modernt9.engine.EditorContext
import io.github.jcastell7.modernt9.engine.EngineResources
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Literal digits in a composition, the full exact-length list, learning only known
 * words, and deleting a word from the suggestion strip.
 */
class NumbersAndDeletionTest {

    private lateinit var tmp: File

    // 227: bar, cap, car, abs — plus many heavier longer words sharing the prefix.
    private val dictionary = buildString {
        append("the\t90000\nhello\t50000\ngood\t40000\nmorning\t30000\n")
        append("car\t9000\ncap\t8000\nbar\t300\nabs\t200\nacs\t100\n")
        // Thirty heavy completions of "227", so a 12-slot strip would push "bar" out.
        for (i in 0 until 30) append("bas").append("e".repeat(i + 1)).append("\t").append(80000 - i).append('\n')
    }

    private fun engine() = TrieEngine(object : EngineResources {
        override fun openAsset(path: String): InputStream? =
            if (path == "dict/en.txt") ByteArrayInputStream(dictionary.toByteArray()) else null
        override fun dataDir(): File = tmp
        override val languageTag = "en"
    }).apply { initialize(); startSession(EditorContext()) }

    private fun TrieEngine.type(keys: String) = keys.forEach { onDigit(it) }
    private fun TrieEngine.texts() = composition().candidates.map { it.text }

    @Before fun setUp() {
        tmp = File.createTempFile("t9numbers", "").apply { delete(); mkdirs() }
    }

    // ---- every exact-length word is offered ------------------------------------

    @Test fun `every word of the typed length is on the strip`() {
        val e = engine()
        e.type("227")
        assertTrue(e.texts().containsAll(listOf("car", "cap", "bar", "abs", "acs")))
    }

    @Test fun `some completions are still offered alongside many exact words`() {
        val e = engine()
        e.type("227")
        assertTrue(e.composition().candidates.count { it.source == CandidateSource.COMPLETION } >= 1)
    }

    // ---- literal digits -----------------------------------------------------------

    @Test fun `a number composes from literal digits, 0 and 1 included`() {
        val e = engine()
        "12305".forEach { e.onLiteralDigit(it) }
        assertEquals("12305", e.composition().composing)
        assertEquals("12305", e.commitInline())
    }

    @Test fun `a saved number is predicted from its first digits`() {
        val e = engine()
        e.userDictionary.addPhrase("1234567")
        "123".forEach { e.onLiteralDigit(it) }
        assertTrue(e.texts().contains("1234567"))
    }

    @Test fun `a saved number made of 2-9 is also reached by plain key taps`() {
        val e = engine()
        e.userDictionary.addPhrase("23456")
        e.type("234")
        assertTrue(e.texts().contains("23456"))
    }

    @Test fun `a phrase starting with a digit is reachable`() {
        val e = engine()
        e.userDictionary.addPhrase("2fa@x.com")
        e.onLiteralDigit('2'); e.type("32")                // 2, f, a
        assertTrue(e.texts().contains("2fa@x.com"))
    }

    @Test fun `a literal digit does not match a letter on the same key`() {
        val e = engine()
        e.userDictionary.addPhrase("abc")                  // 222, letters
        "222".forEach { e.onLiteralDigit(it) }
        assertFalse(e.texts().contains("abc"))
    }

    @Test fun `letters before a literal digit are frozen as shown`() {
        val e = engine()
        e.type("43556")                                    // hello
        assertEquals("hello", e.composition().composing)
        e.onLiteralDigit('2')
        assertEquals("hello2", e.composition().composing)
    }

    @Test fun `an alphanumeric phrase continues after the frozen letters`() {
        val e = engine()
        e.userDictionary.addPhrase("hello2you")
        e.type("43556"); e.onLiteralDigit('2')
        assertTrue(e.texts().contains("hello2you"))
    }

    @Test fun `backspace removes a literal digit`() {
        val e = engine()
        e.type("4663"); e.onLiteralDigit('7')
        e.onBackspace()
        assertEquals("good", e.composition().composing)
    }

    @Test fun `a mixed token can be re-edited`() {
        val e = engine()
        val c = e.resumeEditing("abc123")!!
        assertEquals("abc123", c.composing)
        assertFalse(e.resumeEditing("user@mail.com") != null)
    }

    // ---- tokens that start with "@" ----------------------------------------------

    @Test fun `the at key starts a composition`() {
        val e = engine()
        e.onSymbolKey()
        assertEquals("@", e.composition().composing)
    }

    @Test fun `a saved handle is offered from the at key and its letters`() {
        val e = engine()
        e.userDictionary.addPhrase("@juan")
        e.onSymbolKey(); e.type("58")
        assertEquals("@juan", e.texts().first())
    }

    @Test fun `a saved phrase is not offered with the at sign glued on`() {
        val e = engine()
        e.userDictionary.addPhrase("juan@mail.com")
        e.onSymbolKey(); e.type("58")
        assertFalse(e.texts().any { it.startsWith("@juan@") })
    }

    @Test fun `a hashtag is offered from the hash and its letters`() {
        val e = engine()
        e.userDictionary.addPhrase("#trabajo")
        e.userDictionary.addPhrase("@trabajo")
        e.startWithSymbol('#'); e.type("87")
        assertEquals("#trabajo", e.texts().first())
        assertFalse("an @ handle must not answer a #", e.texts().contains("@trabajo"))
    }

    @Test fun `a phone number is offered from the plus and its digits`() {
        val e = engine()
        e.userDictionary.addPhrase("+15551234")
        e.startWithSymbol('+'); "155".forEach { e.onLiteralDigit(it) }
        assertEquals("+15551234", e.texts().first())
        assertEquals("+155", e.composition().composing)
    }

    @Test fun `an unsaved hashtag gets its word predicted`() {
        val e = engine()
        e.startWithSymbol('#'); e.type("4663")
        assertEquals("#good", e.composition().composing)
    }

    @Test fun `a symbol cannot start a token while composing`() {
        val e = engine()
        e.type("4663")
        assertEquals(null, e.startWithSymbol('#'))
    }

    @Test fun `an unsaved handle still gets its word predicted`() {
        val e = engine()
        e.onSymbolKey(); e.type("43556")
        assertEquals("@hello", e.composition().composing)
        assertEquals("@hello", e.commitInline())
    }

    @Test fun `choosing a handle teaches the word, not the symbol`() {
        val e = engine()
        e.onSymbolKey(); e.type("4663")
        e.commitInline()
        assertTrue(e.userDictionary.contains("good"))
    }

    @Test fun `backspace removes the at sign last`() {
        val e = engine()
        e.onSymbolKey(); e.type("4")
        e.onBackspace()
        assertEquals("@", e.composition().composing)
        e.onBackspace()
        assertTrue(e.composition().isEmpty)
    }

    @Test fun `a phrase still continues past the at key`() {
        val e = engine()
        e.userDictionary.addPhrase("juan@mail.com")
        e.type("5826"); e.onSymbolKey()
        assertTrue(e.texts().contains("juan@mail.com"))
    }

    // ---- editing inside a word --------------------------------------------------

    @Test fun `a key typed inside a re-opened word keeps the other letters`() {
        val e = engine()
        e.resumeEditing("hello", caretOffset = 2)
        e.onDigit('8')                                     // t, u or v after "he"
        assertEquals("hetllo", e.composition().composing)
        assertEquals(3, e.composition().cursor)
    }

    @Test fun `deleting inside a re-opened word keeps the other letters`() {
        val e = engine()
        e.resumeEditing("hello", caretOffset = 3)
        e.onBackspace()
        assertEquals("helo", e.composition().composing)
    }

    @Test fun `a dictionary word still matches after an edit`() {
        val e = engine()
        e.resumeEditing("goo", caretOffset = 3)            // completing "good"
        e.onDigit('3')
        assertEquals("good", e.composition().composing)
    }

    @Test fun `the left strip offers the letters of the key at the caret`() {
        val e = engine()
        e.resumeEditing("hello", caretOffset = 2)
        e.onDigit('8')
        assertEquals(listOf("t", "u", "v"), e.lastKeyLetters().take(3))
    }

    @Test fun `the left strip chooses the letter typed into a word`() {
        val e = engine()
        e.resumeEditing("hello", caretOffset = 2)
        e.onDigit('8')
        e.lockLetter("v")
        assertEquals("hevllo", e.composition().composing)
    }

    @Test fun `alternatives are still offered for an unmodified re-opened word`() {
        val e = engine()
        e.resumeEditing("car")
        assertTrue(e.texts().containsAll(listOf("car", "bar", "cap")))
        assertEquals("car", e.composition().composing)
    }

    // ---- learning only what is known --------------------------------------------

    @Test fun `a dictionary word is learned on commit`() {
        val e = engine()
        e.learn("bar")
        assertTrue(e.userDictionary.contains("bar"))
    }

    @Test fun `an unknown word is not learned and records no bigram`() {
        val e = engine()
        e.learn("good"); e.learn("zzkx"); e.learn("morning")
        assertFalse(e.userDictionary.contains("zzkx"))
        e.learn("good")
        assertTrue("good -> zzkx must not be predicted", e.predictNextWord().none { it.text == "zzkx" })
    }

    @Test fun `known words still build bigrams`() {
        val e = engine()
        e.learn("good"); e.learn("morning")
        e.learn("good")
        assertEquals("morning", e.predictNextWord().first().text)
    }

    // ---- deleting from the strip -----------------------------------------------

    @Test fun `deleting a dictionary word hides it`() {
        val e = engine()
        assertTrue(e.userDictionary.delete("bar"))
        e.type("227")
        assertFalse(e.texts().contains("bar"))
        assertFalse(e.isKnown("bar"))
        assertEquals(listOf("bar"), e.userDictionary.hidden())
    }

    @Test fun `a hidden word is not learned`() {
        val e = engine()
        e.userDictionary.delete("bar")
        e.learn("bar")
        assertFalse(e.userDictionary.contains("bar"))
    }

    @Test fun `hiding survives a restart`() {
        engine().userDictionary.delete("bar")
        val e = engine()
        e.type("227")
        assertFalse(e.texts().contains("bar"))
    }

    @Test fun `saving a hidden word again restores it`() {
        val e = engine()
        e.userDictionary.delete("bar")
        e.userDictionary.addPhrase("bar")
        e.type("227")
        assertTrue(e.texts().contains("bar"))
        assertTrue(e.userDictionary.hidden().isEmpty())
    }

    @Test fun `restore brings a hidden word back`() {
        val e = engine()
        e.userDictionary.delete("bar")
        assertTrue(e.userDictionary.restore("bar"))
        e.type("227")
        assertTrue(e.texts().contains("bar"))
    }

    @Test fun `deleting a saved phrase removes it`() {
        val e = engine()
        e.userDictionary.addPhrase("user@mail.com")
        assertTrue(e.userDictionary.delete("user@mail.com"))
        assertTrue(e.userDictionary.phrases().isEmpty())
        assertTrue(e.userDictionary.hidden().isEmpty())
    }

    @Test fun `deleting a saved word forgets it without hiding anything`() {
        val e = engine()
        e.userDictionary.add("tomasito")
        assertTrue(e.userDictionary.delete("tomasito"))
        assertFalse(e.userDictionary.contains("tomasito"))
        assertTrue(e.userDictionary.hidden().isEmpty())
    }

    @Test fun `deleting an unknown string changes nothing`() {
        assertFalse(engine().userDictionary.delete("qqqq"))
    }
}
