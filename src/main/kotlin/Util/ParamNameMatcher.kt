package com.TTT.Util

private val PARAM_KEY_STRIP_REGEX = Regex("""[._\-\s]+""")
private val PARAM_TOKEN_SPLIT_REGEX = Regex("""[._\-\s]+""")
private val CAMEL_BOUNDARY_REGEX = Regex("""(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])""")

private const val MIN_FUZZY_KEY_LENGTH = 3


/**
 * Computes the Levenshtein edit distance between two strings.
 *
 * @param a First string to compare.
 * @param b Second string to compare.
 * @return Minimum number of single-character insertions, deletions, or substitutions.
 */
fun levenshteinDistance(a: String, b: String): Int
{
    if(a == b)
    {
        return 0
    }

    if(a.isEmpty())
    {
        return b.length
    }

    if(b.isEmpty())
    {
        return a.length
    }

    val prev = IntArray(b.length + 1) { it }
    val curr = IntArray(b.length + 1)
    for(i in 1..a.length)
    {
        curr[0] = i
        for(j in 1..b.length)
        {
            val cost = if(a[i - 1] == b[j - 1]) 0 else 1
            curr[j] = minOf(
                prev[j] + 1,
                curr[j - 1] + 1,
                prev[j - 1] + cost
            )
        }

        curr.copyInto(prev)
    }

    return prev[b.length]
}


/**
 * Normalizes a parameter name by lowercasing and stripping separator characters
 * (`.`, `_`, `-`, whitespace) for unambiguous case/separator comparison.
 *
 * @param key Parameter identifier to normalize.
 * @return Compact lowercase key with separators removed.
 */
fun normalizeCompactParamKey(key: String): String =
    key.lowercase().replace(PARAM_KEY_STRIP_REGEX, "")


/**
 * Splits a parameter identifier into lowercase word tokens across separator characters
 * and camelCase / acronym boundaries (e.g., `symbolName` -> `["symbol", "name"]`,
 * `XMLParser` -> `["xml", "parser"]`, `max_bytes` -> `["max", "bytes"]`).
 *
 * @param name Identifier to tokenize.
 * @return Ordered list of non-blank lowercase tokens.
 */
fun splitIdentifierTokens(name: String): List<String>
{
    if(name.isBlank())
    {
        return emptyList()
    }

    return name.split(PARAM_TOKEN_SPLIT_REGEX)
        .flatMap { segment ->
            if(segment.isBlank()) emptyList() else segment.split(CAMEL_BOUNDARY_REGEX)
        }
        .map { it.lowercase() }
        .filter { it.isNotBlank() }
}


/**
 * Computes optimal string alignment (restricted Damerau-Levenshtein) distance so
 * single adjacent transpositions (e.g., `qurey` -> `query`) count as distance 1.
 */
private fun transpositionEditDistance(a: String, b: String): Int
{
    if(a == b)
    {
        return 0
    }

    if(a.isEmpty())
    {
        return b.length
    }

    if(b.isEmpty())
    {
        return a.length
    }

    val dp = Array(a.length + 1) { IntArray(b.length + 1) }
    for(i in 0..a.length)
    {
        dp[i][0] = i
    }

    for(j in 0..b.length)
    {
        dp[0][j] = j
    }

    for(i in 1..a.length)
    {
        for(j in 1..b.length)
        {
            val cost = if(a[i - 1] == b[j - 1]) 0 else 1
            var best = minOf(
                dp[i - 1][j] + 1,
                dp[i][j - 1] + 1,
                dp[i - 1][j - 1] + cost
            )
            if(i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1])
            {
                best = minOf(best, dp[i - 2][j - 2] + 1)
            }

            dp[i][j] = best
        }
    }

    return dp[a.length][b.length]
}


/**
 * Returns the maximum permitted edit distance for tight typo-level parameter matching.
 * Short keys (`<= 3` chars) never qualify via edit distance to avoid false remaps.
 */
private fun maxTightEditDistance(maxLen: Int): Int = when
{
    maxLen <= 3 -> 0
    maxLen <= 6 -> 1
    maxLen <= 12 -> 2
    else -> maxLen / 4
}


/**
 * Determines whether [rawKey] is a safe fuzzy match for [candidate].
 *
 * Matches when either:
 * 1. The compact keys are within the tight Levenshtein threshold, or
 * 2. All lowercase tokens of [rawKey] form a whole-token prefix of [candidate]
 *    (e.g., `symbol` -> `symbolName`), or a whole-token suffix when [allowSuffixMatch]
 *    is `true` (e.g., `name` -> `symbolName`).
 *
 * @param rawKey Caller-supplied unknown parameter name.
 * @param candidate Declared unset parameter name.
 * @param allowSuffixMatch Whether trailing whole-token matches are permitted.
 * @return True if [candidate] qualifies as a fuzzy match for [rawKey].
 */
fun isFuzzyParamMatch(
    rawKey: String,
    candidate: String,
    allowSuffixMatch: Boolean = false
): Boolean
{
    val normKey = normalizeCompactParamKey(rawKey)
    val normTarget = normalizeCompactParamKey(candidate)
    if(normKey.length < MIN_FUZZY_KEY_LENGTH || normTarget.length < MIN_FUZZY_KEY_LENGTH)
    {
        return false
    }

    if(normKey == normTarget)
    {
        return true
    }

    val maxLen = maxOf(normKey.length, normTarget.length)
    val allowedDist = maxTightEditDistance(maxLen)
    if(allowedDist > 0 && transpositionEditDistance(normKey, normTarget) <= allowedDist)
    {
        return true
    }

    val keyTokens = splitIdentifierTokens(rawKey)
    val targetTokens = splitIdentifierTokens(candidate)
    if(keyTokens.isNotEmpty() && keyTokens.size < targetTokens.size)
    {
        if(targetTokens.take(keyTokens.size) == keyTokens)
        {
            return true
        }

        if(allowSuffixMatch && targetTokens.takeLast(keyTokens.size) == keyTokens)
        {
            return true
        }
    }

    return false
}


/**
 * Computes unambiguous fuzzy parameter-name remappings from [unknownKeys] to
 * [unsetDeclaredParams].
 *
 * A remapping `unknownKey -> target` is emitted **only** when:
 * - [unknownKey] matches **exactly one** candidate in [unsetDeclaredParams], AND
 * - No other key in [unknownKeys] also matches that same `target` (reverse-collision guard).
 *
 * Always fails closed on ambiguity — never prefers one candidate over another.
 *
 * @param unknownKeys Caller-supplied keys absent from the declared parameter set.
 * @param unsetDeclaredParams Declared parameter names not already present in the input.
 * @param allowSuffixMatch When `true`, trailing whole-token matches (e.g., `name` -> `symbolName`)
 *        are allowed alongside prefix whole-token and tight Levenshtein matches. When `false`,
 *        only prefix whole-token and tight Levenshtein matches are considered.
 * @return Ordered map of `unknownKey -> canonicalDeclaredName` for unambiguous matches only.
 */
fun findUniqueFuzzyParamRemaps(
    unknownKeys: Collection<String>,
    unsetDeclaredParams: Collection<String>,
    allowSuffixMatch: Boolean = false
): Map<String, String>
{
    if(unknownKeys.isEmpty() || unsetDeclaredParams.isEmpty())
    {
        return emptyMap()
    }

    val uniqueUnknown = unknownKeys.distinct()
    val uniqueTargets = unsetDeclaredParams.distinct()

    val matchesByKey = LinkedHashMap<String, List<String>>()
    val claimantsByTarget = LinkedHashMap<String, Int>()

    for(unknownKey in uniqueUnknown)
    {
        val matches = uniqueTargets.filter { candidate ->
            isFuzzyParamMatch(unknownKey, candidate, allowSuffixMatch)
        }

        matchesByKey[unknownKey] = matches
        for(target in matches)
        {
            claimantsByTarget[target] = (claimantsByTarget[target] ?: 0) + 1
        }
    }

    val remaps = LinkedHashMap<String, String>()
    for((unknownKey, matches) in matchesByKey)
    {
        if(matches.size == 1)
        {
            val target = matches[0]
            if(claimantsByTarget[target] == 1)
            {
                remaps[unknownKey] = target
            }
        }
    }

    return remaps
}


/**
 * Suggests up to [maxSuggestions] declared parameter names closest to [unknownKey]
 * for diagnostic error messages when automatic remapping fails or is ambiguous.
 *
 * @param unknownKey Unexpected caller-supplied parameter name.
 * @param declaredParams Declared parameter names to rank against.
 * @param maxSuggestions Maximum number of suggestions to return.
 * @return Ranked list of closest declared parameter names.
 */
fun suggestSimilarParamNames(
    unknownKey: String,
    declaredParams: Collection<String>,
    maxSuggestions: Int = 3
): List<String>
{
    val normKey = normalizeCompactParamKey(unknownKey)
    if(normKey.isBlank() || declaredParams.isEmpty() || maxSuggestions <= 0)
    {
        return emptyList()
    }

    val maxAllowedDist = maxOf(2, normKey.length / 2)
    return declaredParams
        .distinct()
        .map { candidate ->
            val normTarget = normalizeCompactParamKey(candidate)
            val dist = levenshteinDistance(normKey, normTarget)
            val fuzzy = isFuzzyParamMatch(unknownKey, candidate, allowSuffixMatch = true)
            val sharesPrefix = normKey.length >= 3 && normTarget.length >= 3 &&
                (normTarget.startsWith(normKey.take(3)) || normKey.startsWith(normTarget.take(3)))
            Triple(candidate, dist, fuzzy || sharesPrefix)
        }
        .filter { (_, dist, close) -> dist <= maxAllowedDist || close }
        .sortedWith(compareBy<Triple<String, Int, Boolean>> { it.second }.thenByDescending { it.third }.thenBy { it.first })
        .take(maxSuggestions)
        .map { it.first }
}
