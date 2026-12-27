package com.listen.samebeat.data.lyrics

import android.os.Build
import java.text.Normalizer

/**
 * Offline, zero-dependency lyrics romanization engine supporting API 26+ (Android 8.1+):
 *  - Detects whether lyrics contain any non-Latin script (Bengali, Devanagari/Hindi, Urdu/Arabic,
 *    Punjabi/Gurmukhi, Tamil, Telugu, Japanese, Korean, Cyrillic, etc.).
 *  - On Android 10+ (API 29+): uses `android.icu.text.Transliterator` (`Any-Latin; NFD; [:Nonspacing Mark:] Remove; NFC`)
 *    for universal coverage of ALL non-Latin scripts, with clean phonetic post-processing.
 *  - On Android 8.1–9 (API 26–28) & JVM unit tests: uses a built-in pure-Kotlin phonetic
 *    transliterator covering Bengali (`\u0980`–`\u09FF`) and Devanagari/Hindi (`\u0900`–`\u097F`).
 *  - Applied strictly at display time so Room DB always stores the untouched original script.
 */
object LyricsRomanizer {

    private val NONSPACING_MARKS_REGEX = Regex("\\p{Mn}+")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")

    private val icuTransliterator: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                android.icu.text.Transliterator.getInstance(
                    "Any-Latin; NFD; [:Nonspacing Mark:] Remove; NFC"
                )
            }.recoverCatching {
                android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII")
            }.getOrNull()
        } else {
            null
        }
    }

    /**
     * Returns true if [text] contains any letter from a non-Latin writing system
     * (Bengali, Devanagari, Arabic/Urdu, Gurmukhi, Tamil, Telugu, CJK, Kana, Hangul, Cyrillic, etc.).
     */
    fun containsNonLatinScript(text: String): Boolean {
        if (text.isBlank()) return false
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            val isLatin = (cp in 0x0041..0x005A) || // A-Z
                (cp in 0x0061..0x007A) ||           // a-z
                (cp in 0x00C0..0x024F) ||           // Latin-1 Supplement + Extended-A/B
                (cp in 0x1E00..0x1EFF)              // Latin Extended Additional
            if (!isLatin) return true
        }
        return false
    }

    fun containsNonLatinScript(lyrics: TrackLyrics): Boolean {
        return if (lyrics.isSynced) {
            lyrics.syncedLines.any { containsNonLatinScript(it.text) }
        } else {
            containsNonLatinScript(lyrics.plainText)
        }
    }

    /**
     * Romanizes synced lines at display time while keeping the EXACT original `.lrc` timestamps.
     */
    fun romanizeSyncedLines(lines: List<LyricLine>): List<LyricLine> {
        return lines.map { line ->
            if (containsNonLatinScript(line.text)) {
                line.copy(
                    text = romanizeText(line.text),
                    words = line.words.map { w -> w.copy(text = romanizeText(w.text)) }
                )
            } else {
                line
            }
        }
    }

    /**
     * Offline transliteration of any non-Latin text into readable Latin/English pronunciation.
     */
    fun romanizeText(text: String): String {
        if (text.isBlank() || !containsNonLatinScript(text)) return text

        // 1. Android 10+ (API 29+): Universal built-in ICU Transliterator for ALL scripts
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val translit = icuTransliterator
            if (translit != null) {
                val icuOut = runCatching {
                    (translit as android.icu.text.Transliterator).transliterate(text)
                }.getOrNull()
                if (!icuOut.isNullOrBlank()) {
                    return polishRomanizedOutput(icuOut)
                }
            }
        }

        // 2. API 26–28 (Android 8.1–9) & JVM fallback: pure-Kotlin phonetic Bengali + Devanagari engine
        return romanizeFallbackOffline(text)
    }

    /**
     * Pure-Kotlin offline fallback transliterator for Bengali (`\u0980`–`\u09FF`) and
     * Devanagari/Hindi (`\u0900`–`\u097F`). Exposed internally for direct unit testing.
     */
    internal fun romanizeFallbackOffline(text: String): String {
        val out = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                isBengaliChar(ch) -> {
                    val start = i
                    while (i < text.length && isBengaliChar(text[i])) i++
                    out.append(transliterateBengaliWord(text.substring(start, i)))
                }
                isDevanagariChar(ch) -> {
                    val start = i
                    while (i < text.length && isDevanagariChar(text[i])) i++
                    out.append(transliterateDevanagariWord(text.substring(start, i)))
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return polishRomanizedOutput(out.toString())
    }

    private fun polishRomanizedOutput(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val stripped = NONSPACING_MARKS_REGEX.replace(decomposed, "")
        return Normalizer.normalize(stripped, Normalizer.Form.NFC)
            .replace('ʹ', '\'')
            .replace('ʼ', '\'')
            .replace('ʻ', '\'')
            .replace("'", "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    // -------------------------------------------------------------------------
    // Bengali (\u0980 - \u09FF) Phonetic Transliterator (API 26–28 fallback)
    // -------------------------------------------------------------------------

    private fun isBengaliChar(c: Char): Boolean = c in '\u0980'..'\u09FF'

    private val BENGALI_VOWELS = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i",
        'উ' to "u", 'ঊ' to "u", 'ঋ' to "ri",
        'এ' to "e", 'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou"
    )

    private val BENGALI_MATRAS = mapOf(
        'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u",
        'ৃ' to "ri", 'ে' to "e", 'ৈ' to "oi", 'ো' to "o", 'ৌ' to "ou"
    )

    private val BENGALI_CONSONANTS = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "chh", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "ph", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l",
        'শ' to "sh", 'ষ' to "sh", 'স' to "s", 'হ' to "h",
        '\u09DC' to "r", '\u09DD' to "rh", '\u09DF' to "y", 'ৎ' to "t"
    )

    private val BENGALI_SIGNS = mapOf(
        'ং' to "ng", 'ঃ' to "h", 'ঁ' to "n",
        '০' to "0", '১' to "1", '২' to "2", '৩' to "3", '৪' to "4",
        '৫' to "5", '৬' to "6", '৭' to "7", '৮' to "8", '৯' to "9",
        '।' to "."
    )

    private fun transliterateBengaliWord(word: String): String {
        val sb = StringBuilder(word.length * 2)
        var i = 0
        while (i < word.length) {
            val c = word[i]
            val next = word.getOrNull(i + 1)

            // Handle decomposed nukta combinations (ড+় -> r, ঢ+় -> rh, য+় -> y)
            if (next == '়') {
                val combined = when (c) {
                    'ড' -> "r"
                    'ঢ' -> "rh"
                    'য' -> "y"
                    else -> null
                }
                if (combined != null) {
                    sb.append(combined)
                    i += 2
                    val after = word.getOrNull(i)
                    if (after != null && after in BENGALI_MATRAS) {
                        sb.append(BENGALI_MATRAS[after])
                        i++
                    } else if (after == '্') {
                        i++
                    } else if (after != null && after !in BENGALI_SIGNS) {
                        sb.append('o')
                    }
                    continue
                }
            }

            when {
                c in BENGALI_VOWELS -> {
                    sb.append(BENGALI_VOWELS[c])
                    i++
                }
                c in BENGALI_CONSONANTS -> {
                    sb.append(BENGALI_CONSONANTS[c])
                    val after = word.getOrNull(i + 1)
                    when {
                        after == '্' -> {
                            // Virama / hasanta suppresses inherent vowel
                            i += 2
                        }
                        after != null && after in BENGALI_MATRAS -> {
                            sb.append(BENGALI_MATRAS[after])
                            i += 2
                        }
                        else -> {
                            // Add inherent 'o' mid-word, omit at word end (e.g. আমার -> amar)
                            val isLastInWord = (i == word.lastIndex) ||
                                (after != null && after in BENGALI_SIGNS && i + 1 == word.lastIndex)
                            if (!isLastInWord && c != 'ৎ') {
                                sb.append('o')
                            }
                            i++
                        }
                    }
                }
                c in BENGALI_MATRAS -> {
                    sb.append(BENGALI_MATRAS[c])
                    i++
                }
                c in BENGALI_SIGNS -> {
                    sb.append(BENGALI_SIGNS[c])
                    i++
                }
                c == '্' || c == '়' -> i++
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }

    // -------------------------------------------------------------------------
    // Devanagari / Hindi (\u0900 - \u097F) Phonetic Transliterator (API 26–28 fallback)
    // -------------------------------------------------------------------------

    private fun isDevanagariChar(c: Char): Boolean = c in '\u0900'..'\u097F'

    private val DEVANAGARI_VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        'ऑ' to "o", 'ऍ' to "e"
    )

    private val DEVANAGARI_MATRAS = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "oo",
        'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        'ॉ' to "o", 'ॅ' to "e"
    )

    private val DEVANAGARI_CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh", '\u095B' to "z",
        '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f", 'ळ' to "l"
    )

    private val DEVANAGARI_SIGNS = mapOf(
        'ं' to "n", 'ँ' to "n", 'ः' to "h",
        '०' to "0", '१' to "1", '२' to "2", '३' to "3", '४' to "4",
        '५' to "5", '६' to "6", '७' to "7", '८' to "8", '९' to "9",
        '।' to ".", '॥' to "."
    )

    private fun transliterateDevanagariWord(word: String): String {
        val sb = StringBuilder(word.length * 2)
        var i = 0
        while (i < word.length) {
            val c = word[i]
            val next = word.getOrNull(i + 1)

            // Handle decomposed nukta consonants (ज+़ -> z, फ+़ -> f, क+़ -> q, ड+़ -> r, etc.)
            if (next == '़') {
                val combined = when (c) {
                    'क' -> "q"
                    'ख' -> "kh"
                    'ग' -> "gh"
                    'ज' -> "z"
                    'ड' -> "r"
                    'ढ' -> "rh"
                    'फ' -> "f"
                    else -> null
                }
                if (combined != null) {
                    sb.append(combined)
                    i += 2
                    val after = word.getOrNull(i)
                    if (after != null && after in DEVANAGARI_MATRAS) {
                        sb.append(DEVANAGARI_MATRAS[after])
                        i++
                    } else if (after == '्') {
                        i++
                    } else if (after != null && after !in DEVANAGARI_SIGNS) {
                        sb.append('a')
                    }
                    continue
                }
            }

            when {
                c in DEVANAGARI_VOWELS -> {
                    sb.append(DEVANAGARI_VOWELS[c])
                    i++
                }
                c in DEVANAGARI_CONSONANTS -> {
                    sb.append(DEVANAGARI_CONSONANTS[c])
                    val after = word.getOrNull(i + 1)
                    when {
                        after == '्' -> {
                            // Halant suppresses inherent schwa 'a'
                            i += 2
                        }
                        after != null && after in DEVANAGARI_MATRAS -> {
                            sb.append(DEVANAGARI_MATRAS[after])
                            i += 2
                        }
                        else -> {
                            val isLastInWord = (i == word.lastIndex) ||
                                (after != null && after in DEVANAGARI_SIGNS && i + 1 == word.lastIndex)
                            if (!isLastInWord) {
                                sb.append('a')
                            }
                            i++
                        }
                    }
                }
                c in DEVANAGARI_MATRAS -> {
                    sb.append(DEVANAGARI_MATRAS[c])
                    i++
                }
                c in DEVANAGARI_SIGNS -> {
                    sb.append(DEVANAGARI_SIGNS[c])
                    i++
                }
                c == '्' || c == '़' -> i++
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }
}
