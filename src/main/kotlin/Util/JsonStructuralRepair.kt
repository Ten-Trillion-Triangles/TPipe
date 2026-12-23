package com.TTT.Util

import kotlinx.serialization.json.Json

/**
 * Structured diagnostic describing why a JSON payload failed to parse.
 *
 * @property message Parser error message (without echoing large raw payloads).
 * @property offset Zero-based character offset where parsing failed, if reported by the parser.
 * @property line One-based line number corresponding to [offset], if available.
 * @property column One-based column number corresponding to [offset], if available.
 * @property totalLength Total character length of the input string.
 * @property tailPreview Last few non-whitespace characters of the input for truncation triage.
 * @property likelyTruncated True when the string literal or container stack remained unclosed at EOF.
 */
data class JsonParseDiagnostic(
    val message: String,
    val offset: Int?,
    val line: Int?,
    val column: Int?,
    val totalLength: Int,
    val tailPreview: String,
    val likelyTruncated: Boolean
)

private val OFFSET_REGEX = Regex("""at (?:offset|index) (\d+)""")
private val FOLLOWING_PROPERTY_KEY_REGEX = Regex("""^\s*,\s*"(?:\\.|[^"\\])*"\s*:""")

private val DIAGNOSTIC_JSON = Json {
    ignoreUnknownKeys = true
    isLenient = true
    allowTrailingComma = true
    allowComments = true
}


/**
 * Runs a lenient JSON parse attempt on [input] and returns a [JsonParseDiagnostic]
 * summarizing where and why parsing failed, including whether the payload appears
 * truncated versus structurally malformed.
 *
 * @param input Raw text that failed to deserialize.
 * @param json JSON parser configuration to diagnose against.
 * @return A [JsonParseDiagnostic] describing the failure.
 */
internal fun diagnoseJsonParseFailure(
    input: String,
    json: Json = DIAGNOSTIC_JSON
): JsonParseDiagnostic
{
    val trimmedEnd = input.trimEnd()
    val tailPreview = trimmedEnd.takeLast(32)
    val truncated = isUnclosedAtEof(input)

    val errorMessage = try
    {
        json.parseToJsonElement(input)
        "Valid JSON syntax, but payload did not match the expected dispatch schema"
    }

    catch(e: Exception)
    {
        e.message?.lineSequence()?.firstOrNull()?.take(300) ?: (e::class.simpleName ?: "JSON parse error")
    }

    val offset = OFFSET_REGEX.find(errorMessage)?.groupValues?.get(1)?.toIntOrNull()
        ?.coerceIn(0, input.length)
    val (line, column) = if(offset != null)
    {
        computeLineAndColumn(input, offset)
    }

    else
    {
        null to null
    }

    return JsonParseDiagnostic(
        message = errorMessage,
        offset = offset,
        line = line,
        column = column,
        totalLength = input.length,
        tailPreview = tailPreview,
        likelyTruncated = truncated
    )
}


/**
 * Computes 1-based `(line, column)` for character [offset] within [text].
 */
private fun computeLineAndColumn(text: String, offset: Int): Pair<Int, Int>
{
    var line = 1
    var column = 1
    val limit = offset.coerceIn(0, text.length)
    for(i in 0 until limit)
    {
        if(text[i] == '\n')
        {
            line++
            column = 1
        }

        else
        {
            column++
        }
    }

    return line to column
}


/**
 * Returns true when a string-aware container scan reaches EOF with either an
 * unclosed string literal or unclosed `{` / `[` container.
 */
internal fun isUnclosedAtEof(input: String): Boolean
{
    var inString = false
    var escaped = false
    val stack = ArrayDeque<Char>()

    for(ch in input)
    {
        if(inString)
        {
            when
            {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }

            continue
        }

        when(ch)
        {
            '"' -> inString = true
            '{' -> stack.addLast('{')
            '[' -> stack.addLast('[')
            '}' -> if(stack.lastOrNull() == '{') stack.removeLast()
            ']' -> if(stack.lastOrNull() == '[') stack.removeLast()
        }
    }

    return inString || stack.isNotEmpty()
}


/**
 * String-aware structural JSON repair for malformed LLM outputs.
 *
 * Unlike regex-only repair, this routine never mutates characters inside quoted string
 * literals (except escaping raw unescaped RFC-8259 control characters). It safely:
 * 1. Decodes HTML entities only when the entire payload is HTML-encoded (e.g. `{&quot;...}`).
 * 2. Fixes trailing/duplicate commas, empty `: ,`/`: }` values, and unquoted keys/values
 *    strictly outside string literals.
 * 3. Removes spurious extra closing braces followed immediately by `,"<key>":` when the
 *    enclosing container is an array element or the root object.
 * 4. Closes unclosed string literals and unwinds open `{`/`[` containers in exact LIFO order.
 *
 * @param input Raw possibly-malformed JSON string.
 * @return Structurally repaired JSON string.
 */
fun repairJsonStructural(input: String): String
{
    var work = input.trim()
    if(work.isEmpty())
    {
        return work
    }

    // Decode HTML entities only when the outer JSON delimiters themselves are HTML-encoded
    // (or the input contains &quot; with zero raw double quotes). This preserves legitimate
    // HTML entities like &quot; inside normal JSON string literals.
    if(isHtmlEncodedJson(work))
    {
        work = decodeHtmlEntities(work)
    }

    val start = findFirstJsonStart(work)
    if(start > 0)
    {
        work = work.substring(start)
    }

    val sanitized = sanitizeJsonOutsideStrings(work)
    val braceRepaired = repairExtraClosingBraces(sanitized)
    return completeStructureStackAware(braceRepaired)
}


/**
 * Detects payloads whose JSON syntax quotes themselves were HTML-entity encoded.
 */
private fun isHtmlEncodedJson(text: String): Boolean
{
    val trimmed = text.trimStart()
    if(trimmed.startsWith("{&quot;") || trimmed.startsWith("[&quot;"))
    {
        return true
    }

    return trimmed.contains("&quot;") && !trimmed.contains('"')
}


/**
 * Decodes standard HTML entities for whole-payload HTML-encoded JSON.
 */
private fun decodeHtmlEntities(text: String): String = text
    .replace("&quot;", "\"")
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&#39;", "'")


/**
 * Finds the index of the first `{` or `[` outside text preamble.
 */
private fun findFirstJsonStart(text: String): Int
{
    for(i in text.indices)
    {
        val ch = text[i]
        if(ch == '{' || ch == '[')
        {
            return i
        }
    }

    return -1
}


/**
 * Single-pass string-aware sanitizer that escapes raw RFC-8259 control characters inside
 * string literals and repairs trailing commas, duplicate commas, empty values, and unquoted
 * keys/values strictly outside string literals.
 */
private fun sanitizeJsonOutsideStrings(input: String): String
{
    val out = StringBuilder(input.length + 32)
    var i = 0
    var inString = false
    var escaped = false
    var expectingKey = false
    var expectingValue = false
    val stack = ArrayDeque<Char>()

    while(i < input.length)
    {
        val ch = input[i]

        if(inString)
        {
            when
            {
                escaped ->
                {
                    out.append(ch)
                    escaped = false
                }

                ch == '\\' ->
                {
                    out.append(ch)
                    escaped = true
                }

                ch == '"' ->
                {
                    out.append(ch)
                    inString = false
                }

                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\t' -> out.append("\\t")
                ch.code < 0x20 -> out.append("\\u%04x".format(ch.code))
                else -> out.append(ch)
            }

            i++
            continue
        }

        when
        {
            ch.isWhitespace() ->
            {
                out.append(ch)
                i++
            }

            ch == '"' ->
            {
                out.append(ch)
                inString = true
                expectingKey = false
                expectingValue = false
                i++
            }

            ch == '{' ->
            {
                out.append(ch)
                stack.addLast('{')
                expectingKey = true
                expectingValue = false
                i++
            }

            ch == '[' ->
            {
                out.append(ch)
                stack.addLast('[')
                expectingKey = false
                expectingValue = true
                i++
            }

            ch == '}' || ch == ']' ->
            {
                if(expectingValue && lastNonWhitespaceChar(out) == ':')
                {
                    out.append("null")
                }

                stripTrailingCommas(out)
                out.append(ch)
                if(ch == '}' && stack.lastOrNull() == '{')
                {
                    stack.removeLast()
                }

                else if(ch == ']' && stack.lastOrNull() == '[')
                {
                    stack.removeLast()
                }

                expectingKey = false
                expectingValue = false
                i++
            }

            ch == ',' ->
            {
                val last = lastNonWhitespaceChar(out)
                if(last == ':')
                {
                    out.append("null")
                }

                if(last != ',' && last != '{' && last != '[' && last != null)
                {
                    out.append(',')
                }

                expectingKey = stack.lastOrNull() == '{'
                expectingValue = stack.lastOrNull() == '['
                i++
            }

            ch == ':' ->
            {
                out.append(':')
                expectingKey = false
                expectingValue = true
                i++
            }

            expectingKey && isKeyStartChar(ch) ->
            {
                val keyStart = i
                while(i < input.length && input[i] != ':' && input[i] != ',' && input[i] != '}' && input[i] != '\n')
                {
                    i++
                }

                val key = input.substring(keyStart, i).trim()
                if(i < input.length && input[i] == ':' && key.isNotEmpty())
                {
                    out.append('"').append(escapeJsonStringContent(key)).append('"')
                }

                else
                {
                    out.append(input.substring(keyStart, i))
                }

                expectingKey = false
            }

            expectingValue ->
            {
                val valStart = i
                while(i < input.length && input[i] != ',' && input[i] != '}' && input[i] != ']' && input[i] != '\n')
                {
                    i++
                }

                val rawVal = input.substring(valStart, i)
                val trimmedVal = rawVal.trim()
                if(trimmedVal.isEmpty() || isJsonLiteralOrNumber(trimmedVal))
                {
                    out.append(rawVal)
                }

                else
                {
                    val leadingWs = rawVal.takeWhile { it.isWhitespace() }
                    val trailingWs = rawVal.takeLastWhile { it.isWhitespace() }
                    out.append(leadingWs)
                        .append('"')
                        .append(escapeJsonStringContent(trimmedVal))
                        .append('"')
                        .append(trailingWs)
                }

                expectingValue = false
            }

            else ->
            {
                out.append(ch)
                i++
            }
        }
    }

    return out.toString()
}


/**
 * Removes redundant extra closing braces (`}`) that prematurely close an array-element
 * object or the root object immediately before a sibling JSON property key (`,"key":`).
 *
 * For example, repairs:
 * - `{"paths":[{"pathName":"x","inputData":{...}},"pathSelectionRationale":"r"}]}`
 *   into `{"paths":[{"pathName":"x","inputData":{...},"pathSelectionRationale":"r"}]}`.
 * - `{"paths":[...}]},"batchRationale":"r"}`
 *   into `{"paths":[...],"batchRationale":"r"}`.
 *
 * @param input JSON candidate text to inspect.
 * @return Text with unambiguous premature closing braces removed.
 */
fun repairExtraClosingBraces(input: String): String
{
    val out = StringBuilder(input.length)
    var inString = false
    var escaped = false
    val stack = ArrayDeque<Char>()

    for(i in input.indices)
    {
        val ch = input[i]

        if(inString)
        {
            out.append(ch)
            when
            {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }

            continue
        }

        when(ch)
        {
            '"' ->
            {
                inString = true
                out.append(ch)
            }

            '{' ->
            {
                stack.addLast('{')
                out.append(ch)
            }

            '[' ->
            {
                stack.addLast('[')
                out.append(ch)
            }

            ']' ->
            {
                if(stack.lastOrNull() == '[')
                {
                    stack.removeLast()
                }

                out.append(ch)
            }

            '}' ->
            {
                if(stack.lastOrNull() == '{')
                {
                    val parent = if(stack.size >= 2) stack[stack.size - 2] else null
                    val atIllegalPropertyBoundary = parent == '[' || parent == null
                    if(atIllegalPropertyBoundary && hasFollowingPropertyKey(input, i + 1))
                    {
                        // Drop the premature closing brace and keep the current object open.
                        continue
                    }

                    stack.removeLast()
                }

                out.append(ch)
            }

            else -> out.append(ch)
        }
    }

    return out.toString()
}


/**
 * Returns true if the text starting at [startIndex] begins with optional whitespace,
 * a comma, a quoted JSON string key, and a colon (`,"key":`).
 */
private fun hasFollowingPropertyKey(text: String, startIndex: Int): Boolean
{
    if(startIndex >= text.length)
    {
        return false
    }

    val sliceEnd = minOf(text.length, startIndex + 256)
    return FOLLOWING_PROPERTY_KEY_REGEX.containsMatchIn(text.substring(startIndex, sliceEnd))
}


/**
 * Closes an unclosed string literal (if any), trims dangling commas/colons, and closes
 * all open `{` / `[` containers in exact LIFO nesting order.
 *
 * Unlike naive character counting, brackets and quotes inside string literals and
 * backslash-escaped quotes (`\"`) are ignored.
 *
 * @param input Possibly-truncated JSON text.
 * @return Balanced JSON string with containers closed in LIFO order.
 */
fun completeStructureStackAware(input: String): String
{
    val trimmed = input.trim()
    if(trimmed.isEmpty())
    {
        return trimmed
    }

    val out = StringBuilder(trimmed.length + 16)
    var inString = false
    var escaped = false
    val stack = ArrayDeque<Char>()

    for(ch in trimmed)
    {
        out.append(ch)
        if(inString)
        {
            when
            {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }

            continue
        }

        when(ch)
        {
            '"' -> inString = true
            '{' -> stack.addLast('{')
            '[' -> stack.addLast('[')
            '}' -> if(stack.lastOrNull() == '{') stack.removeLast()
            ']' -> if(stack.lastOrNull() == '[') stack.removeLast()
        }
    }

    if(inString)
    {
        // Avoid escaping the closing quote when truncated immediately after a backslash.
        if(escaped && out.isNotEmpty())
        {
            out.deleteCharAt(out.length - 1)
        }

        out.append('"')
    }

    stripTrailingWhitespace(out)
    stripTrailingCommas(out)
    if(lastNonWhitespaceChar(out) == ':')
    {
        out.append("null")
    }

    while(stack.isNotEmpty())
    {
        when(stack.removeLast())
        {
            '{' -> out.append('}')
            '[' -> out.append(']')
        }
    }

    return out.toString()
}


private fun isKeyStartChar(ch: Char): Boolean = ch.isLetter() || ch == '_'


private fun isJsonLiteralOrNumber(value: String): Boolean =
    value == "true" ||
        value == "false" ||
        value == "null" ||
        JSON_NUMBER_REGEX.matches(value)


private val JSON_NUMBER_REGEX = Regex("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")


private fun escapeJsonStringContent(value: String): String
{
    val sb = StringBuilder(value.length)
    for(ch in value)
    {
        when(ch)
        {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if(ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
        }
    }

    return sb.toString()
}


private fun lastNonWhitespaceChar(sb: StringBuilder): Char?
{
    for(i in sb.length - 1 downTo 0)
    {
        if(!sb[i].isWhitespace())
        {
            return sb[i]
        }
    }

    return null
}


private fun stripTrailingWhitespace(sb: StringBuilder)
{
    while(sb.isNotEmpty() && sb[sb.length - 1].isWhitespace())
    {
        sb.deleteCharAt(sb.length - 1)
    }
}


private fun stripTrailingCommas(sb: StringBuilder)
{
    while(sb.isNotEmpty())
    {
        val last = sb[sb.length - 1]
        if(last == ',' || last.isWhitespace())
        {
            if(last == ',')
            {
                sb.deleteCharAt(sb.length - 1)
            }

            else
            {
                var idx = sb.length - 1
                while(idx >= 0 && sb[idx].isWhitespace())
                {
                    idx--
                }

                if(idx >= 0 && sb[idx] == ',')
                {
                    sb.deleteCharAt(idx)
                }

                else
                {
                    return
                }
            }
        }

        else
        {
            return
        }
    }
}
