package com.TTT.Pipeline

import com.TTT.Util.extractJson
import com.TTT.Util.findUniqueFuzzyParamRemaps
import com.TTT.Util.normalizeCompactParamKey
import com.TTT.Util.repairJsonStructural
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val SCHEMA_NORM_JSON = Json {
    ignoreUnknownKeys = true
    isLenient = true
    allowTrailingComma = true
    allowComments = true
}

private val REQUIRED_KEY_ALIASES: Map<String, Set<String>> = mapOf(
    "command" to setOf("cmd", "shellCommand", "shell_command"),
    "path" to setOf("file", "filePath", "file_path", "dir", "directory"),
    "content" to setOf("text", "body", "data")
)


/**
 * Normalizes a JSON object representing path input arguments against the target path's
 * JSON Schema (`properties` and `required`):
 * 1. Unique case/separator remap (`max_bytes` -> `maxBytes`, `start_line` -> `startLine`).
 * 2. Safe alias recovery for missing required keys (`cmd` -> `command`, `filePath` -> `path`).
 * 3. Unambiguous fuzzy remap for remaining unknown keys vs unset properties
 *    (`symbol` -> `symbolName`, `symblName` -> `symbolName`). Always fails closed on ambiguity.
 * 4. Explicit string-to-scalar coercion for `integer`, `number`, and `boolean` schema properties.
 *
 * When [schemaJson] is blank or defines no `properties`, returns [input] untouched.
 *
 * @param input Raw parsed argument object.
 * @param schemaJson Target path's JSON Schema string.
 * @param allowSuffixMatch Whether trailing whole-token (suffix) fuzzy matches are allowed
 *        (e.g., `name` -> `symbolName`). Defaults to `false` (prefix-only + tight Levenshtein).
 * @return Pair of normalized [JsonObject] and list of applied repair rule names.
 */
internal fun normalizeJsonObjectForSchema(
    input: JsonObject,
    schemaJson: String,
    allowSuffixMatch: Boolean = false
): Pair<JsonObject, List<String>>
{
    if(input.isEmpty() || schemaJson.isBlank())
    {
        return input to emptyList()
    }

    val schemaObj = extractJson<JsonObject>(schemaJson) ?: return input to emptyList()
    val properties = schemaObj["properties"] as? JsonObject ?: return input to emptyList()
    if(properties.isEmpty())
    {
        return input to emptyList()
    }

    val required = (schemaObj["required"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?: emptyList()

    val normalizedPropsIndex = properties.keys
        .groupBy { normalizeCompactParamKey(it) }

    val updated = LinkedHashMap<String, JsonElement>(input)
    val rules = LinkedHashSet<String>()

    // Step A: unique case/separator remap for unknown keys matching a single schema property.
    val initialKeys = updated.keys.toList()
    for(key in initialKeys)
    {
        if(properties.containsKey(key))
        {
            continue
        }

        val matches = normalizedPropsIndex[normalizeCompactParamKey(key)] ?: continue
        if(matches.size == 1)
        {
            val canonical = matches[0]
            if(!updated.containsKey(canonical))
            {
                val value = updated.remove(key) ?: continue
                updated[canonical] = value
                rules.add("schema_key_case_remap")
            }
        }
    }

    // Step B: safe alias recovery for missing required keys (only when alias is not itself declared).
    for(reqKey in required)
    {
        if(updated.containsKey(reqKey))
        {
            continue
        }

        val aliases = REQUIRED_KEY_ALIASES[reqKey] ?: continue
        val matchedAlias = updated.keys.firstOrNull { candidate ->
            candidate in aliases && !properties.containsKey(candidate)
        } ?: continue

        val value = updated.remove(matchedAlias) ?: continue
        updated[reqKey] = value
        rules.add("schema_required_alias_remap")
    }

    // Step C: unambiguous fuzzy remap for remaining unknown keys vs unset schema properties.
    val remainingUnknown = updated.keys.filter { !properties.containsKey(it) }
    val unsetDeclared = properties.keys.filter { !updated.containsKey(it) }
    val fuzzyRemaps = findUniqueFuzzyParamRemaps(remainingUnknown, unsetDeclared, allowSuffixMatch)
    for((fromKey, toKey) in fuzzyRemaps)
    {
        val value = updated.remove(fromKey) ?: continue
        updated[toKey] = value
        rules.add("schema_fuzzy_key_remap")
    }

    // Step D: explicit string-to-primitive coercion when schema declares integer/number/boolean.
    for(key in updated.keys.toList())
    {
        val propSchema = properties[key] as? JsonObject ?: continue
        val value = updated[key] as? JsonPrimitive ?: continue
        if(!value.isString)
        {
            continue
        }

        val declaredType = (propSchema["type"] as? JsonPrimitive)?.contentOrNull?.lowercase() ?: continue
        val coerced = coerceStringPrimitive(value.content, declaredType) ?: continue
        updated[key] = coerced
        rules.add("schema_scalar_coercion")
    }

    return JsonObject(updated) to rules.toList()
}


/**
 * String-input convenience wrapper around [normalizeJsonObjectForSchema].
 * Non-object or unparseable inputs are returned unchanged.
 *
 * @param inputJson Raw JSON string passed to a path or `SuperPath` child.
 * @param schemaJson Target path's JSON Schema string.
 * @param allowSuffixMatch Whether trailing whole-token (suffix) fuzzy matches are allowed.
 * @return Pair of normalized JSON string and list of applied repair rule names.
 */
internal fun normalizeJsonInputForSchema(
    inputJson: String,
    schemaJson: String,
    allowSuffixMatch: Boolean = false
): Pair<String, List<String>>
{
    if(inputJson.isBlank() || schemaJson.isBlank())
    {
        return inputJson to emptyList()
    }

    val trimmed = inputJson.trim()
    if(!trimmed.startsWith("{"))
    {
        return inputJson to emptyList()
    }

    val obj = runCatching {
        SCHEMA_NORM_JSON.parseToJsonElement(trimmed) as? JsonObject
    }.getOrNull() ?: runCatching {
        SCHEMA_NORM_JSON.parseToJsonElement(repairJsonStructural(trimmed)) as? JsonObject
    }.getOrNull() ?: return inputJson to emptyList()

    val (normalized, rules) = normalizeJsonObjectForSchema(obj, schemaJson, allowSuffixMatch)
    if(rules.isEmpty())
    {
        return inputJson to emptyList()
    }

    return normalized.toString() to rules
}


private fun coerceStringPrimitive(raw: String, declaredType: String): JsonPrimitive?
{
    val trimmed = raw.trim()
    return when(declaredType)
    {
        "integer" -> trimmed.toLongOrNull()?.let { JsonPrimitive(it) }
        "number" -> trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
        "boolean" -> when(trimmed.lowercase())
        {
            "true" -> JsonPrimitive(true)
            "false" -> JsonPrimitive(false)
            else -> null
        }

        else -> null
    }
}
