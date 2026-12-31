package com.TTT.Pipeline

import com.TTT.Util.extractJson
import com.TTT.Util.repairJsonStructural
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

import kotlinx.serialization.json.decodeFromJsonElement

private val DSML_INVOKE_REGEX = Regex(
    """<[｜|]\s*DSML\s*[｜|]\s*invoke\b[^>]*\bname\s*=\s*"([^"]+)"[^>]*>([\s\S]*?)</[｜|]\s*DSML\s*[｜|]\s*invoke\s*>"""
)

private val DSML_PARAM_REGEX = Regex(
    """<[｜|]\s*DSML\s*[｜|]\s*parameter\b[^>]*\bname\s*=\s*"([^"]+)"([^>]*)>([\s\S]*?)</[｜|]\s*DSML\s*[｜|]\s*parameter\s*>"""
)

private val DSML_STRING_ATTR_REGEX = Regex("""\bstring\s*=\s*"(true|false)"""", RegexOption.IGNORE_CASE)

private val DSML_NUMBER_REGEX = Regex("""-?\d+(?:\.\d+)?""")

private val STRUCTURED_PARAM_NAMES = setOf("paths", "inputData", "args", "arguments", "parameters", "input")

private val DIRECT_INPUT_WRAPPER_ALIASES = listOf("args", "arguments", "parameters", "input")

private val DSML_LENIENT_JSON = Json {
    ignoreUnknownKeys = true
    isLenient = true
    allowTrailingComma = true
    allowComments = true
}


/**
 * Recovers [PathRequest] entries from DeepSeek DSML XML tool-call markup (`<｜DSML｜ invoke ...>`).
 *
 * @param text Raw dispatch output text.
 * @return Ordered list of recovered [PathRequest] items, or an empty list when no DSML invocations are found.
 */
internal fun parseDsmlDispatchRequests(text: String): List<PathRequest>
{
    if(!text.contains("DSML"))
    {
        return emptyList()
    }

    val requests = mutableListOf<PathRequest>()
    for(invokeMatch in DSML_INVOKE_REGEX.findAll(text))
    {
        val invokeName = invokeMatch.groupValues[1].trim()
        val invokeBody = invokeMatch.groupValues[2]
        if(invokeName.isEmpty())
        {
            continue
        }

        val params = linkedMapOf<String, JsonElement>()
        for(paramMatch in DSML_PARAM_REGEX.findAll(invokeBody))
        {
            val paramName = paramMatch.groupValues[1].trim()
            val attrs = paramMatch.groupValues[2]
            val rawValue = paramMatch.groupValues[3]
            if(paramName.isEmpty())
            {
                continue
            }

            params[paramName] = parseDsmlParamValue(paramName, attrs, rawValue)
        }

        val pathsParam = params["paths"]
        if(pathsParam is JsonArray)
        {
            for(item in pathsParam)
            {
                val itemObj = item as? JsonObject ?: continue
                val (normalizedItem, _) = normalizePathRequestObject(itemObj)
                val parsed = try
                {
                    DSML_LENIENT_JSON.decodeFromJsonElement<PathRequest>(normalizedItem)
                }

                catch(_: Exception)
                {
                    null
                }

                if(parsed != null && parsed.pathName.isNotBlank())
                {
                    requests.add(parsed)
                }
            }

            continue
        }

        val unwrappedPathName = if(invokeName.equals("paths", ignoreCase = true) || invokeName.equals("path", ignoreCase = true))
        {
            (params["pathName"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }

        else
        {
            null
        }
        if(unwrappedPathName != null)
        {
            val rationale = (params["pathSelectionRationale"] as? JsonPrimitive)?.contentOrNull
            val gateway = (params["gatewayRequest"] as? JsonPrimitive)?.contentOrNull
            val inputDataObj = resolveStructuredInputObject(params["inputData"])
                ?: DIRECT_INPUT_WRAPPER_ALIASES.firstNotNullOfOrNull { key ->
                    resolveStructuredInputObject(params[key])
                }
            val resolvedInput = inputDataObj ?: JsonObject(
                params.filterKeys { key ->
                    key != "pathName" &&
                        key != "pathSelectionRationale" &&
                        key != "gatewayRequest" &&
                        key != "inputData"
                }
            )
            requests.add(
                PathRequest(
                    pathName = unwrappedPathName,
                    pathSelectionRationale = rationale,
                    gatewayRequest = gateway,
                    inputData = resolvedInput
                )
            )
            continue
        }

        val inputDataObj = resolveStructuredInputObject(params["inputData"])
        if(inputDataObj != null)
        {
            val rationale = (params["pathSelectionRationale"] as? JsonPrimitive)?.contentOrNull
            val gateway = (params["gatewayRequest"] as? JsonPrimitive)?.contentOrNull
            requests.add(
                PathRequest(
                    pathName = invokeName,
                    pathSelectionRationale = rationale,
                    gatewayRequest = gateway,
                    inputData = inputDataObj
                )
            )
            continue
        }

        val isSuperPathEnvelope = params.containsKey("op") || params.containsKey("pathName")
        val aliasedInputObj = if(!isSuperPathEnvelope)
        {
            DIRECT_INPUT_WRAPPER_ALIASES.firstNotNullOfOrNull { key ->
                resolveStructuredInputObject(params[key])
            }
        }

        else
        {
            null
        }
        if(aliasedInputObj != null)
        {
            val rationale = (params["pathSelectionRationale"] as? JsonPrimitive)?.contentOrNull
            val gateway = (params["gatewayRequest"] as? JsonPrimitive)?.contentOrNull
            requests.add(
                PathRequest(
                    pathName = invokeName,
                    pathSelectionRationale = rationale,
                    gatewayRequest = gateway,
                    inputData = aliasedInputObj
                )
            )
            continue
        }

        requests.add(
            PathRequest(
                pathName = invokeName,
                inputData = JsonObject(params)
            )
        )
    }

    return requests.filter { it.pathName.isNotBlank() }
}


private fun parseDsmlParamValue(paramName: String, attrs: String, rawValue: String): JsonElement
{
    val stringAttr = DSML_STRING_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.lowercase()
    val trimmed = rawValue.trim()

    if(stringAttr == "false")
    {
        return tryParseJsonElement(trimmed) ?: JsonPrimitive(rawValue)
    }

    if(stringAttr == "true")
    {
        if(paramName in STRUCTURED_PARAM_NAMES && (trimmed.startsWith("{") || trimmed.startsWith("[")))
        {
            val parsed = tryParseJsonElement(trimmed)
            if(parsed is JsonObject || parsed is JsonArray)
            {
                return parsed
            }
        }

        return JsonPrimitive(rawValue)
    }

    if(trimmed.startsWith("{") ||
        trimmed.startsWith("[") ||
        trimmed == "true" ||
        trimmed == "false" ||
        trimmed == "null" ||
        DSML_NUMBER_REGEX.matches(trimmed)
    )
    {
        return tryParseJsonElement(trimmed) ?: JsonPrimitive(rawValue)
    }

    return JsonPrimitive(rawValue)
}


private fun tryParseJsonElement(text: String): JsonElement? = try
{
    DSML_LENIENT_JSON.parseToJsonElement(text)
}

catch(_: Exception)
{
    try
    {
        DSML_LENIENT_JSON.parseToJsonElement(repairJsonStructural(text))
    }

    catch(_: Exception)
    {
        null
    }
}


private fun resolveStructuredInputObject(element: JsonElement?): JsonObject?
{
    if(element is JsonObject)
    {
        return element
    }

    if(element is JsonPrimitive && element.isString)
    {
        val trimmed = element.content.trim()
        if(trimmed.startsWith("{"))
        {
            return tryParseJsonElement(trimmed) as? JsonObject
        }
    }

    return null
}
