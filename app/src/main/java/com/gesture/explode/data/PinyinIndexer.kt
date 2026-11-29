package com.gesture.explode.data

import net.sourceforge.pinyin4j.PinyinHelper

/**
 * Immutable phonetic & acronym index for a searchable title.
 *
 * Uses 36-bit Long masks per initial slot ('a'..'z' in bits 0..25, '0'..'9' in bits 26..35)
 * so every pronunciation of polyphonic Chinese characters (e.g. 行 -> x/h, 乐 -> l/y)
 * matches in O(1) bitwise checks without heap allocations during search.
 */
class PinyinIndex(
    val primaryInitials: String,
    val initialPositions: IntArray,
    val exactCharMasks: LongArray,
    val fuzzyCharMasks: LongArray,
    val syllablesBySlot: List<List<String>>
) {
    val slotCount: Int get() = initialPositions.size

    companion object {
        private val FUZZY_L_I_1 = charBit('l') or charBit('i') or charBit('1')
        private val FUZZY_Z_2 = charBit('z') or charBit('2')

        fun charBit(c: Char): Long = when (c) {
            in 'a'..'z' -> 1L shl (c - 'a')
            in '0'..'9' -> 1L shl (26 + (c - '0'))
            else -> 0L
        }

        private fun expandFuzzyMask(exactMask: Long): Long {
            var fuzzy = exactMask
            if ((exactMask and FUZZY_L_I_1) != 0L) fuzzy = fuzzy or FUZZY_L_I_1
            if ((exactMask and FUZZY_Z_2) != 0L) fuzzy = fuzzy or FUZZY_Z_2
            return fuzzy
        }

        private fun normalizeRawPinyin(raw: String): String {
            val sb = StringBuilder(raw.length)
            for (i in raw.indices) {
                val ch = raw[i].lowercaseChar()
                when {
                    ch in 'a'..'z' -> sb.append(ch)
                    ch == ':' && sb.isNotEmpty() && sb[sb.length - 1] == 'u' -> {
                        sb.setCharAt(sb.length - 1, 'v')
                    }
                }
            }
            return sb.toString()
        }

        fun build(text: String): PinyinIndex {
            val primary = StringBuilder()
            val positions = mutableListOf<Int>()
            val exactMasks = mutableListOf<Long>()
            val fuzzyMasks = mutableListOf<Long>()
            val syllables = mutableListOf<List<String>>()

            var isNewWord = true
            var prevWasLower = false

            var i = 0
            while (i < text.length) {
                val c = text[i]
                val pinyinArray: Array<String>? = PinyinHelper.toHanyuPinyinStringArray(c)
                if (!pinyinArray.isNullOrEmpty()) {
                    val slotSyllables = LinkedHashSet<String>(pinyinArray.size)
                    var exactMask = 0L
                    var firstInitial: Char? = null

                    for (raw in pinyinArray) {
                        val syl = normalizeRawPinyin(raw)
                        if (syl.isNotEmpty()) {
                            slotSyllables.add(syl)
                            val ini = syl[0]
                            if (firstInitial == null) firstInitial = ini
                            exactMask = exactMask or charBit(ini)
                        }
                    }

                    if (firstInitial != null) {
                        primary.append(firstInitial)
                        positions.add(i)
                        exactMasks.add(exactMask)
                        fuzzyMasks.add(expandFuzzyMask(exactMask))
                        syllables.add(slotSyllables.toList())
                    }
                    isNewWord = false
                    prevWasLower = false
                    i++
                } else if (c.isLetterOrDigit()) {
                    val lower = c.lowercaseChar()
                    val isCamelCaseBoundary = c.isUpperCase() && prevWasLower
                    if (isNewWord || isCamelCaseBoundary) {
                        // Collect the whole word/CamelCase segment as a syllable token
                        val segBuilder = StringBuilder()
                        segBuilder.append(lower)
                        var j = i + 1
                        while (j < text.length) {
                            val next = text[j]
                            if (!next.isLetterOrDigit()) break
                            if (PinyinHelper.toHanyuPinyinStringArray(next) != null) break
                            val nextCamel = next.isUpperCase() && text[j - 1].isLowerCase()
                            if (nextCamel) break
                            segBuilder.append(next.lowercaseChar())
                            j++
                        }

                        val mask = charBit(lower)
                        primary.append(lower)
                        positions.add(i)
                        exactMasks.add(mask)
                        fuzzyMasks.add(expandFuzzyMask(mask))
                        syllables.add(listOf(segBuilder.toString()))

                        isNewWord = false
                        prevWasLower = text[j - 1].isLowerCase()
                        i = j
                    } else {
                        prevWasLower = c.isLowerCase()
                        i++
                    }
                } else {
                    isNewWord = true
                    prevWasLower = false
                    i++
                }
            }

            return PinyinIndex(
                primaryInitials = primary.toString(),
                initialPositions = positions.toIntArray(),
                exactCharMasks = exactMasks.toLongArray(),
                fuzzyCharMasks = fuzzyMasks.toLongArray(),
                syllablesBySlot = syllables
            )
        }
    }
}
