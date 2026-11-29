package com.gesture.explode.domain

import com.gesture.explode.data.PinyinIndex
import com.gesture.explode.data.SearchItem
import com.gesture.explode.data.SearchItemType
import com.gesture.explode.data.UsageRecord
import kotlin.math.ln

data class RecognitionDecision(
    val chosenChar: String,
    val updatedQuery: String,
    val candidates: List<String>
)

object SearchEngine {

    val CONFUSABLE_PAIRS: Map<String, List<String>> = mapOf(
        "t" to listOf("f", "l", "7"),
        "f" to listOf("t", "e", "p"),
        "d" to listOf("o", "a", "b"),
        "o" to listOf("d", "0", "q", "c"),
        "0" to listOf("o", "d"),
        "c" to listOf("e", "o", "g"),
        "v" to listOf("u", "y"),
        "u" to listOf("v", "n"),
        "n" to listOf("h", "m", "r"),
        "m" to listOf("n", "w"),
        "w" to listOf("m", "v"),
        "z" to listOf("2", "s"),
        "2" to listOf("z"),
        "l" to listOf("1", "i", "t"),
        "1" to listOf("l", "i"),
        "i" to listOf("l", "j", "1"),
        "s" to listOf("5", "z"),
        "5" to listOf("s"),
        "q" to listOf("9", "g"),
        "g" to listOf("9", "q", "8"),
        "9" to listOf("q", "g"),
        "8" to listOf("b", "g"),
        "b" to listOf("8", "6")
    )

    /**
     * Bidirectional handwritten lookalike equivalence:
     * - 'l', 'i', '1' can match each other (e.g. writing "ll" matches "lily")
     * - 'z', '2' can match each other
     */
    fun isFuzzyCharMatch(queryChar: Char, targetChar: Char): Boolean {
        if (queryChar == targetChar) return true
        return when (queryChar) {
            'l', 'i', '1' -> targetChar == 'l' || targetChar == 'i' || targetChar == '1'
            'z', '2' -> targetChar == 'z' || targetChar == '2'
            else -> false
        }
    }

    fun indexOfFuzzy(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        if (needle.length > haystack.length) return -1
        val maxStart = haystack.length - needle.length
        outer@ for (start in 0..maxStart) {
            for (j in needle.indices) {
                if (!isFuzzyCharMatch(needle[j], haystack[start + j])) {
                    continue@outer
                }
            }
            return start
        }
        return -1
    }

    fun startsWithFuzzy(text: String, prefix: String): Boolean {
        if (prefix.length > text.length) return false
        for (j in prefix.indices) {
            if (!isFuzzyCharMatch(prefix[j], text[j])) return false
        }
        return true
    }

    fun equalsFuzzy(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        for (j in a.indices) {
            if (!isFuzzyCharMatch(a[j], b[j])) return false
        }
        return true
    }

    private fun startsWithWordBoundaryFuzzy(text: String, query: String): Boolean {
        if (text.length <= query.length || !startsWithFuzzy(text, query)) return false
        val next = text[query.length]
        return next == ' ' || next == '(' || next == '-' || next == '（'
    }

    fun indexOfInitialMasks(masks: LongArray, query: String): Int {
        if (query.isEmpty()) return 0
        if (query.length > masks.size) return -1
        val maxStart = masks.size - query.length
        outer@ for (start in 0..maxStart) {
            for (j in query.indices) {
                val bit = PinyinIndex.charBit(query[j])
                if (bit == 0L || (masks[start + j] and bit) == 0L) {
                    continue@outer
                }
            }
            return start
        }
        return -1
    }

    /**
     * Matches full-pinyin / syllable prefixes across character slots (e.g. "dou" or "doubao" -> "豆包",
     * "zsyin" or "zhaoshang" -> "招商银行"). Returns matched slot range, or null if not matched.
     */
    fun matchSyllablePrefix(index: PinyinIndex, query: String, fuzzy: Boolean): IntRange? {
        if (query.length < 2 || index.slotCount == 0) return null
        val slots = index.syllablesBySlot
        val qLen = query.length
        val slotCount = slots.size

        for (startSlot in 0 until slotCount) {
            val visited = BooleanArray((slotCount + 1) * (qLen + 1))

            fun dfs(slot: Int, qPos: Int): Int {
                if (slot >= slotCount) return -1
                val stateIdx = slot * (qLen + 1) + qPos
                if (visited[stateIdx]) return -1
                visited[stateIdx] = true

                val remaining = qLen - qPos
                val slotSyllables = slots[slot]

                // 1. Try consuming an entire syllable or finishing as a prefix of a syllable
                for (syl in slotSyllables) {
                    if (syl.length >= remaining) {
                        if (matchesSubstring(syl, 0, query, qPos, remaining, fuzzy)) {
                            return slot
                        }
                    } else if (matchesSubstring(query, qPos, syl, 0, syl.length, fuzzy)) {
                        val endSlot = dfs(slot + 1, qPos + syl.length)
                        if (endSlot >= 0) return endSlot
                    }
                }

                // 2. Also allow matching just the 1-char initial at this slot if more query remains
                if (remaining > 1) {
                    var seenInitials = 0L
                    for (syl in slotSyllables) {
                        if (syl.isEmpty()) continue
                        val ini = syl[0]
                        val bit = PinyinIndex.charBit(ini)
                        if ((seenInitials and bit) != 0L) continue
                        seenInitials = seenInitials or bit
                        val matchesIni = if (fuzzy) isFuzzyCharMatch(query[qPos], ini) else query[qPos] == ini
                        if (matchesIni) {
                            val endSlot = dfs(slot + 1, qPos + 1)
                            if (endSlot >= 0) return endSlot
                        }
                    }
                }
                return -1
            }

            val endSlot = dfs(startSlot, 0)
            if (endSlot >= startSlot) {
                return startSlot..endSlot
            }
        }
        return null
    }

    private fun matchesSubstring(
        haystack: String,
        hStart: Int,
        needle: String,
        nStart: Int,
        len: Int,
        fuzzy: Boolean
    ): Boolean {
        if (hStart + len > haystack.length || nStart + len > needle.length) return false
        for (k in 0 until len) {
            val hChar = haystack[hStart + k]
            val nChar = needle[nStart + k]
            val ok = if (fuzzy) isFuzzyCharMatch(nChar, hChar) else nChar == hChar
            if (!ok) return false
        }
        return true
    }

    /**
     * Phone-number matching is only enabled when the query genuinely looks like a phone number:
     * - all real digits with length >= 2 (e.g. "13", "138", "8866"), OR
     * - length >= 3 composed exclusively of digits and handwritten digit-lookalikes ('l','i','z','o').
     */
    fun isPhoneQueryEligible(query: String): Boolean {
        if (query.length < 2) return false
        if (query.all { it.isDigit() }) return true
        if (query.length >= 3 && query.all { it.isDigit() || it == 'l' || it == 'i' || it == 'z' || it == 'o' }) {
            return true
        }
        return false
    }

    fun matchesTitleOrAlias(items: List<SearchItem>, testQuery: String): Boolean {
        val q = testQuery.lowercase()
        val allowPrefixAlias = q.length >= 2
        return items.any { item ->
            val aliasHit = item.aliases.any { a ->
                if (allowPrefixAlias) startsWithFuzzy(a, q) else equalsFuzzy(a, q)
            }
            aliasHit ||
                indexOfFuzzy(item.titleLower, q) != -1 ||
                indexOfInitialMasks(item.pinyinIndex.fuzzyCharMasks, q) != -1 ||
                matchSyllablePrefix(item.pinyinIndex, q, fuzzy = true) != null
        }
    }

    fun matchesPhoneNumber(items: List<SearchItem>, testQuery: String): Boolean {
        val q = testQuery.lowercase()
        if (!isPhoneQueryEligible(q)) return false
        return items.any { item ->
            item.type == SearchItemType.CONTACT && (
                indexOfFuzzy(item.subtitleLower, q) != -1 ||
                    (item.normalizedPhone.isNotEmpty() && indexOfFuzzy(item.normalizedPhone, q) != -1)
                )
        }
    }

    fun matchesAnyItem(items: List<SearchItem>, testQuery: String): Boolean {
        return matchesTitleOrAlias(items, testQuery) || matchesPhoneNumber(items, testQuery)
    }

    /**
     * Retroactively corrects digit-lookalike prefixes (e.g. "l" + "3" -> "13", "o" + "1" -> "01")
     * when the user is clearly typing a sequence of digits for a phone number or numeric code.
     */
    fun tryPromotePrefixToDigits(
        prefix: String,
        newDigit: String,
        allItems: List<SearchItem>
    ): String {
        if (prefix.isEmpty() || newDigit.length != 1 || !newDigit[0].isDigit()) {
            return prefix + newDigit
        }
        if (prefix.all { it.isDigit() }) {
            return prefix + newDigit
        }
        if (prefix.length <= 2 && !matchesTitleOrAlias(allItems, prefix + newDigit)) {
            val strictBuilder = StringBuilder()
            var allStrict = true
            for (c in prefix) {
                when (c.lowercaseChar()) {
                    in '0'..'9' -> strictBuilder.append(c)
                    'l', 'i' -> strictBuilder.append('1')
                    'z' -> strictBuilder.append('2')
                    'o' -> strictBuilder.append('0')
                    else -> {
                        allStrict = false
                        break
                    }
                }
            }
            if (allStrict) {
                return strictBuilder.append(newDigit).toString()
            }

            val broadBuilder = StringBuilder()
            var allBroad = true
            for (c in prefix) {
                when (c.lowercaseChar()) {
                    in '0'..'9' -> broadBuilder.append(c)
                    'l', 'i' -> broadBuilder.append('1')
                    'z' -> broadBuilder.append('2')
                    'o' -> broadBuilder.append('0')
                    's' -> broadBuilder.append('5')
                    'b' -> broadBuilder.append('8')
                    'q', 'g' -> broadBuilder.append('9')
                    else -> {
                        allBroad = false
                        break
                    }
                }
            }
            if (allBroad) {
                val candidateDigits = broadBuilder.append(newDigit).toString()
                if (matchesPhoneNumber(allItems, candidateDigits) || matchesTitleOrAlias(allItems, candidateDigits)) {
                    return candidateDigits
                }
            }
        }
        return prefix + newDigit
    }

    fun resolveRecognitionChoice(
        rawCandidates: List<String>,
        baseQuery: String,
        filteredItems: List<SearchItem>,
        allItems: List<SearchItem>
    ): RecognitionDecision? {
        if (rawCandidates.isEmpty()) return null
        val isPureDigitPrefix = baseQuery.isNotEmpty() && baseQuery.all { it.isDigit() }

        val chosen: String
        val newQuery: String
        val alternatePool: List<String>

        if (isPureDigitPrefix) {
            val rawDigits = rawCandidates.filter { it.length == 1 && it[0].isDigit() }
            val mappedDigits = rawCandidates.mapNotNull { ch ->
                when (ch) {
                    "l", "i" -> "1"
                    "z" -> "2"
                    "o" -> "0"
                    "s" -> "5"
                    "b" -> "8"
                    "q", "g" -> "9"
                    else -> null
                }
            }
            val digitCandidates = (rawDigits + mappedDigits).distinct()
            val topDigits = digitCandidates.take(4)

            chosen = topDigits.firstOrNull { d ->
                matchesPhoneNumber(allItems, baseQuery + d) ||
                    matchesTitleOrAlias(allItems, baseQuery + d)
            } ?: topDigits.firstOrNull() ?: rawCandidates.first()

            newQuery = baseQuery + chosen
            alternatePool = (
                digitCandidates.filter { it != chosen } +
                    rawCandidates.filter { it != chosen } +
                    CONFUSABLE_PAIRS[chosen].orEmpty()
                ).distinct().filter { it != chosen }
        } else {
            val letterBiased = rawCandidates.map { ch ->
                when (ch) {
                    "2" -> "z"
                    "1" -> "l"
                    else -> ch
                }
            }.distinct()

            val firstRaw = rawCandidates.first()
            val isStrongRank0Digit = firstRaw in setOf("3", "4", "7", "8") ||
                (firstRaw in setOf("5", "6") && (
                    baseQuery.isEmpty() ||
                        matchesPhoneNumber(
                            allItems,
                            tryPromotePrefixToDigits(baseQuery, firstRaw, allItems)
                        )
                    ))

            val topFour = letterBiased.take(4)
            val topRawDigit = rawCandidates.take(2).firstOrNull { it[0].isDigit() }

            val bestLetterHit = if (isStrongRank0Digit) {
                null
            } else {
                topFour.firstOrNull { ch ->
                    ch[0].isLetter() && matchesTitleOrAlias(filteredItems, baseQuery + ch)
                }
            }

            val promotedFromDigit = if (bestLetterHit == null && topRawDigit != null) {
                val promoted = tryPromotePrefixToDigits(baseQuery, topRawDigit, allItems)
                if (promoted != baseQuery + topRawDigit) promoted else null
            } else {
                null
            }

            when {
                isStrongRank0Digit -> {
                    chosen = firstRaw
                    newQuery = tryPromotePrefixToDigits(baseQuery, chosen, allItems)
                }
                bestLetterHit != null -> {
                    chosen = bestLetterHit
                    newQuery = baseQuery + chosen
                }
                promotedFromDigit != null -> {
                    chosen = topRawDigit!!
                    newQuery = promotedFromDigit
                }
                else -> {
                    val titleHit = letterBiased.firstOrNull { ch ->
                        matchesTitleOrAlias(filteredItems, baseQuery + ch)
                    }
                    chosen = titleHit ?: letterBiased.first()
                    newQuery = tryPromotePrefixToDigits(baseQuery, chosen, allItems)
                }
            }

            alternatePool = (
                letterBiased.filter { it != chosen } +
                    rawCandidates.filter { it != chosen } +
                    CONFUSABLE_PAIRS[chosen].orEmpty()
                ).distinct().filter { it != chosen }
        }

        val newPrefixForAlts = newQuery.dropLast(1)
        val sortedAlternates = alternatePool
            .sortedByDescending { alt ->
                val test = newPrefixForAlts + alt
                when {
                    newQuery.all { it.isDigit() } && alt[0].isDigit() && matchesPhoneNumber(allItems, test) -> 4
                    alt[0].isLetter() && matchesTitleOrAlias(allItems, test) -> 3
                    matchesTitleOrAlias(allItems, test) -> 2
                    matchesPhoneNumber(allItems, test) -> 1
                    else -> 0
                }
            }
            .take(4)

        return RecognitionDecision(
            chosenChar = chosen,
            updatedQuery = newQuery,
            candidates = sortedAlternates
        )
    }

    fun filterAndRank(
        query: String,
        allItems: List<SearchItem>,
        usageMap: Map<String, UsageRecord>,
        smartRankingEnabled: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<SearchItem> {
        if (query.isEmpty()) return allItems
        val q = query.lowercase()
        val allowPrefixAlias = q.length >= 2
        val allowPhoneSearch = isPhoneQueryEligible(q)

        return allItems.mapNotNull { item ->
            val t = item.titleLower
            val pIndex = item.pinyinIndex
            val sub = item.subtitleLower

            val tIdxPrimary = t.indexOf(q)
            val iIdxPrimary = indexOfInitialMasks(pIndex.exactCharMasks, q)
            val sylRangePrimary = matchSyllablePrefix(pIndex, q, fuzzy = false)
            val aliasExactPrimary = item.aliases.any { it == q }
            val aliasPrefixPrimary = allowPrefixAlias && item.aliases.any { it.startsWith(q) }

            val tIdxFallback = if (tIdxPrimary != -1) -1 else indexOfFuzzy(t, q)
            val iIdxFallback = if (iIdxPrimary != -1) -1 else indexOfInitialMasks(pIndex.fuzzyCharMasks, q)
            val sylRangeFallback = if (sylRangePrimary != null) null else matchSyllablePrefix(pIndex, q, fuzzy = true)
            val aliasExactFallback = !aliasExactPrimary && item.aliases.any { equalsFuzzy(it, q) }
            val aliasPrefixFallback = !aliasPrefixPrimary && allowPrefixAlias && item.aliases.any { startsWithFuzzy(it, q) }

            val subIdxPrimary = if (allowPhoneSearch && item.type == SearchItemType.CONTACT) {
                val rawIdx = sub.indexOf(q)
                if (rawIdx != -1) rawIdx else item.normalizedPhone.indexOf(q)
            } else -1
            val subIdxFallback = if (subIdxPrimary == -1 && allowPhoneSearch && item.type == SearchItemType.CONTACT) {
                val rawIdx = indexOfFuzzy(sub, q)
                if (rawIdx != -1) rawIdx else indexOfFuzzy(item.normalizedPhone, q)
            } else -1

            val isMatchPrimary = tIdxPrimary != -1 || iIdxPrimary != -1 ||
                sylRangePrimary != null || aliasExactPrimary || aliasPrefixPrimary
            val isMatchFallback = tIdxFallback != -1 || iIdxFallback != -1 ||
                sylRangeFallback != null || aliasExactFallback || aliasPrefixFallback
            val isMatchSubPrimary = subIdxPrimary != -1
            val isMatchSubFallback = subIdxFallback != -1

            if (isMatchPrimary || isMatchFallback || isMatchSubPrimary || isMatchSubFallback) {
                var baseScore: Int
                var effectiveIdx: Int
                val matchedLength = q.length
                var targetLen = t.length

                if (isMatchPrimary) {
                    val textOrInitialIdx = minNonNeg(tIdxPrimary, iIdxPrimary, sylRangePrimary?.first ?: -1)
                    effectiveIdx = if (aliasExactPrimary || aliasPrefixPrimary) 0 else textOrInitialIdx
                    val isFullInitialMatch = q.length >= 2 && iIdxPrimary == 0 && pIndex.slotCount == q.length
                    val isFullSyllableFromStart = sylRangePrimary != null && sylRangePrimary.first == 0
                    baseScore = when {
                        t == q || (isFullInitialMatch && t.length == q.length) -> 100000
                        aliasExactPrimary -> 98000
                        t.startsWith("$q ") || t.startsWith("$q(") || t.startsWith("$q-") || t.startsWith("${q}（") -> 90000
                        isFullInitialMatch -> 86000
                        isFullSyllableFromStart && sylRangePrimary!!.last == pIndex.slotCount - 1 -> 84000
                        aliasPrefixPrimary -> 76000
                        textOrInitialIdx == 0 && (iIdxPrimary == 0 || tIdxPrimary == 0 || isFullSyllableFromStart) -> 70000
                        sylRangePrimary != null -> 55000
                        else -> 40000
                    }
                } else if (isMatchFallback) {
                    val textOrInitialIdx = minNonNeg(tIdxFallback, iIdxFallback, sylRangeFallback?.first ?: -1)
                    effectiveIdx = if (aliasExactFallback || aliasPrefixFallback) 0 else textOrInitialIdx
                    val isFullInitialMatch = q.length >= 2 && iIdxFallback == 0 && pIndex.slotCount == q.length
                    val isFullSyllableFromStart = sylRangeFallback != null && sylRangeFallback.first == 0
                    baseScore = when {
                        equalsFuzzy(t, q) || (isFullInitialMatch && t.length == q.length) -> 95000
                        aliasExactFallback -> 93000
                        startsWithWordBoundaryFuzzy(t, q) -> 85000
                        isFullInitialMatch -> 81000
                        isFullSyllableFromStart && sylRangeFallback!!.last == pIndex.slotCount - 1 -> 79000
                        aliasPrefixFallback -> 71000
                        textOrInitialIdx == 0 && (iIdxFallback == 0 || tIdxFallback == 0 || isFullSyllableFromStart) -> 65000
                        sylRangeFallback != null -> 50000
                        else -> 35000
                    }
                } else {
                    effectiveIdx = if (isMatchSubPrimary) subIdxPrimary else subIdxFallback
                    baseScore = if (isMatchSubPrimary) 20000 else 15000
                    targetLen = sub.length
                }

                val ratioBonus = ((matchedLength.toFloat() / targetLen.coerceAtLeast(1).toFloat()) * 10000).toInt()
                val positionPenalty = effectiveIdx * 500
                val frecencyBonus = if (smartRankingEnabled) {
                    computeFrecencyBonus(usageMap[item.uniqueKey], nowMs)
                } else {
                    0
                }
                val finalScore = baseScore + ratioBonus - positionPenalty - targetLen + frecencyBonus

                item to finalScore
            } else {
                null
            }
        }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    fun computeFrecencyBonus(record: UsageRecord?, nowMs: Long): Int {
        if (record == null || record.count <= 0) return 0
        val ageHours = (nowMs - record.lastUsedMs).coerceAtLeast(0L) / 3_600_000.0
        val recencyWeight = when {
            ageHours < 4.0 -> 1.0
            ageHours < 24.0 -> 0.8
            ageHours < 168.0 -> 0.55
            ageHours < 720.0 -> 0.3
            else -> 0.15
        }
        return (ln(1.0 + record.count.toDouble()) * (450.0 + 850.0 * recencyWeight))
            .toInt()
            .coerceIn(0, 4500)
    }

    fun computeTitleHighlightRangeOrSet(item: SearchItem, query: String): TitleHighlight {
        if (query.isEmpty()) return TitleHighlight.None
        val lowerT = item.titleLower
        val lowerQ = query.lowercase()

        var directIdx = lowerT.indexOf(lowerQ)
        if (directIdx == -1) directIdx = indexOfFuzzy(lowerT, lowerQ)
        if (directIdx != -1) {
            return TitleHighlight.Span(directIdx, directIdx + lowerQ.length)
        }

        val pIndex = item.pinyinIndex
        var acronymIdx = indexOfInitialMasks(pIndex.exactCharMasks, lowerQ)
        if (acronymIdx == -1) acronymIdx = indexOfInitialMasks(pIndex.fuzzyCharMasks, lowerQ)
        if (acronymIdx != -1) {
            val positions = pIndex.initialPositions
            val set = HashSet<Int>(lowerQ.length)
            for (i in lowerQ.indices) {
                val posIdx = acronymIdx + i
                if (posIdx in positions.indices) {
                    set.add(positions[posIdx])
                }
            }
            return TitleHighlight.Indices(set)
        }

        val sylRange = matchSyllablePrefix(pIndex, lowerQ, fuzzy = false)
            ?: matchSyllablePrefix(pIndex, lowerQ, fuzzy = true)
        if (sylRange != null) {
            val positions = pIndex.initialPositions
            val set = HashSet<Int>(sylRange.count())
            for (slot in sylRange) {
                if (slot in positions.indices) {
                    set.add(positions[slot])
                }
            }
            return TitleHighlight.Indices(set)
        }

        val subseq = matchSubsequenceIndices(item.title, lowerQ, fuzzy = false)
            ?: matchSubsequenceIndices(item.title, lowerQ, fuzzy = true)
        if (subseq != null) {
            return TitleHighlight.Indices(subseq)
        }

        return TitleHighlight.None
    }

    private fun matchSubsequenceIndices(
        title: String,
        lowerQuery: String,
        fuzzy: Boolean
    ): Set<Int>? {
        val result = HashSet<Int>(lowerQuery.length)
        var searchStart = 0
        for (qIdx in lowerQuery.indices) {
            val targetChar = lowerQuery[qIdx]
            val remainingAfter = lowerQuery.length - 1 - qIdx
            val maxIdx = title.length - 1 - remainingAfter
            if (searchStart > maxIdx) return null

            var firstMatch = -1
            var boundaryMatch = -1
            for (tIdx in searchStart..maxIdx) {
                val c = title[tIdx]
                val lowerC = c.lowercaseChar()
                val matches = if (fuzzy) isFuzzyCharMatch(targetChar, lowerC) else targetChar == lowerC
                if (!matches) continue
                if (firstMatch == -1) firstMatch = tIdx
                val isBoundary = tIdx == 0 ||
                    !title[tIdx - 1].isLetterOrDigit() ||
                    (c.isUpperCase() && title[tIdx - 1].isLowerCase())
                if (isBoundary) {
                    if (hasRemainingSubsequence(title, tIdx + 1, lowerQuery, qIdx + 1, fuzzy)) {
                        boundaryMatch = tIdx
                        break
                    }
                }
            }

            val chosen = if (boundaryMatch != -1) boundaryMatch else firstMatch
            if (chosen == -1) return null
            result.add(chosen)
            searchStart = chosen + 1
        }
        return result
    }

    private fun hasRemainingSubsequence(
        title: String,
        titleStart: Int,
        lowerQuery: String,
        queryStart: Int,
        fuzzy: Boolean
    ): Boolean {
        var qIdx = queryStart
        var tIdx = titleStart
        while (qIdx < lowerQuery.length && tIdx < title.length) {
            val lowerC = title[tIdx].lowercaseChar()
            val matches = if (fuzzy) {
                isFuzzyCharMatch(lowerQuery[qIdx], lowerC)
            } else {
                lowerQuery[qIdx] == lowerC
            }
            if (matches) qIdx++
            tIdx++
        }
        return qIdx == lowerQuery.length
    }

    private fun minNonNeg(a: Int, b: Int, c: Int): Int {
        var best = Int.MAX_VALUE
        if (a >= 0 && a < best) best = a
        if (b >= 0 && b < best) best = b
        if (c >= 0 && c < best) best = c
        return if (best == Int.MAX_VALUE) 0 else best
    }

    sealed interface TitleHighlight {
        data object None : TitleHighlight
        data class Span(val start: Int, val endExclusive: Int) : TitleHighlight
        data class Indices(val positions: Set<Int>) : TitleHighlight
    }
}
