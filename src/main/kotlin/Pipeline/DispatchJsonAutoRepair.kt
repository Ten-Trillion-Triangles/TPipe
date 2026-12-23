package com.TTT.Pipeline

import com.TTT.Pipe.MultimodalContent
import com.TTT.Util.JsonParseDiagnostic
import com.TTT.Util.diagnoseJsonParseFailure
import com.TTT.Util.extractAllJsonObjectsInOrder
import com.TTT.Util.repairExtraClosingBraces
import com.TTT.Util.repairJsonStructural
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

private val DISPATCH_REPAIR_JSON = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    allowTrailingComma = true
    allowComments = true
    decodeEnumsCaseInsensitive = true
}

private val ROOT_PATHS_ALIASES = listOf("tool_calls", "calls", "actions")
private val ENTRY_PATH_NAME_ALIASES = listOf("name", "tool", "path")
private val ENTRY_INPUT_DATA_ALIASES = listOf("args", "arguments", "parameters", "input")

private val KNOWN_ENTRY_KEYS = setOf(
    "pathName",
    "pathSchema",
    "pathSelectionRationale",
    "gatewayRequest",
    "inputData"
)

private val TOOL_CALL_TAG_REGEX = Regex(
    """<tool_call\b[^>]*>([\s\S]*?)</tool_call\s*>""",
    RegexOption.IGNORE_CASE
)


/**
 * Result of parsing dispatch output with deterministic auto-repair metadata.
 */
internal sealed interface DispatchParseResult<out T>
{
    /** Successful parse (with [repairsApplied] empty when the output needed no recovery). */
    data class Success<T>(
        val value: T,
        val repairsApplied: List<String> = emptyList()
    ) : DispatchParseResult<T>

    /** Unrecoverable parse failure carrying the exact [diagnostic] for LLM retry prompts. */
    data class Failure(
        val diagnostic: JsonParseDiagnostic
    ) : DispatchParseResult<Nothing>
}


/**
 * Parses MultiPath dispatch output into a [PathRequestList] using an ordered deterministic
 * recovery ladder before falling back to an LLM repair retry:
 * 1. Direct document-order extraction (merging multiple valid `PathRequestList` blocks in order).
 * 2. Extra closing brace repair (e.g. `}},"pathSelectionRationale"` or `}]},"batchRationale"`).
 * 3. Root/entry key alias normalization, stringified `inputData` unwrapping, and flattened-arg folding.
 * 4. Bare JSON path array recovery.
 * 5. DSML XML tool-call recovery and `<tool_call>` wrapper recovery.
 *
 * Bare single-object `PathRequest` payloads are intentionally rejected in MultiPath mode.
 *
 * @param content Raw dispatch agent response content.
 * @return [DispatchParseResult.Success] with applied repair rules, or [DispatchParseResult.Failure].
 */
internal fun PumpStation.parseDispatchOutputMultiDetailed(content: MultimodalContent): DispatchParseResult<PathRequestList>
{
    val raw = content.text
    if(raw.isBlank())
    {
        return DispatchParseResult.Failure(diagnoseJsonParseFailure(raw))
    }

    val candidatePasses = mutableListOf<Pair<String, List<String>>>()
    val braceRepaired = repairExtraClosingBraces(raw)
    if(braceRepaired != raw)
    {
        // Prefer the brace-repaired text first so root-level stray '}' (e.g. `}]},"batchRationale":...`)
        // does not silently truncate batchRationale during boundary extraction.
        candidatePasses.add(braceRepaired to listOf("extra_closing_brace"))
    }

    candidatePasses.add(raw to emptyList())

    for((sourceText, baseRules) in candidatePasses)
    {
        val elements = runCatching { extractAllJsonObjectsInOrder(sourceText) }.getOrDefault(emptyList())
        val extracted = tryExtractMultiPathLists(elements, baseRules)
        if(extracted != null)
        {
            return extracted
        }

        val bareArray = tryExtractBarePathArray(elements, baseRules)
        if(bareArray != null)
        {
            return bareArray
        }
    }

    if(raw.contains("DSML"))
    {
        val recovered = parseDsmlDispatchRequests(raw)
        if(recovered.isNotEmpty())
        {
            return DispatchParseResult.Success(
                value = PathRequestList(
                    paths = recovered,
                    batchRationale = "Recovered from DSML tool-call markup"
                ),
                repairsApplied = listOf("dsml_recovery")
            )
        }
    }

    if(raw.contains("<tool_call", ignoreCase = true))
    {
        val recovered = tryExtractToolCallTags(raw)
        if(recovered.isNotEmpty())
        {
            return DispatchParseResult.Success(
                value = PathRequestList(
                    paths = recovered,
                    batchRationale = "Recovered from tool_call tags"
                ),
                repairsApplied = listOf("tool_call_tag_recovery")
            )
        }
    }

    return DispatchParseResult.Failure(diagnoseJsonParseFailure(raw))
}


/**
 * Parses SinglePath dispatch output into a [PathRequest] using deterministic structural
 * repair, alias/inputData normalization, DSML fallback, and `<tool_call>` fallback.
 *
 * Preserves the explicit empty `pathName` contract (`{"pathName": ""}`) so callers can
 * emit an `UnknownPath`/empty-name hint to history instead of triggering JSON repair.
 *
 * @param content Raw dispatch agent response content.
 * @return [DispatchParseResult.Success] with applied repair rules, or [DispatchParseResult.Failure].
 */
internal fun PumpStation.parseDispatchOutputDetailed(content: MultimodalContent): DispatchParseResult<PathRequest>
{
    val raw = content.text
    if(raw.isBlank())
    {
        return DispatchParseResult.Failure(diagnoseJsonParseFailure(raw))
    }

    val hasExplicitPathName = raw.contains("\"pathName\"")
    val candidatePasses = mutableListOf<Pair<String, List<String>>>()
    val braceRepaired = repairExtraClosingBraces(raw)
    if(braceRepaired != raw)
    {
        candidatePasses.add(braceRepaired to listOf("extra_closing_brace"))
    }

    candidatePasses.add(raw to emptyList())

    for((sourceText, baseRules) in candidatePasses)
    {
        val elements = runCatching { extractAllJsonObjectsInOrder(sourceText) }.getOrDefault(emptyList())
        for(element in elements)
        {
            val obj = element as? JsonObject ?: continue
            val (normalized, entryRules) = normalizePathRequestObject(obj)
            val parsed = runCatching {
                DISPATCH_REPAIR_JSON.decodeFromJsonElement<PathRequest>(normalized)
            }.getOrNull() ?: continue

            val rules = (baseRules + entryRules).distinct()
            if(parsed.pathName.isNotBlank())
            {
                return DispatchParseResult.Success(parsed, rules)
            }

            if(hasExplicitPathName && obj.containsKey("pathName"))
            {
                return DispatchParseResult.Success(parsed, rules)
            }
        }
    }

    if(raw.contains("DSML"))
    {
        val first = parseDsmlDispatchRequests(raw).firstOrNull()
        if(first != null)
        {
            return DispatchParseResult.Success(first, listOf("dsml_recovery"))
        }
    }

    if(raw.contains("<tool_call", ignoreCase = true))
    {
        val first = tryExtractToolCallTags(raw).firstOrNull()
        if(first != null)
        {
            return DispatchParseResult.Success(first, listOf("tool_call_tag_recovery"))
        }
    }

    return DispatchParseResult.Failure(diagnoseJsonParseFailure(raw))
}


/**
 * Attempts to decode one or more `PathRequestList` objects in document order,
 * merging multiple valid batches into a single ordered [PathRequestList].
 */
private fun tryExtractMultiPathLists(
    elements: List<JsonElement>,
    baseRules: List<String>
): DispatchParseResult.Success<PathRequestList>?
{
    val decodedLists = mutableListOf<PathRequestList>()
    val rules = LinkedHashSet<String>()
    rules.addAll(baseRules)

    for(element in elements)
    {
        val obj = element as? JsonObject ?: continue
        val (pathsArray, rootRules) = extractPathsArrayFromRoot(obj) ?: continue
        if(pathsArray.isEmpty())
        {
            continue
        }

        val parsedEntries = mutableListOf<PathRequest>()
        for(item in pathsArray)
        {
            val itemObj = item as? JsonObject ?: continue
            val (normalizedItem, entryRules) = normalizePathRequestObject(itemObj)
            val request = runCatching {
                DISPATCH_REPAIR_JSON.decodeFromJsonElement<PathRequest>(normalizedItem)
            }.getOrNull() ?: continue

            if(request.pathName.isNotBlank())
            {
                parsedEntries.add(request)
                rules.addAll(entryRules)
            }
        }

        if(parsedEntries.isNotEmpty())
        {
            rules.addAll(rootRules)
            val rationale = (obj["batchRationale"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            decodedLists.add(PathRequestList(paths = parsedEntries, batchRationale = rationale))
        }
    }

    if(decodedLists.isEmpty())
    {
        return null
    }

    if(decodedLists.size == 1)
    {
        return DispatchParseResult.Success(decodedLists[0], rules.toList())
    }

    rules.add("merged_concatenated_batches")
    val mergedPaths = decodedLists.flatMap { it.paths }
    val mergedRationale = decodedLists
        .mapNotNull { it.batchRationale?.takeIf { r -> r.isNotBlank() } }
        .distinct()
        .joinToString(" | ")
        .ifBlank { null }

    return DispatchParseResult.Success(
        value = PathRequestList(paths = mergedPaths, batchRationale = mergedRationale),
        repairsApplied = rules.toList()
    )
}


/**
 * Extracts a `paths` array from a root object, falling back to recognized aliases
 * (`tool_calls`, `calls`, `actions`). Never accepts bare single-object `PathRequest`s.
 */
private fun extractPathsArrayFromRoot(obj: JsonObject): Pair<JsonArray, List<String>>?
{
    val direct = obj["paths"] as? JsonArray
    if(direct != null)
    {
        return direct to emptyList()
    }

    for(alias in ROOT_PATHS_ALIASES)
    {
        val aliased = obj[alias] as? JsonArray
        if(aliased != null)
        {
            return aliased to listOf("alias_paths_array")
        }
    }

    return null
}


/**
 * Recovers a bare JSON array of path-request objects (e.g. `[{"pathName":"..."}]`),
 * applying per-entry normalization while rejecting non-dispatch arrays.
 */
private fun tryExtractBarePathArray(
    elements: List<JsonElement>,
    baseRules: List<String>
): DispatchParseResult.Success<PathRequestList>?
{
    for(element in elements)
    {
        val array = element as? JsonArray ?: continue
        if(array.isEmpty())
        {
            continue
        }

        val entryRules = LinkedHashSet<String>()
        val recovered = mutableListOf<PathRequest>()
        var allDispatchObjects = true

        for(item in array)
        {
            val obj = item as? JsonObject
            if(obj == null)
            {
                allDispatchObjects = false
                break
            }

            val (normalized, itemRules) = normalizePathRequestObject(obj)
            val name = (normalized["pathName"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if(name.isNullOrBlank())
            {
                allDispatchObjects = false
                break
            }

            val request = runCatching {
                DISPATCH_REPAIR_JSON.decodeFromJsonElement<PathRequest>(normalized)
            }.getOrNull()
            if(request == null)
            {
                allDispatchObjects = false
                break
            }

            recovered.add(request)
            entryRules.addAll(itemRules)
        }

        if(allDispatchObjects && recovered.isNotEmpty())
        {
            val allRules = (baseRules + listOf("bare_json_array") + entryRules).distinct()
            return DispatchParseResult.Success(
                value = PathRequestList(
                    paths = recovered,
                    batchRationale = "Recovered from bare JSON path array"
                ),
                repairsApplied = allRules
            )
        }
    }

    return null
}


/**
 * Normalizes a single path-request [JsonObject]:
 * - Promotes `name` / `tool` / `path` to `pathName` when `pathName` is absent.
 * - Promotes `args` / `arguments` / `parameters` / `input` to `inputData` when absent.
 * - Unwraps stringified JSON object values stored in `inputData`.
 * - Folds flattened sibling argument keys into `inputData` when `inputData` is missing or empty.
 */
internal fun normalizePathRequestObject(raw: JsonObject): Pair<JsonObject, List<String>>
{
    val rules = mutableListOf<String>()
    val map = LinkedHashMap<String, JsonElement>(raw)
    val consumedKeys = LinkedHashSet<String>(KNOWN_ENTRY_KEYS)

    if(!map.containsKey("pathName"))
    {
        for(alias in ENTRY_PATH_NAME_ALIASES)
        {
            val candidate = map[alias]
            if(candidate is JsonPrimitive && candidate.isString && candidate.content.isNotBlank())
            {
                map["pathName"] = candidate
                consumedKeys.add(alias)
                rules.add("alias_path_name")
                break
            }
        }
    }

    if(!map.containsKey("inputData"))
    {
        for(alias in ENTRY_INPUT_DATA_ALIASES)
        {
            val candidate = map[alias]
            if(candidate != null)
            {
                map["inputData"] = candidate
                consumedKeys.add(alias)
                rules.add("alias_input_data")
                break
            }
        }
    }

    val existingInput = map["inputData"]
    if(existingInput is JsonPrimitive && existingInput.isString)
    {
        val parsed = tryParseJsonObjectString(existingInput.content)
        if(parsed != null)
        {
            map["inputData"] = parsed
            rules.add("unwrapped_stringified_input_data")
        }
    }

    val resolvedInput = map["inputData"] as? JsonObject
    val isInputEmpty = resolvedInput == null || resolvedInput.isEmpty()
    if(isInputEmpty)
    {
        val extras = raw.filterKeys { key -> key !in consumedKeys }
        if(extras.isNotEmpty())
        {
            map["inputData"] = buildJsonObject {
                for((k, v) in extras)
                {
                    put(k, v)
                }
            }
            rules.add("folded_flattened_args")
        }
    }

    return JsonObject(map) to rules
}


/**
 * Parses a JSON-encoded object string (with string-aware structural repair fallback).
 */
internal fun tryParseJsonObjectString(text: String): JsonObject?
{
    val trimmed = text.trim()
    if(!trimmed.startsWith("{"))
    {
        return null
    }

    runCatching {
        DISPATCH_REPAIR_JSON.parseToJsonElement(trimmed) as? JsonObject
    }.getOrNull()?.let { return it }

    return runCatching {
        DISPATCH_REPAIR_JSON.parseToJsonElement(repairJsonStructural(trimmed)) as? JsonObject
    }.getOrNull()
}


/**
 * Recovers [PathRequest] items wrapped in `<tool_call>{...}</tool_call>` XML tags.
 */
private fun tryExtractToolCallTags(text: String): List<PathRequest>
{
    val requests = mutableListOf<PathRequest>()
    for(match in TOOL_CALL_TAG_REGEX.findAll(text))
    {
        val body = match.groupValues[1].trim()
        val obj = tryParseJsonObjectString(body) ?: continue
        val (normalized, _) = normalizePathRequestObject(obj)
        val parsed = runCatching {
            DISPATCH_REPAIR_JSON.decodeFromJsonElement<PathRequest>(normalized)
        }.getOrNull() ?: continue

        if(parsed.pathName.isNotBlank())
        {
            requests.add(parsed)
        }
    }

    return requests
}
