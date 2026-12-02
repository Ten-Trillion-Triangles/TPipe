package com.TTT.Util

import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.P2P.P2PInterface
import com.TTT.Pipeline.Pipeline
import com.TTT.Context.ConverseHistory
import com.TTT.Pipe.DummyPipe
import kotlinx.coroutines.*
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import java.io.File
import kotlinx.io.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.IdentityHashMap
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

private val defaultSerializersModule: SerializersModule = EmptySerializersModule()

enum class LineEnding {
    Unix,
    Windows,
    Mac,
    Unknown
}

/**
 * Serializes an object into a json string given the loosest restrictions possible. Will attempt to
 * serialize all that it can and never throw an exception. This mechanism is required because we don't
 * know what languge has serialized the object, and we can't trust an AI model to obey the rules of
 * serialization. This is especially true for any model or api that doesn't have support for forced json
 * structuring. In this case TPipe can force it to support json as a return by prompt engineering, but we need
 * to handle unexpected output, missing values, or other nonsense as best we can.
 *
 * @param obj The object to serialize. The object must be serializable by kotlinx serialization. We'll attempt to
 * handle passing invalid objects returning an empty string as often as possible.
 *
 * @return A json string representation of the object. Will return an empty string if the object cannot be
 * serialized.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> serialize(obj: T, encodedefault : Boolean = false): String
{
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = encodedefault
        explicitNulls = false
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
        allowStructuredMapKeys = true
        allowComments = true
        useArrayPolymorphism = false
        decodeEnumsCaseInsensitive = true
        useAlternativeNames = true
        explicitNulls = true
    }

    return try {
        json.encodeToString(obj)
    }
    catch(e: Exception)
    {
        ""
    }

    return ""
}

/**
 * Serializes a converse history using the compact form so default-valued history fields do not leak into prompt
 * payloads or traces.
 */
fun serializeConverseHistory(history: ConverseHistory): String
{
    return serialize(history, encodedefault = false)
}


/**
 * Deserializes a json string into an object of type T.
 *
 * This function is intentionally lenient in order to handle the fact that an AI model may not
 * always return proper json. We can't trust an AI model to return good json, so we have to be
 * prepared to handle unexpected input, missing values, or other nonsense as best we can.
 *
 * @param jsonString The json string to deserialize.
 * @param useRepair Whether to attempt JSON repair if standard deserialization fails.
 *
 * @return A deserialized object of type T, or null if the string cannot be deserialized.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> deserialize(jsonString: String, useRepair: Boolean = true): T?
{
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
        allowStructuredMapKeys = true
        useArrayPolymorphism = false
        useAlternativeNames = true
        allowTrailingComma = true
        allowComments = true
        decodeEnumsCaseInsensitive = true
    }

    if(jsonString.isEmpty())
    {
        return null
    }

    return try {
        val result = json.decodeFromString<T>(jsonString)
        
        result
    }
    catch(e: Exception)
    {
        if(useRepair)
        {
            return repairAndDeserialize<T>(jsonString)
        }
        return null
    }
}

/** Serializer-backed form used by the native ABI when the concrete type arrives as a class name. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> deserializeWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    jsonString: String,
    useRepair: Boolean = true,
    serializersModule: SerializersModule = defaultSerializersModule,
): T?
{
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
        allowStructuredMapKeys = true
        useArrayPolymorphism = false
        useAlternativeNames = true
        allowTrailingComma = true
        allowComments = true
        decodeEnumsCaseInsensitive = true
        this.serializersModule = serializersModule
    }

    if(jsonString.isEmpty()) return null
    return try {
        json.decodeFromString(serializer, jsonString)
    }

    catch(_: Exception)
    {
        if(useRepair) repairWithSerializer(serializer, kClass, jsonString, serializersModule) else null
    }
}

/** Serializer-backed equivalent of the original repair and aggressive fallback sequence. */
@OptIn(ExperimentalSerializationApi::class)
private fun <T> repairWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    malformedJson: String,
    serializersModule: SerializersModule,
): T?
{
    val repaired = repairJsonString(malformedJson)
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
        allowStructuredMapKeys = true
        useArrayPolymorphism = false
        useAlternativeNames = true
        allowTrailingComma = true
        allowComments = true
        decodeEnumsCaseInsensitive = true
        this.serializersModule = serializersModule
    }
    // Preserve the JVM helper's control flow: it evaluates the repaired decode,
    // then returns the aggressive-extraction result rather than the local result.
    try { json.decodeFromString(serializer, repaired) }
    catch(_: Exception) { }

    return aggressiveExtractionWithSerializer(serializer, kClass, malformedJson, serializersModule)
}

/** ABI-facing serializer form of [repairAndDeserialize]. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> repairAndDeserializeWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    malformedJson: String,
    serializersModule: SerializersModule = defaultSerializersModule,
): T? = repairWithSerializer(serializer, kClass, malformedJson, serializersModule)

/** Serializer-backed equivalent of the original aggressive-extraction strategy ordering. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> aggressiveExtractionWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    malformedJson: String,
    serializersModule: SerializersModule = defaultSerializersModule,
): T?
{
    reconstructFromSerializer(serializer, kClass, malformedJson, serializersModule)?.let { return it }
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        this.serializersModule = serializersModule
    }

    extractAllJsonObjects(malformedJson).forEach { jsonElement ->
        try {
            val jsonString = Json.encodeToString(JsonElement.serializer(), jsonElement)
            return json.decodeFromString(serializer, jsonString)
        }

        catch(_: Exception) { }
    }

    mineTextWithSerializer(serializer, kClass, malformedJson, serializersModule)?.let { return it }
    return templateFromSerializer(serializer, kClass, malformedJson, serializersModule)
}

/** Reflection reconstruction used by [repairWithSerializer], retaining the original field conversion rules. */
@OptIn(ExperimentalSerializationApi::class)
private fun <T> reconstructFromSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    malformedJson: String,
    serializersModule: SerializersModule,
): T?
{
    val extracted = extractJsonData(malformedJson)
    if(extracted.isEmpty()) return null
    return try {
        val reconstructed = mutableMapOf<String, Any?>()
        kClass.java.declaredFields.forEach { field ->
            extracted[field.name]?.let { value ->
                reconstructed[field.name] = when(field.type) {
                    Boolean::class.java -> value.lowercase() == "true"
                    Int::class.java -> value.toIntOrNull()
                    Double::class.java -> value.toDoubleOrNull()
                    Float::class.java -> value.toFloatOrNull()
                    Long::class.java -> value.toLongOrNull()
                    String::class.java -> value
                    else -> if(value.startsWith("{") && value.endsWith("}")) extractJsonData(value) else value
                }
            }
        }

        val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
            explicitNulls = false
            coerceInputValues = true
            allowSpecialFloatingPointValues = true
            allowStructuredMapKeys = true
            allowComments = true
            useArrayPolymorphism = true
            decodeEnumsCaseInsensitive = true
            useAlternativeNames = true
            allowTrailingComma = true
            this.serializersModule = serializersModule
        }

        json.decodeFromString(serializer, Json.encodeToString(reconstructed))
    }

    catch(_: Exception) { null }
}

/** ABI-facing serializer form of [reflectionBasedReconstruct]. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> reflectionBasedReconstructWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    malformedJson: String,
    serializersModule: SerializersModule = defaultSerializersModule,
): T? = reconstructFromSerializer(serializer, kClass, malformedJson, serializersModule)

/** Serializer-backed form of the original aggressive text-mining fallback. */
@OptIn(ExperimentalSerializationApi::class)
private fun <T> mineTextWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    text: String,
    serializersModule: SerializersModule,
): T?
{
    val reconstructed = mutableMapOf<String, Any?>()
    kClass.java.declaredFields.forEach { field ->
        val patterns = listOf(
            Regex("${field.name}[\"'\\s]*[:=][\"'\\s]*([^,}\\]\\n]+)", RegexOption.IGNORE_CASE),
            Regex("\\\"${field.name}\\\"[\\s]*:[\\s]*\\\"([^\\\"]*)", RegexOption.IGNORE_CASE),
            Regex("${field.name}[\\s]*=[\\s]*([^,\\n]+)", RegexOption.IGNORE_CASE),
            Regex("${field.name}[\\s]*is[\\s]*([^,\\n]+)", RegexOption.IGNORE_CASE),
        )
        patterns.firstNotNullOfOrNull { pattern ->
            pattern.find(text)?.groupValues?.getOrNull(1)?.trim()?.removeSurrounding("\"", "'")
                ?.takeIf { it.isNotEmpty() }
        }?.let { reconstructed[field.name] = it }
    }

    if(reconstructed.isEmpty()) return null
    return try {
        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            this.serializersModule = serializersModule
        }

        json.decodeFromString(serializer, Json.encodeToString(reconstructed))
    }

    catch(_: Exception) { null }
}

/** ABI-facing serializer form of [aggressiveTextMining]. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> aggressiveTextMiningWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    text: String,
    serializersModule: SerializersModule = defaultSerializersModule,
): T? = mineTextWithSerializer(serializer, kClass, text, serializersModule)

/** Serializer-backed form of the original template reconstruction fallback. */
@OptIn(ExperimentalSerializationApi::class)
private fun <T> templateFromSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    text: String,
    serializersModule: SerializersModule,
): T?
{
    return try {
        val constructor = kClass.java.getDeclaredConstructor().also { it.isAccessible = true }
        val instance = constructor.newInstance()
        val extracted = extractJsonData(text)
        if(extracted.isEmpty() || !validateSerializerFields(serializer, extracted.keys)) return null
        kClass.java.declaredFields.forEach { field ->
            field.isAccessible = true
            extracted[field.name]?.let { value ->
                try {
                    when(field.type) {
                        String::class.java -> field.set(instance, value)
                        Boolean::class.java -> field.set(instance, value.lowercase() == "true")
                        Int::class.java -> field.set(instance, value.toIntOrNull() ?: 0)
                        Double::class.java -> field.set(instance, value.toDoubleOrNull() ?: 0.0)
                    }
                }

                catch(_: Exception) { }
            }
        }

        instance as T
    }

    catch(_: Exception) { null }
}

/** ABI-facing serializer form of [templateBasedReconstruction]. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> templateBasedReconstructionWithSerializer(
    serializer: KSerializer<T>,
    kClass: KClass<*>,
    text: String,
    serializersModule: SerializersModule = defaultSerializersModule,
): T? = templateFromSerializer(serializer, kClass, text, serializersModule)

/** Matches [validateFieldRequirements] using an explicitly supplied serializer descriptor. */
internal fun validateSerializerFields(serializer: KSerializer<*>, extractedFields: Set<String>): Boolean
{
    return try {
        val descriptor = serializer.descriptor
        val required = (0 until descriptor.elementsCount)
            .filterNot(descriptor::isElementOptional)
            .map(descriptor::getElementName)
            .toSet()
        val optional = (0 until descriptor.elementsCount)
            .filter(descriptor::isElementOptional)
            .map(descriptor::getElementName)
            .toSet()
        if(required.isNotEmpty()) required.all(extractedFields::contains) else optional.any(extractedFields::contains)
    }

    catch(_: Exception) { false }
}

/** Serialize a runtime value with the same JSON options as the original reified [serialize]. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T> serializeWithSerializer(
    serializer: KSerializer<T>,
    value: T,
    encodeDefaultsValue: Boolean = false,
    serializersModule: SerializersModule = defaultSerializersModule,
): String
{
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = encodeDefaultsValue
        explicitNulls = true
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
        allowStructuredMapKeys = true
        allowComments = true
        useArrayPolymorphism = false
        decodeEnumsCaseInsensitive = true
        useAlternativeNames = true
        this.serializersModule = serializersModule
    }

    return try { json.encodeToString(serializer, value) } catch(_: Exception) { "" }
}


/**
 * Applies multiple repair strategies to fix malformed JSON from AI models.
 * Handles missing quotes, trailing commas, HTML entities, and structural issues.
 */
fun repairJsonString(input: String): String
{
    var repaired = input.trim()
    
    // Decode HTML entities and common escape sequences
    repaired = repaired
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&#39;", "'")
        .replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace("\\r", "\r")
    
    // Extract JSON boundaries with proper bracket matching
    val jsonBounds = findJsonBounds(repaired)
    if(jsonBounds != null)
    {
        repaired = repaired.substring(jsonBounds.first, jsonBounds.second + 1)
    }
    
    // Fix structural issues
    repaired = repaired
        .replace(Regex(",+\\s*([}\\]])"), "$1") // Remove trailing commas
        .replace(Regex(",+"), ",") // Fix multiple commas
        .replace(Regex(":\\s*,"), ": null,") // Fix empty values
        .replace(Regex(":\\s*([}\\]])"), ": null$1") // Fix missing values at end
    
    // Fix unquoted keys - more comprehensive pattern
    repaired = Regex("([{,]\\s*)([a-zA-Z_][\\w\\s-]*?)\\s*:").replace(repaired) { match ->
        val key = match.groupValues[2].trim()
        "${match.groupValues[1]}\"$key\":"
    }
    
    // Fix unquoted string values - handle more cases
    repaired = fixUnquotedValues(repaired)
    
    // Fix incomplete structures
    repaired = completeStructure(repaired)
    
    return repaired
}

private fun findJsonBounds(input: String): Pair<Int, Int>?
{
    val start = input.indexOfFirst { it == '{' || it == '[' }
    if(start == -1) return null
    
    val openChar = input[start]
    val closeChar = if(openChar == '{') '}' else ']'
    var depth = 0
    var inString = false
    var escaped = false
    
    for(i in start until input.length)
    {
        val char = input[i]
        when {
            escaped -> escaped = false
            char == '\\' -> escaped = true
            char == '"' && !escaped -> inString = !inString
            !inString && char == openChar -> depth++
            !inString && char == closeChar -> {
                depth--
                if(depth == 0) return Pair(start, i)
            }
        }
    }
    
    // If unclosed, find reasonable end point
    val lastBrace = input.lastIndexOf(closeChar)
    return if(lastBrace > start) Pair(start, lastBrace) else null
}

private fun fixUnquotedValues(input: String): String
{
    var result = input
    
    // Pattern to match unquoted values after colons
    val valuePattern = Regex("(:\\s*)(?![\"{\\[\\]\\-\\d]|true|false|null)([^,}\\]\"\\n]+?)(?=[,}\\]\\n])")
    
    result = valuePattern.replace(result) { match ->
        val prefix = match.groupValues[1]
        val value = match.groupValues[2].trim()
        
        // Don't quote if it's clearly a number, boolean, or null
        if(value.matches(Regex("\\-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?|true|false|null")))
        {
            match.value
        }
        else
        {
            "$prefix\"$value\""
        }
    }
    
    return result
}

private fun completeStructure(input: String): String
{
    var result = input.trim()
    
    // Count opening vs closing brackets
    val openBraces = result.count { it == '{' }
    val closeBraces = result.count { it == '}' }
    val openBrackets = result.count { it == '[' }
    val closeBrackets = result.count { it == ']' }
    
    // Add missing closing braces/brackets
    repeat(openBraces - closeBraces) { result += "}" }
    repeat(openBrackets - closeBrackets) { result += "]" }
    
    // Handle truncated strings
    val quoteCount = result.count { it == '"' }
    if(quoteCount % 2 != 0)
    {
        result += "\""
    }
    
    return result
}


/**
 * Repairs malformed JSON and attempts deserialization with fallback strategies.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> repairAndDeserialize(malformedJson: String): T?
{
    val repaired = repairJsonString(malformedJson)
    
    // Direct deserialization without calling deserialize() to break cycle
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
        allowSpecialFloatingPointValues = true
        allowStructuredMapKeys = true
        useArrayPolymorphism = false
        useAlternativeNames = true
        allowTrailingComma = true
        allowComments = true
        decodeEnumsCaseInsensitive = true
    }
    
    // Try standard repair first
    val result = try {
        json.decodeFromString<T>(repaired)
    }
    catch(e: Exception)
    {
        null
    }

    val agressiveResult  = aggressiveExtraction<T>(malformedJson)


    
    // If repair failed, try aggressive extraction
    return agressiveResult as? T?
}

/**
 * Aggressive extraction using multiple fallback strategies when standard repair fails.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> aggressiveExtraction(malformedJson: String): T?
{
    // Strategy 1: Try reflection-based reconstruction
    reflectionBasedReconstruct<T>(malformedJson)?.let { return it }
    
    // Strategy 2: Extract from multiple JSON fragments
    var allJsonObjects : List<JsonElement>? = extractAllJsonObjects(malformedJson)
    if(!allJsonObjects!!.isEmpty())
    {
        for(jsonElement in allJsonObjects) //We have to skip this if we fail to find anything due to nullptr shenanagins above.
        {
            try {
                val jsonString = Json.encodeToString(JsonElement.serializer(), jsonElement)
                return Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                    coerceInputValues = true
                }.decodeFromString<T>(jsonString)
            } catch(e: Exception) { continue }
        }
    }

    
    // Strategy 3: Aggressive text mining
    aggressiveTextMining<T>(malformedJson)?.let { return it }
    
    // Strategy 4: Template-based reconstruction
    return templateBasedReconstruction<T>(malformedJson)
}

/**
 * Mines text for any recognizable patterns and attempts reconstruction.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> aggressiveTextMining(text: String): T?
{
    val clazz = T::class.java
    val reconstructed = mutableMapOf<String, Any?>()
    
    // Get field names from target class
    val fieldNames = clazz.declaredFields.map { it.name }
    
    // Mine for field values using multiple patterns
    for(fieldName in fieldNames)
    {
        val patterns = listOf(
            Regex("$fieldName[\"'\\s]*[:=][\"'\\s]*([^,}\\]\\n]+)", RegexOption.IGNORE_CASE),
            Regex("\"$fieldName\"[\\s]*:[\\s]*\"([^\"]*)", RegexOption.IGNORE_CASE),
            Regex("$fieldName[\\s]*=[\\s]*([^,\\n]+)", RegexOption.IGNORE_CASE),
            Regex("$fieldName[\\s]*is[\\s]*([^,\\n]+)", RegexOption.IGNORE_CASE)
        )
        
        for(pattern in patterns)
        {
            pattern.find(text)?.let { match ->
                val value = match.groupValues[1].trim().removeSurrounding("\"", "'")
                if(value.isNotEmpty())
                {
                    reconstructed[fieldName] = value
                    break
                }
            }
        }
    }
    
    return if(reconstructed.isNotEmpty()) {
        try {
            val jsonString = Json.encodeToString(reconstructed)
            Json { 
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true
            }.decodeFromString<T>(jsonString)
        } catch(e: Exception) { null }
    } else null
}

/**
 * Validates that extracted fields match the target type's structure.
 * Requires all non-optional fields OR at least one optional field to match.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> validateFieldRequirements(extractedFields: Set<String>): Boolean {
    return try {
        val serializer = serializer<T>()
        val descriptor = serializer.descriptor
        
        val requiredFields = mutableSetOf<String>()
        val optionalFields = mutableSetOf<String>()
        
        for(i in 0 until descriptor.elementsCount)
        {
            val fieldName = descriptor.getElementName(i)
            if(descriptor.isElementOptional(i))
            {
                optionalFields.add(fieldName)
            }
            else
            {
                requiredFields.add(fieldName)
            }
        }
        
        val hasAllRequired = requiredFields.isEmpty() || requiredFields.all { it in extractedFields }
        val hasOneOptional = optionalFields.any { it in extractedFields }
        
        // Fixed logic: If there are required fields, they must all match
        // If there are no required fields, at least one optional field must match
        val result = if(requiredFields.isNotEmpty()) {
            hasAllRequired
        }
        else
        {
            hasOneOptional
        }
        
        result
    }
    catch(e: Exception)
    {
        false // If we can't validate, reject to be safe
    }
}

/**
 * Creates a template instance and fills it with any extractable data.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> templateBasedReconstruction(text: String): T?
{
    return try {
        val clazz = T::class.java
        val constructor = clazz.getDeclaredConstructor()
        constructor.isAccessible = true
        val instance = constructor.newInstance()
        
        // Try to fill fields with extracted data
        val extracted = extractJsonData(text)
        if(extracted.isEmpty()) return null
        
        // Validate that extracted fields match target type structure
        if(!validateFieldRequirements<T>(extracted.keys.toSet()))
        {
            return null
        }
        
        clazz.declaredFields.forEach { field ->
            field.isAccessible = true
            extracted[field.name]?.let { value ->
                try {
                    when(field.type)
                    {
                        String::class.java -> field.set(instance, value)
                        Boolean::class.java -> field.set(instance, value.lowercase() == "true")
                        Int::class.java -> field.set(instance, value.toIntOrNull() ?: 0)
                        Double::class.java -> field.set(instance, value.toDoubleOrNull() ?: 0.0)
                    }
                } catch(e: Exception) { /* Skip field */ }
            }
        }
        
        instance as T
    }
    catch(e: Exception)
    {
        null
    }
}


/**
 * Extracts key-value pairs from malformed JSON using regex patterns as fallback.
 * Returns a Map that can be manually processed when standard JSON parsing fails.
 */
fun extractJsonData(malformedJson: String): Map<String, String>
{
    val result = mutableMapOf<String, String>()
    
    // More comprehensive pattern for key-value pairs
    val patterns = listOf(
        // "key": "value" or 'key': 'value'
        Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*(?:\\\\.[^\"]*)*)\""),
        Regex("'([^']+)'\\s*:\\s*'([^']*(?:\\\\.[^']*)*)'"),
        // "key": value (unquoted values)
        Regex("\"([^\"]+)\"\\s*:\\s*([^,}\\]\\n]+?)(?=[,}\\]\\n]|$)"),
        // key: "value" (unquoted keys)
        Regex("([a-zA-Z_][\\w\\s-]*)\\s*:\\s*\"([^\"]*(?:\\\\.[^\"]*)*)\""),
        // key: value (both unquoted)
        Regex("([a-zA-Z_][\\w\\s-]*)\\s*:\\s*([^,}\\]\\n]+?)(?=[,}\\]\\n]|$)")
    )
    
    for(pattern in patterns)
    {
        pattern.findAll(malformedJson).forEach { match ->
            val key = match.groupValues[1].trim()
            val value = match.groupValues[2].trim()
            if(key.isNotEmpty() && !result.containsKey(key))
            {
                result[key] = value
            }
        }
    }
    
    return result
}


/**
 * Creates a deep copy of a data class using reflection.
 * Recursively copies nested data classes and collections.
 *
 * Bounded against cyclic and shared-subtree graphs:
 * - acyclic input -> fully independent deep copy
 * - shared-subtree input (DAG) -> each distinct node copied once, shared by identity in the copy
 * - cyclic input -> the back-edge resolves to the in-flight copy, so the copy terminates
 * - past [DEEP_COPY_RECURSION_CAP] -> the tail is shared by reference instead of failing
 *
 * @param T The type of the data class to copy
 * @return A deep copy of the original object
 */
inline fun <reified T : Any> T.deepCopy(): T
{
    return deepCopyInternal(this, T::class) as T
}

/**
internal fun takeObservedDeepCopy(
    source: Any,
    declaredType: KClass<*> = source::class,
    allowManualFallback: Boolean = false,
): Any? = deepCopyObservationScope.get()?.observation?.take(source, declaredType, allowManualFallback)

/**
 * Maximum recursion depth for [deepCopyInternal] before bailing out to a shared-by-reference
 * fallback. Higher than [CLONE_RECURSION_CAP] because deepCopy runs on whole-content graphs
 * (MultimodalContent -> context/miniBank/tools -> nested maps -> snapshot levels) where 16 is too
 * tight; 64 still bounds any blowup while leaving generous headroom.
 */
private const val DEEP_COPY_RECURSION_CAP: Int = 64
 * The journal is scoped to an ABI operation and does not change the ordinary JVM deep-copy path.
 */
internal class DeepCopyObservation
{
    internal class Node internal constructor(
        val source: Any,
        val declaredType: KClass<*>,
        val isDataClass: Boolean,
    )
    {
        val children: MutableList<Node> = mutableListOf()
        val memberValues: MutableMap<String, Any?> = linkedMapOf()
        var copy: Any? = null
        var resume: (() -> Any?)? = null
        var completed: Boolean = false
        var consumed: Boolean = false
    }

    private val roots: MutableList<Node> = mutableListOf()
    private val activePath: MutableList<Node> = mutableListOf()
    private var firstFailureNode: Node? = null
    private var firstReflectionFailure: Throwable? = null

    internal fun enter(source: Any, declaredType: KClass<*>): Node
    {
        // deepCopyInternal handles collections before it considers data classes. Avoid asking Kotlin reflection
        // to classify the implementation class of EmptyList/EmptySet/EmptyMap: Native Image may not register
        // those Kotlin runtime classes, and the answer cannot change this collection-copy branch.
        val isDataClass = when(source)
        {
            is List<*>, is Set<*>, is Map<*, *> -> false
            else -> declaredType.isData
        }

        val node = Node(source, declaredType, isDataClass)
        (activePath.lastOrNull()?.children ?: roots).add(node)
        activePath.add(node)
        return node
    }

    internal fun complete(node: Node, copy: Any?)
    {
        node.copy = copy
        node.resume = null
        node.completed = true
    }

    /** Retain a constructed data-class instance so a failed body-property pass need not rerun its constructor. */
    internal fun construct(node: Node, copy: Any, resume: () -> Any?)
    {
        node.copy = copy
        node.resume = resume
        // Constructor-argument clones are already embedded in this instance. Do not let a
        // later body-property occurrence of the same source object consume one of them.
        node.children.forEach(::consumeSubtree)
    }

    internal fun leave(node: Node)
    {
        check(activePath.lastOrNull() === node) { "Deep-copy observation stack is unbalanced" }
        activePath.removeAt(activePath.lastIndex)
    }

    /** Cache a successful property read so replay does not repeat observable getters. */
    internal fun memberValue(node: Node, name: String, read: () -> Any?): Any?
    {
        if(node.memberValues.containsKey(name)) return node.memberValues[name]
        return read().also { node.memberValues[name] = it }
    }

    /** Record the first missing-registration failure at its originating traversal node. */
    internal fun noteFailure(node: Node, failure: Throwable)
    {
        if(firstFailureNode == null)
        {
            firstFailureNode = node
            firstReflectionFailure = failure
        }
    }

    /** Reuse one same-declared-type occurrence and discard its copied descendants. */
    /**
     * Reuse a recorded copy for this exact source/declared-type occurrence.
     *
     * @param allowManualFallback Return null for the exact data class whose reflective access failed, so an
     * ABI-owned manual copier can take over. Other failed custom data classes still surface their original error.
     */
    internal fun take(
        source: Any,
        declaredType: KClass<*>,
        allowManualFallback: Boolean = false,
    ): Any?
    {
        val completedNode = findReusable(roots, source, declaredType)
        if(completedNode != null)
        {
            val copy = completedNode.copy
            consumeSubtree(completedNode)
            return copy
        }

        val incompleteNode = findIncomplete(roots, source, declaredType)
        if(incompleteNode != null && containsFirstFailure(incompleteNode))
        {
            if(allowManualFallback) return null
            throw firstReflectionFailure ?: error("Missing reflection failure was not retained")
        }

        if(allowManualFallback && isFailedDataClass(source, declaredType)) return null

        val node = findResumable(roots, source, declaredType)
        if(node == null)
        {
            if(!allowManualFallback) throwFailedDataClass(source, declaredType)
            return null
        }

        if(containsFirstFailure(node))
        {
            if(allowManualFallback) return null
            throw firstReflectionFailure ?: error("Missing reflection failure was not retained")
        }

        val copy = if(node.completed)
        {
            node.copy
        }

        else
        {
            node.resume?.invoke() ?: return null
        }

        if(!node.completed) complete(node, copy)
        consumeSubtree(node)
        return copy
    }

    /** Find the incomplete node whose property values can be replayed after a constructor failure. */
    internal fun nodeForReplay(source: Any, declaredType: KClass<*>): Node? =
        findIncomplete(roots, source, declaredType)

    private fun findReusable(nodes: List<Node>, source: Any, declaredType: KClass<*>): Node?
    {
        for(node in nodes)
        {
            if(node.consumed) continue
            if(node.completed && node.source === source && node.declaredType == declaredType) return node
            findReusable(node.children, source, declaredType)?.let { return it }
        }

        return null
    }

    private fun findResumable(nodes: List<Node>, source: Any, declaredType: KClass<*>): Node?
    {
        for(node in nodes)
        {
            if(node.consumed) continue
            if(!node.completed && node.resume != null && node.source === source && node.declaredType == declaredType)
            {
                return node
            }

            findResumable(node.children, source, declaredType)?.let { return it }
        }

        return null
    }

    private fun findIncomplete(nodes: List<Node>, source: Any, declaredType: KClass<*>): Node?
    {
        for(node in nodes)
        {
            if(node.consumed) continue
            if(!node.completed && node.source === source && node.declaredType == declaredType) return node
            findIncomplete(node.children, source, declaredType)?.let { return it }
        }

        return null
    }

    private fun throwFailedDataClass(source: Any, declaredType: KClass<*>)
    {
        if(isFailedDataClass(source, declaredType))
        {
            throw firstReflectionFailure ?: error("Missing reflection failure was not retained")
        }
    }

    private fun isFailedDataClass(source: Any, declaredType: KClass<*>): Boolean
    {
        val failedNode = firstFailureNode ?: return false
        return failedNode.source === source && failedNode.declaredType == declaredType && failedNode.isDataClass
    }

    private fun containsFirstFailure(node: Node): Boolean
    {
        val failedNode = firstFailureNode ?: return false
        if(!failedNode.isDataClass) return false
        return containsNode(node, failedNode)
    }

    private fun containsNode(node: Node, sought: Node): Boolean =
        node === sought || node.children.any { child -> containsNode(child, sought) }

    private fun consumeSubtree(node: Node)
    {
        node.consumed = true
        node.children.forEach(::consumeSubtree)
    }
}

private data class DeepCopyObservationScope(
    val observation: DeepCopyObservation,
    val recording: Boolean,
)

private val deepCopyObservationScope = ThreadLocal<DeepCopyObservationScope?>()

/** Run one ABI operation with copy-attempt observation or fallback replay enabled. */
internal fun <T> withDeepCopyObservation(
    observation: DeepCopyObservation,
    recording: Boolean,
    block: () -> T,
): T
{
    val previous = deepCopyObservationScope.get()
    deepCopyObservationScope.set(DeepCopyObservationScope(observation, recording))
    return try {
        block()
    }

    finally {
        if(previous == null) deepCopyObservationScope.remove() else deepCopyObservationScope.set(previous)
    }
}

/**
 * Take a completed or resumable clone for the same declared Kotlin type from the ABI fallback journal.
 *
 * @param allowManualFallback Let a known ABI copier handle the exact TPipe value whose reflection access failed.
 */
internal fun takeObservedDeepCopy(
    source: Any,
    declaredType: KClass<*> = source::class,
    allowManualFallback: Boolean = false,
): Any? = deepCopyObservationScope.get()?.observation?.take(source, declaredType, allowManualFallback)

/**
 * Maximum recursion depth for [deepCopyInternal] before bailing out to a shared-by-reference
 * fallback. Higher than [CLONE_RECURSION_CAP] because deepCopy runs on whole-content graphs
 * (MultimodalContent -> context/miniBank/tools -> nested maps -> snapshot levels) where 16 is too
 * tight; 64 still bounds any blowup while leaving generous headroom.
 */
private const val DEEP_COPY_RECURSION_CAP: Int = 64

/**
 * Internal recursive deep copy implementation.
 * Handles data classes, collections, and primitive types.
 *
 * [visited] is a template -> copy identity map threaded through the whole copy (seeded with a fresh
 * [IdentityHashMap] by [deepCopy]). Registering each copy in [visited] BEFORE walking its contents is
 * what terminates cycles and collapses shared subtrees to a single copy.
 * [depth] bounds the recursion; past [DEEP_COPY_RECURSION_CAP] the value is shared by reference.
 */
fun deepCopyInternal(
    obj: Any?,
    kClass: KClass<*>,
    visited: MutableMap<Any, Any> = IdentityHashMap(),
    depth: Int = 0
): Any?
{
    if(obj == null) return null
    if(depth > DEEP_COPY_RECURSION_CAP) return obj

    val currentObservationScope = deepCopyObservationScope.get()
    if(currentObservationScope == null)
    {
        visited[obj]?.let { return it }
    }

    val replayNode = if(currentObservationScope != null && !currentObservationScope.recording)
    {
        currentObservationScope.observation.take(obj, kClass)?.let { return it }
        currentObservationScope.observation.nodeForReplay(obj, kClass)
    }

    else null

    val observationScope = currentObservationScope?.takeIf { it.recording }
    val trackResult = observationScope != null &&
        (obj is List<*> || obj is Set<*> || obj is Map<*, *> || kClass.isData)
    val observationNode = if(trackResult) observationScope!!.observation.enter(obj, kClass) else null
    val dataClassObservationNode = observationNode ?: replayNode
    val dataClassObservation = when {
        observationNode != null -> observationScope!!.observation
        replayNode != null -> currentObservationScope!!.observation
        else -> null
    }

    return try {
        val result = when
        {
        // Primitive types, strings, and enum singletons are immutable
        obj is String || obj is Number || obj is Boolean || obj is Char || obj is Enum<*> -> obj

        // Handle collections (register the fresh container BEFORE populating it so a
        // self-referencing collection terminates).
        obj is List<*> ->
        {
            val newList = mutableListOf<Any?>()
            if(currentObservationScope == null) visited[obj] = newList
            for(item in obj)
            {
                newList.add(deepCopyInternal(item, item?.let { it::class } ?: Any::class, visited, depth + 1))
            }
            newList
        }
        obj is Set<*> ->
        {
            val newSet = mutableSetOf<Any?>()
            if(currentObservationScope == null) visited[obj] = newSet
            for(item in obj)
            {
                newSet.add(deepCopyInternal(item, item?.let { it::class } ?: Any::class, visited, depth + 1))
            }
            newSet
        }
        obj is Map<*, *> ->
        {
            val newMap = mutableMapOf<Any?, Any?>()
            if(currentObservationScope == null) visited[obj] = newMap
            obj.forEach { (key, value) ->
                newMap[key] = deepCopyInternal(value, value?.let { it::class } ?: Any::class, visited, depth + 1)
            }
            newMap
        }
        // Handle data classes
        kClass.isData ->
        {
            val constructor = kClass.primaryConstructor!!
            val constructorParamNames = constructor.parameters.map { it.name }.toSet()

            if(dataClassObservation != null)
            {
                val args = constructor.parameters.associateWith { param ->
                    val property = kClass.memberProperties.find { it.name == param.name } as? KProperty1<Any, *>
                        ?: throw IllegalArgumentException("Property ${param.name} not found")

                    property.isAccessible = true
                    val value = if(dataClassObservationNode != null)
                    {
                        dataClassObservation.memberValue(dataClassObservationNode, property.name) { property.get(obj) }
                    }

                    else
                    {
                        property.get(obj)
                    }

                    deepCopyInternal(value, param.type.classifier as? KClass<*> ?: Any::class, visited, depth + 1)
                }

                val newInstance = constructor.callBy(args)
                // Preserve JVM order: construct the copy before enumerating mutable body properties.
                var bodyProperties: List<KMutableProperty1<Any, Any?>>? = null
                val copiedBodyProperties = mutableSetOf<String>()
                val resumeBodyCopy: () -> Any = {
                    val properties = bodyProperties ?: kClass.memberProperties
                        .filterIsInstance<KMutableProperty1<Any, Any?>>()
                        .filter { it.name !in constructorParamNames }
                        .also { bodyProperties = it }
                    properties.forEach { property ->
                        if(property.name !in copiedBodyProperties) {
                            property.isAccessible = true
                            val value = if(dataClassObservationNode != null)
                            {
                                dataClassObservation.memberValue(dataClassObservationNode, property.name) {
                                    property.get(obj)
                                }
                            }

                            else
                            {
                                property.get(obj)
                            }

                            val copiedValue = deepCopyInternal(
                                value,
                                property.returnType.classifier as? KClass<*> ?: Any::class,
                                visited,
                                depth + 1
                            )
                            property.set(newInstance, copiedValue)
                            copiedBodyProperties += property.name
                        }
                    }

                    newInstance
                }

                if(observationNode != null)
                {
                    observationScope!!.observation.construct(observationNode, newInstance, resumeBodyCopy)
                }

                resumeBodyCopy()

                newInstance
            }
            else
            {
                val mutableBodyProperties = kClass.memberProperties
                    .filterIsInstance<KMutableProperty1<Any, Any?>>()
                    .filter { it.name !in constructorParamNames }

                val noArgConstructor: java.lang.reflect.Constructor<*>? = try
                {
                    val c = kClass.java.getDeclaredConstructor()
                    c.isAccessible = true
                    c
                }

                catch(_: Exception)
                {
                    null
                }

                if(noArgConstructor != null)
                {
                    val newInstance = noArgConstructor.newInstance()
                    visited[obj] = newInstance

                    val targetFieldNames = constructorParamNames +
                        mutableBodyProperties.map { it.name }.toSet()
                    val targetFields = mutableSetOf<java.lang.reflect.Field>()
                    var c: Class<*>? = kClass.java
                    while(c != null && c != Any::class.java)
                    {
                        for(field in c.declaredFields)
                        {
                            if(field.isSynthetic) continue
                            if(java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
                            if(field.name in targetFieldNames) targetFields.add(field)
                        }

                        c = c.superclass
                    }

                    targetFields.forEach { field ->
                        field.isAccessible = true
                        @Suppress("UNCHECKED_CAST")
                        val originalValue = field.get(obj) as Any?
                        val copiedValue = deepCopyInternal(originalValue, originalValue?.let { it::class } ?: Any::class, visited, depth + 1)
                        field.set(newInstance, copiedValue)
                    }

                    newInstance
                }
                else
                {
                    val args = constructor.parameters.associateWith { param ->
                        val property = kClass.memberProperties.find { it.name == param.name } as? KProperty1<Any, *>
                            ?: throw IllegalArgumentException("Property ${param.name} not found")

                        property.isAccessible = true
                        val value = property.get(obj)
                        deepCopyInternal(value, param.type.classifier as? KClass<*> ?: Any::class, visited, depth + 1)
                    }

                    val newInstance = constructor.callBy(args)
                    visited[obj] = newInstance

                    mutableBodyProperties.forEach { property ->
                        property.isAccessible = true
                        val value = property.get(obj)
                        val copiedValue = deepCopyInternal(value, property.returnType.classifier as? KClass<*> ?: Any::class, visited, depth + 1)
                        property.set(newInstance, copiedValue)
                    }

                    newInstance
                }
            }
        }

        // Return as-is for other types
        else -> obj
        }

        if(observationNode != null) observationScope!!.observation.complete(observationNode, result)
        result
    }

    catch(failure: java.lang.reflect.InvocationTargetException)
    {
        var cause: Throwable = failure
        while(cause is java.lang.reflect.InvocationTargetException && cause.targetException !== cause)
        {
            cause = cause.targetException
        }

        if(observationNode != null && isMissingReflectionRegistrationError(cause))
        {
            observationScope!!.observation.noteFailure(observationNode, cause)
            throw cause
        }

        throw failure
    }

    catch(failure: Throwable)
    {
        if(observationNode != null && isMissingReflectionRegistrationError(failure))
        {
            observationScope!!.observation.noteFailure(observationNode, failure)
        }

        throw failure
    }

    finally {
        if(observationNode != null) observationScope!!.observation.leave(observationNode)
    }
}

private fun isNativeImageCode(): Boolean =
    System.getProperty("org.graalvm.nativeimage.imagecode") != null

private fun isMissingReflectionRegistrationError(failure: Throwable?): Boolean
{
    var current = failure
    while(current != null)
    {
        if(current.javaClass.name == "org.graalvm.nativeimage.MissingReflectionRegistrationError") return true
        current = current.cause
    }

    return false
}

/**
 * Deep-copy an opaque ABI value using its concrete runtime class as the root type.
 *
 * C handles do not carry Kotlin's reified call-site type, so ABI handle operations deliberately use the actual
 * target class. This differs from calling the inline [deepCopy] extension on a value statically upcast to `Any` or
 * an interface: that JVM call supplies the declared type and therefore returns the same reference for a non-data
 * class root. Use [deepCopyForNativeAbiAs] when the bridge has the original declared root type and must reproduce
 * that call-site behavior exactly.
 *
 * The implementation still delegates to [deepCopyInternal], retaining Kotlin data-class detection,
 * actual mutable-property selection, declared-type boundaries for recursive members, and collection/alias behavior.
 *
 * @param obj Value to copy, or null.
 * @return The original JVM deep-copy result using the runtime root class.
 */
internal fun deepCopyForNativeAbi(obj: Any?): Any? = obj?.let { deepCopyInternal(it, it::class) }

/**
 * Deep-copy a value with an explicitly supplied root type, matching [deepCopy]'s reified call-site semantics.
 *
 * @param obj Value to copy, or null.
 * @param rootType The Kotlin type used by the original caller at the root of the copy.
 * @return The [deepCopyInternal] result for that declared root type.
 */
internal fun deepCopyForNativeAbiAs(obj: Any?, rootType: KClass<*>): Any? =
    obj?.let { deepCopyInternal(it, rootType) }

/** Maximum recursion depth for [cloneValueBounded] before bailing out to a shared-by-reference fallback. */
private const val CLONE_RECURSION_CAP: Int = 16

/**
 * Clone any TPipe object by creating a fresh instance via its no-arg constructor and copying all mutable
 * configuration properties via reflection. Properties annotated with [RuntimeState] or `@Transient` are
 * skipped so the clone starts with clean runtime state.
 *
 * Property classification:
 * - Primitives, Strings, Enums: copied directly
 * - Data classes: deep-copied via [deepCopy]
 * - Collections (List, Set, Map): deep-copied with recursive content handling
 * - [Pipe] subclasses: recursively cloned via this function (preserves actual subclass type)
 * - [P2PInterface] / other classes with no-arg constructors: recursively cloned via this function
 * - Lambdas and function types: shared by reference (configuration, not state)
 * - Everything else: shared by reference (external resources)
 *
 * @param template The object to clone.
 * @return A fresh instance with identical configuration and default runtime state.
 */
@Suppress("UNCHECKED_CAST")
fun <T : Any> cloneInstance(template: T): T = cloneInstanceWith(template, IdentityHashMap())

/**
 * Internal recursive clone that threads a shared identity-visited map across the entire clone
 * tree. This breaks cycles that would otherwise blow the stack — for example a [com.TTT.Pipeline.Manifold]
 * whose `workerPipelines` point at a [com.TTT.Pipeline.Pipeline] whose `pipes` carry a [com.TTT.PipeContextProtocol.PcpContext]
 * whose `tpipeOptions` reference the original Manifold. The visited map is populated with the
 * in-flight clone pair at the start of each [cloneInstanceWith] call so that a re-encounter during
 * property walking returns the same clone, and recursion is bounded by [CLONE_RECURSION_CAP] as a
 * safety net.
 */
@Suppress("UNCHECKED_CAST")
private fun <T : Any> cloneInstanceWith(template: T, visited: MutableMap<Any, Any>): T
{
    // If we have already started cloning this template in this call tree, return the
    // in-flight clone so cycles terminate.
    (visited[template] as? T)?.let { return it }

    val kClass = template::class

    val newInstance: Any = if(kClass.isData)
    {
        // Data classes — instantiate via the primary constructor with each primary-ctor
        // parameter's cloned value, so primary-ctor `val` properties are populated on the
        // fresh instance. Then walk body-level `KMutableProperty1` members and assign the
        // cloned values, skipping @RuntimeState and @Transient.
        try
        {
            val ctor = kClass.primaryConstructor
                ?: throw IllegalStateException("Data class ${kClass.simpleName} has no primary constructor")
            ctor.isAccessible = true
            val args = mutableMapOf<kotlin.reflect.KParameter, Any?>()
            for(param in ctor.parameters)
            {
                val prop = kClass.memberProperties.firstOrNull { it.name == param.name } ?: continue
                // Skip @RuntimeState and @Transient body-level vars whose values should
                // not carry over to the clone. The primary-ctor default value is used
                // instead (typically a no-op initializer that resets the field).
                val isRuntimeState = prop.annotations.any { it.annotationClass == RuntimeState::class }
                val isTransient = prop.annotations.any {
                    it.annotationClass.qualifiedName?.contains("Transient") == true
                }
                if(isRuntimeState || isTransient) continue
                prop.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val templateValue = (prop as KProperty1<Any, Any?>).get(template)
                if(templateValue == null)
                {
                    // Leave the entry absent so the primary-ctor default is used.
                    continue
                }
                args[param] = cloneValueBounded(templateValue, visited, depth = 1)
            }
            ctor.callBy(args)
        }
        catch(e: Exception)
        {
            throw IllegalStateException("cloneInstance failed to instantiate data class ${kClass.simpleName}: ${e.message}", e)
        }
    }
    else
    {
        try
        {
            val constructor = kClass.java.getDeclaredConstructor()
            constructor.isAccessible = true
            constructor.newInstance()
        }
        catch(e: Exception)
        {
            throw IllegalStateException("cloneInstance failed to create ${kClass.simpleName}: ${e.message}", e)
        }
    }

    // Register the template→clone pair BEFORE walking properties so the recursion through
    // Manifold → workerPipeline → pipes → P2PInterface can short-circuit when a property
    // cycles back to an object already in-flight on this clone call.
    visited[template] = newInstance

    kClass.memberProperties.forEach { prop ->
        val isRuntimeState = prop.annotations.any { it.annotationClass == RuntimeState::class }
        val isTransient = prop.annotations.any {
            it.annotationClass.qualifiedName?.contains("Transient") == true
        }
        if(isRuntimeState || isTransient)
        {
            return@forEach
        }

        // For data classes, primary-ctor vals were already set via the primary constructor.
        // Walking them again would re-set a val on a data class instance, which is a no-op
        // for primary-ctor vals (they have getters only) and would throw for the
        // KMutableProperty1 cast below. Skip them here.
        if(kClass.isData)
        {
            val isPrimaryCtorParam = kClass.primaryConstructor?.parameters?.any { it.name == prop.name } == true
            if(isPrimaryCtorParam)
            {
                return@forEach
            }
        }

        try
        {
            prop.isAccessible = true
            val templateValue = (prop as KProperty1<Any, Any?>).get(template)

            if(prop is KMutableProperty1<*, *>)
            {
                //Mutable property — clone and set directly.
                if(templateValue == null)
                {
                    (prop as KMutableProperty1<Any, Any?>).set(newInstance, null)
                }
                else
                {
                    (prop as KMutableProperty1<Any, Any?>).set(
                        newInstance,
                        cloneValueBounded(templateValue, visited, depth = 1)
                    )
                }
            }
            else
            {
                //Immutable property (val) — if it holds a mutable collection, populate the clone's collection.
                if(templateValue == null) return@forEach
                val newValue = (prop as KProperty1<Any, Any?>).get(newInstance)

                when(templateValue)
                {
                    is MutableList<*> ->
                    {
                        val target = newValue as? MutableList<Any?> ?: return@forEach
                        target.clear()
                        templateValue.forEach { item ->
                            target.add(
                                if(item != null) cloneValueBounded(item, visited, depth = 1) else null
                            )
                        }
                    }

                    is MutableMap<*, *> ->
                    {
                        val target = newValue as? MutableMap<Any?, Any?> ?: return@forEach
                        target.clear()
                        templateValue.forEach { (k, v) ->
                            target[k] = if(v != null) cloneValueBounded(v, visited, depth = 1) else null
                        }
                    }

                    is MutableSet<*> ->
                    {
                        val target = newValue as? MutableSet<Any?> ?: return@forEach
                        target.clear()
                        templateValue.forEach { item ->
                            target.add(
                                if(item != null) cloneValueBounded(item, visited, depth = 1) else null
                            )
                        }
                    }
                }
            }
        }
        catch(_: Exception)
        {
            // Skip inaccessible or unsettable properties
        }
    }

    @Suppress("UNCHECKED_CAST")
    return newInstance as T
}

/**
 * Checks if all properties of an object are equal to their default values.
 * Uses a fresh instance via no-arg constructor as the reference for default values.
 * Properties annotated with [RuntimeState] or `@Transient` are skipped.
 *
 * @return true if all non-skipped properties match their default values, false otherwise
 */
@Suppress("UNCHECKED_CAST")
fun <T : Any> T.isDefault(): Boolean
{
    val kClass = this::class

    // Try to create a fresh instance to compare against
    val freshInstance = try
    {
        val constructor = kClass.java.getDeclaredConstructor()
        constructor.isAccessible = true
        constructor.newInstance()
    }
    catch(_: Exception)
    {
        return false // Cannot determine defaults without a no-arg constructor
    }

    return kClass.memberProperties.all { prop ->
        val isRuntimeState = prop.annotations.any { it.annotationClass == RuntimeState::class }
        val isTransient = prop.annotations.any {
            it.annotationClass.qualifiedName?.contains("Transient") == true
        }
        if(isRuntimeState || isTransient)
        {
            return@all true
        }

        try
        {
            prop.isAccessible = true
            val currentValue = (prop as KProperty1<Any, Any?>).get(this)
            val defaultValue = prop.get(freshInstance)
            currentValue == defaultValue
        }
        catch(_: Exception)
        {
            false // Cannot compare inaccessible properties
        }
    }
}

/**
 * Classify and copy a single property value according to the P2P concurrency isolation property classification.
 *
 * `visited` is a template→clone identity map seeded by the caller (typically [cloneInstance]) so that
 * self-referential property graphs — for example a [com.TTT.Pipeline.Manifold] holding a worker
 * [com.TTT.Pipeline.Pipeline] holding a [Pipe] whose context references the same Manifold — terminate
 * instead of recursing forever. On revisit, the already-built clone is returned; on exceeding
 * [CLONE_RECURSION_CAP], the value is shared by reference as a safety net.
 */
@Suppress("UNCHECKED_CAST")
private fun cloneValueBounded(value: Any, visited: MutableMap<Any, Any>, depth: Int): Any
{
    if(depth > CLONE_RECURSION_CAP) return value

    //Short-circuit on identity: if we are already inside this template's clone, return the in-flight clone.
    visited[value]?.let { return it }

    return when
    {
        // Immutable primitives — copy directly
        value is String || value is Number || value is Boolean || value is Char || value is Enum<*> -> value

        // Function types — share by reference (configuration lambdas)
        value is Function<*> -> value

        // Pipe subclasses — recursive clone using the actual runtime class (not constructPipeFromTemplate
        // which uses the reified type parameter and would create a base Pipe instead of the subclass)
        value is Pipe -> cloneInstanceWith(value, visited)
        // P2PInterface implementations (Pipeline, Manifold, Junction, DistributionGrid, etc.) — recursive clone
        value is com.TTT.P2P.P2PInterface -> cloneInstanceWith(value, visited)

        // Preserve JVM data-class precedence. In Native Image, Kotlin reflection may not have metadata
        // for a runtime collection implementation (for example EmptyMap); treat that specific failed
        // classification as a non-data value so the collection cases below still provide the fallback.
        isDataClassForClone(value) -> value.deepCopy()

        // Collections are the fallback when a runtime implementation lacks Kotlin data-class metadata.
        value is MutableList<*> -> value.map { item -> if(item != null) cloneValueBounded(item, visited, depth + 1) else null }.toMutableList()
        value is List<*> -> value.map { item -> if(item != null) cloneValueBounded(item, visited, depth + 1) else null }
        value is MutableSet<*> -> value.map { item -> if(item != null) cloneValueBounded(item, visited, depth + 1) else null }.toMutableSet()
        value is Set<*> -> value.map { item -> if(item != null) cloneValueBounded(item, visited, depth + 1) else null }.toSet()
        value is MutableMap<*, *> -> (value as MutableMap<Any?, Any?>).entries.associate { (k, v) ->
            k to if(v != null) cloneValueBounded(v, visited, depth + 1) else null
        }.toMutableMap()
        value is Map<*, *> -> value.entries.associate { (k, v) ->
            k to if(v != null) cloneValueBounded(v, visited, depth + 1) else null
        }

        // Non-data class with no-arg constructor — recursive structural clone
        else ->
        {
            try
            {
                val constructor = value::class.java.getDeclaredConstructor()
                constructor.isAccessible = true
                cloneInstanceWith(value, visited)
            }
            catch(_: NoSuchMethodException)
            {
                // No no-arg constructor — share by reference (external resource)
                value
            }
        }
    }
}

/** Preserve data-class precedence while avoiding Kotlin metadata lookup on stdlib collection implementations. */
private fun isDataClassForClone(value: Any): Boolean
{
    // Kotlin's EmptyMap/EmptyList/EmptySet implementations can throw KotlinReflectionInternalError in
    // Native Image because their implementation metadata is not part of the application reflection set.
    // They are collection values, not user data classes; classify them directly without weakening metadata
    // failures for application classes or changing data classes that implement collection interfaces.
    if(isNativeImageCode() &&
        (value is Collection<*> || value is Map<*, *>) &&
        value.javaClass.name.startsWith("kotlin.collections."))
    {
        return false
    }

    return value::class.isData
}

/**
 * Uses reflection to reconstruct JSON from extracted data based on target class structure.
 * Attempts to match extracted keys to class properties and build valid JSON.
 */
@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> reflectionBasedReconstruct(malformedJson: String): T?
{
    val extracted = extractJsonData(malformedJson)
    if(extracted.isEmpty()) return null
    
    try {
        val clazz = T::class.java
        val reconstructed = mutableMapOf<String, Any?>()
        
        // Get all declared fields from the class
        clazz.declaredFields.forEach { field ->
            val fieldName = field.name
            val extractedValue = extracted[fieldName]
            
            if(extractedValue != null)
            {
                // Convert string value to appropriate type
                val convertedValue = when(field.type) {
                    Boolean::class.java -> extractedValue.lowercase() == "true"
                    Int::class.java -> extractedValue.toIntOrNull()
                    Double::class.java -> extractedValue.toDoubleOrNull()
                    Float::class.java -> extractedValue.toFloatOrNull()
                    Long::class.java -> extractedValue.toLongOrNull()
                    String::class.java -> extractedValue
                    else -> {
                        // Handle nested objects by recursively extracting
                        if(extractedValue.startsWith("{") && extractedValue.endsWith("}"))
                        {
                            extractJsonData(extractedValue)
                        } else extractedValue
                    }
                }
                reconstructed[fieldName] = convertedValue
            }
        }
        
        // Direct serialization and deserialization to break cycle
        val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
            explicitNulls = false
            coerceInputValues = true
            allowSpecialFloatingPointValues = true
            allowStructuredMapKeys = true
            allowComments = true
            useArrayPolymorphism = true
            decodeEnumsCaseInsensitive = true
            useAlternativeNames = true
            allowTrailingComma = true
        }
        
        val jsonString = try {
            json.encodeToString(reconstructed)
        }
        catch(e: Exception)
        {
            return null
        }
        
        return try {
            json.decodeFromString<T>(jsonString)
        }
        catch(e: Exception)
        {
            null
        }
        
    }
    catch(e: Exception)
    {
        return null
    }
}


/**
 * Construct a new pipe using a prior pipe as a template. Allows for any valid pipe class to be passed as the template
 * to return, and returns a new copied pipe cast to that type.
 */
inline fun <reified T : Any> constructPipeFromTemplate(
    template : Pipe, copyFunctions: Boolean = false,
    copyPipes: Boolean = false,
    copyMetadata: Boolean = false) : T?
{
    // 1. Create a fresh instance of the target type T using reflection
    val kClass = T::class
    val newPipeInstance = try {
        kClass.java.getDeclaredConstructor().newInstance()
    }
    catch(e: Exception)
    {
        // Fallback to null if instantiation fails
        null
    } ?: return null

    // 2. Copy serializable properties via reflection
    kClass.memberProperties.forEach { prop ->
        if(prop is KMutableProperty1<*, *>)
        {
            // Check if the property is marked as transient (skip these by default to match serialization behavior)
            val isTransient = prop.annotations.any { 
                it.annotationClass.qualifiedName?.contains("Transient") == true 
            }
            
            if(!isTransient)
            {
                try {
                    prop.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    val value = (prop as KProperty1<Any, Any?>).get(template)
                    
                    // Deep copy the value if it's a data class or collection to ensure independence
                    val copiedValue = value?.deepCopy()
                    
                    @Suppress("UNCHECKED_CAST")
                    (prop as KMutableProperty1<Any, Any?>).set(newPipeInstance, copiedValue)
                }
                catch(e: Exception)
                {
                    // Skip if property is not accessible or not settable in this context
                }
            }
        }
    }

    // 3. Re-apply flags logic for non-serializable content (functions, sub-pipes, metadata)
    if(newPipeInstance is Pipe)
    {
        if(copyFunctions)
        {
            template.validatorFunction?.let { newPipeInstance.validatorFunction = it }
            template.transformationFunction?.let { newPipeInstance.transformationFunction = it }
            template.preValidationFunction?.let { newPipeInstance.preValidationFunction = it }
            template.preValidationMiniBankFunction?.let { newPipeInstance.preValidationMiniBankFunction = it }
            template.preInvokeFunction?.let { newPipeInstance.preInvokeFunction = it }
            template.preInitFunction?.let { newPipeInstance.preInitFunction = it }
            template.onFailure?.let { newPipeInstance.onFailure = it }
            template.postGenerateFunction?.let { newPipeInstance.postGenerateFunction = it }
            template.messageFunction?.let { newPipeInstance.messageFunction = it }
        }

        if(copyMetadata)
        {
            for(it in template.pipeMetadata)
            {
                newPipeInstance.pipeMetadata[it.key] = it.value
            }
        }

        if(copyPipes)
        {
            template.validatorPipe?.let { newPipeInstance.validatorPipe = it }
            template.transformationPipe?.let { newPipeInstance.transformationPipe = it }
            template.branchPipe?.let { newPipeInstance.branchPipe = it }
            template.reasoningPipe?.let { newPipeInstance.reasoningPipe = it }
        }
    }

    return newPipeInstance as? T
}

/** Runtime-class form of [constructPipeFromTemplate] used by the native ABI class-name boundary. */
internal fun constructPipeFromTemplateWithClass(
    kClass: KClass<*>,
    template: Pipe,
    copyFunctions: Boolean = false,
    copyPipes: Boolean = false,
    copyMetadata: Boolean = false,
): Any?
{
    val newPipeInstance = try {
        kClass.java.getDeclaredConstructor().newInstance()
    }

    catch(_: Exception)
    {
        null
    } ?: return null

    kClass.memberProperties.forEach { prop ->
        if(prop is KMutableProperty1<*, *>)
        {
            val isTransient = prop.annotations.any {
                it.annotationClass.qualifiedName?.contains("Transient") == true
            }

            if(!isTransient)
            {
                try {
                    prop.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    val value = (prop as KProperty1<Any, Any?>).get(template)
                    val copiedValue = value?.deepCopy()
                    @Suppress("UNCHECKED_CAST")
                    (prop as KMutableProperty1<Any, Any?>).set(newPipeInstance, copiedValue)
                }

                catch(_: Exception) { }
            }
        }
    }

    val newPipe = newPipeInstance as? Pipe ?: return newPipeInstance
    if(copyFunctions)
    {
        template.validatorFunction?.let { newPipe.validatorFunction = it }
        template.transformationFunction?.let { newPipe.transformationFunction = it }
        template.preValidationFunction?.let { newPipe.preValidationFunction = it }
        template.preValidationMiniBankFunction?.let { newPipe.preValidationMiniBankFunction = it }
        template.preInvokeFunction?.let { newPipe.preInvokeFunction = it }
        template.preInitFunction?.let { newPipe.preInitFunction = it }
        template.onFailure?.let { newPipe.onFailure = it }
        template.postGenerateFunction?.let { newPipe.postGenerateFunction = it }
    }

    if(copyMetadata)
    {
        for(metadata in template.pipeMetadata)
        {
            newPipe.pipeMetadata[metadata.key] = metadata.value
        }
    }

    if(copyPipes)
    {
        template.validatorPipe?.let { newPipe.validatorPipe = it }
        template.transformationPipe?.let { newPipe.transformationPipe = it }
        template.branchPipe?.let { newPipe.branchPipe = it }
        template.reasoningPipe?.let { newPipe.reasoningPipe = it }
    }

    return newPipe
}


/**
 * Returns the user's home folder. Or the document folder on Windows.
 * This function expects that standard naming conventions are used.
 * Bizzare non-standard naming conventions are not supported, and it's the user's fault
 * if they do not comply.
 */
fun getHomeFolder(): File {
    val os = System.getProperty("os.name")
    return if(os.contains("Windows")) {
        File(System.getenv("USERPROFILE"))
    }
    else
    {
        File(System.getProperty("user.home"))
    }
}


/**
 * Copy file in one directory to another. Only unix is supported.
 * @param starPath The path of the file to copy.
 * @param destPath The path to copy the file to.
 */
fun copyFile(starPath : String, destPath : String)
{

    try {
        val targetFile = File(destPath)
        val sourceFile = File(starPath)
        sourceFile.copyTo(targetFile, overwrite = false)
    }
    catch(e: NoSuchFileException)
    {
        println("Error: Source file not found: ${e.message}")
    }
    catch(e: FileAlreadyExistsException)
    {
        println("Error: Destination file already exists: ${e.message}")
    }
    catch(e: FileSystemException)
    {
        println("Error: Failed to create target directory: ${e.message}")
    }
    catch(e: IOException)
    {
        println("Error: I/O error occurred: ${e.message}")
    }
    catch(e: Exception)
    {
        println("Unexpected error: ${e.message}")
    }

}



/**
 * Copy directory in one directory to another. Only unix is supported.
 * @param starPath The path of the directory to copy.
 * @param destPath The path to copy the directory to.
 */
fun copyDir(starPath : String, destPath : String)
{
    //File(starPath).copyRecursively(File(destPath), true)

    File(starPath).copyRecursively(
        File(destPath),
        overwrite = true,
        onError = { file, exception -> copyDirectoryErrorAction(file, exception) }
    )
}

private fun copyDirectoryErrorAction(file: File, exception: Throwable): OnErrorAction =
    when(exception)
    {
        is AccessDeniedException -> {
            println("Error copying $file: Permission denied")
            OnErrorAction.SKIP
        }

        is IOException -> {
            println("Error copying $file: I/O error: ${exception.message}")
            OnErrorAction.SKIP // Or consider retrying with a delay
        }

        is SecurityException -> {
            println("Error copying $file: Security violation: ${exception.message}")
            OnErrorAction.SKIP // Or log and skip, depending on the severity
        }

        else -> {
            println("Unexpected error copying $file: ${exception.message}")
            OnErrorAction.SKIP // Log the error and terminate to prevent further issues
        }
    }



fun deleteDir(path : String)
{
    try
    {
        File(path).deleteRecursively()
    }
    catch(e : AccessDeniedException)
    {
        println("Error deleting $path: Permission denied")
        OnErrorAction.SKIP
    }
    catch(e : IOException)
    {
        println("Error deleting $path: I/O error: ${e.message}")
        OnErrorAction.SKIP
    }
    catch(e : SecurityException)
    {
        println("Error deleting $path: Security violation: ${e.message}")
        OnErrorAction.SKIP
    }
    catch(e : Exception)
    {
        println("Unexpected error deleting $path: ${e.message}")
        OnErrorAction.SKIP
    }

}


/**
 * Execute a bash command.
 * @param command The command to execute. Does not pipe buffer output. Will stall the thread until
 * the command has finished.
 * @return The exit value of the command.
 */
fun executeBashCommand(command : String) : Int
{
    val process = ProcessBuilder(*command.split("\\s+".toRegex()).toTypedArray())
        .inheritIO()
        .start()
    process.waitFor()
    return process.exitValue()
}


/**
 * Find a file cascading up the directory tree. This is required because we don't know where the program's working dir
 * is compared to where our target file might be up above. This can even vary from running as jar, or as gradlew, or even
 * as a docker container.
 * @param path The path to start from.
 * @return The file found.
 */
fun findFileCascading(path : String) : File
{
    var mutablePath = path
    val maxIterations = 10
    var iterations = 0

    while(!File(mutablePath).exists())
    {
        mutablePath = "../$mutablePath"

        if(iterations > maxIterations)
        {
            return File("") //Return empty if we exceed the max limit.
        }

        iterations++
    }

    return File(mutablePath)
}


//Get the program's working directory
fun getWorkingDirectory() : String
{
    return File(".").absolutePath.removeSuffix(".")
}


/**
 * Write a string to a file with a Unix filepath.
 *
 * @param filepath The Unix filepath to write to.
 * @param content The string to write to the file.
 */
fun writeStringToFile(filepath: String, content: String)
{
    // Expand a leading "~" or "~/" to the user's home directory. Without this,
    // the File constructor interprets the path literally relative to the process
    // working directory, so `~/.TPipe-Debug/traces/...` silently ends up in
    // `<cwd>/~/.TPipe-Debug/traces/...` (verified: trace HTML files were being
    // written there instead of `$HOME/.TPipe-Debug/traces/...`).
    val expanded = if (filepath.startsWith("~/") || filepath == "~")
    {
        System.getProperty("user.home") + filepath.substring(1)
    }
    else
    {
        filepath
    }
    val file = File(expanded)
    val parentDir = file.parentFile
    if (parentDir != null && !parentDir.exists())
    {
        if (!parentDir.mkdirs())
        {
            throw error("Unable to create directory ${parentDir.absolutePath} to store file $filepath in writeStringToFile @ Util.kt")
        }
    }
    file.writeText(content)
}



/**
 * Read a string from a file with a Unix filepath.
 *
 * @param filepath The Unix filepath to read from.
 *
 * @return The string read from the file.
 */
fun readStringFromFile(filepath: String): String {

    if(File(filepath).exists() && File(filepath).isFile && File(filepath).canRead())
    {
        return File(filepath).readText()
    }

    return ""

}


/**
 * Launch a program with a given path and arguments.
 * All inputs and outputs will be redirected.
 * The new program will block until it finishes.
 * @param path The path to the program to launch.
 * @param args The arguments to pass to the program.
 */
fun launchProgram(path : MutableList<String>)
{

    //Launch the program and block our process until it finishes.
    val builder = ProcessBuilder(path)
    builder.redirectOutput(ProcessBuilder.Redirect.INHERIT)
    builder.redirectError(ProcessBuilder.Redirect.INHERIT)
    builder.redirectInput(ProcessBuilder.Redirect.INHERIT)
    //println(builder.command())
    val process = builder.start()
    process.waitFor()
}


/**
 * Data class to hold the result of an async program execution.
 * 
 * @param exitCode The exit code returned by the program.
 * @param output The combined stdout and stderr output as a string.
 * @param success Whether the program executed successfully (exit code 0).
 */
data class ProgramResult(
    val exitCode: Int,
    val output: String,
    val success: Boolean = exitCode == 0
)

/**
 * Launch a program asynchronously with output capture.
 * Returns a Deferred that can be awaited or run in the background.
 * All program output (stdout and stderr) is captured and returned as a string.
 * 
 * @param path The list containing the program path and arguments.
 * @return A Deferred<ProgramResult> that can be awaited for the result.
 */
suspend fun launchProgramAsync(path: MutableList<String>): Deferred<ProgramResult> = coroutineScope {
    async(Dispatchers.IO) {
        try {
            val builder = ProcessBuilder(path)
            builder.redirectErrorStream(true) // Combine stderr with stdout
            val process = builder.start()
            
            val output = StringBuilder()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            
            // Read output in a separate coroutine to avoid blocking
            val outputJob = async {
                reader.use { r ->
                    r.lineSequence().forEach { line ->
                        output.appendLine(line)
                    }
                }
            }
            
            // Wait for process completion
            val exitCode = withContext(Dispatchers.IO) {
                process.waitFor()
            }
            
            // Ensure output reading is complete
            outputJob.await()
            
            ProgramResult(exitCode, output.toString())
        }
        catch(e: Exception)
        {
            ProgramResult(-1, "Error executing program: ${e.message}")
        }
    }
}

/**
 * Launch a program asynchronously and immediately await the result.
 * Convenience function for when you want async execution but need to wait for completion.
 * 
 * @param path The list containing the program path and arguments.
 * @return The ProgramResult containing exit code and captured output.
 */
suspend fun launchProgramAwait(path: MutableList<String>): ProgramResult
{
    return launchProgramAsync(path).await()
}


/**
 * Get the line ending of a string.
 * @param fileString The string to get the line ending from.
 * @return The line ending of the string.
 */
fun getLineEnding(fileString : String) : LineEnding
{
    if(fileString.contains("\r\n"))
    {
        return LineEnding.Windows
    }
    else if(fileString.contains("\n"))
    {
        return LineEnding.Unix
    }
    else if(fileString.contains("\r"))
    {
        return LineEnding.Mac
    }
    else
    {
        return LineEnding.Unknown
    }
}


fun convertLineEnding(filePath: File) : Boolean
{
    val fileString = filePath.readText()
    val lineEnding = getLineEnding(fileString)

    if(lineEnding == LineEnding.Unknown)
    {
        println("Unknown line ending found @ convertLineEnding in Util.kt")
        return false
    }

    if(lineEnding == LineEnding.Mac)
    {
        filePath.writeText(fileString.replace("\r", "\n"))
        println("Converting mac line endings in $filePath")
        return true
    }

    return true //Valid if unix or windows already.
}



/**
 * Return a list of directories in a given directory recursively.
 * @param root The root directory to start from.
 * @return A list of directories in the root directory.
 */
fun getDirRecursive(root : File) : List<File>
{
    return root.walk().toList()
}


/**
 * Return the os that unreal editor is running on.
 * @since This is only used for the editor. Package platforms such as ios and android are not supported.
 * when setting up build strings for those platforms you need to type them directly into the string formatter.
 */
fun getOs() : String
{
    val os = System.getProperty("os.name").lowercase()
    return when(os) {
        "linux" -> "Linux"
        "mac os x" -> "Mac"
        else -> "Win64"
    }
}


/**
 * Splits a path string stored in the config file back into two separate strings.
 * @return A map containing the path and arguments. The key is the path to the program and the value is the arguments.
 * This is required because ProcessBuilder does not support passing arguments as a single string.
 */
fun splitProgramString(programString: String): MutableList<String>
{
    val first = programString.split(Regex("(?<!\\\\)\\s+")).toSet().toCollection(ArrayList()).toMutableList()
    val newList = mutableListOf<String>()
    for(i in first)
    {
        newList.add(i)
    }

    return newList

}


/**
 * Used to parse through any remaining arguments. Gather all of them and then push them back as a string.
 * This is useful specifically for extra build flags you want to pass into UAT.
 * @param args The list of arguments to parse through.
 * @param index The index to start at.
 */
fun getStringFromArgsbyIndex(args : List<String>, index : Int) : String
{
    var output = ""

    for(i in index until args.size)
    {
        output = "$output ${args[i]}"
    }

    return output
}


fun clearScreen()
{
    when(System.getProperty("os.name"))
    {
        "Linux", "Mac OS X" -> Runtime.getRuntime().exec("clear")
        "Windows" -> Runtime.getRuntime().exec("cls")
        else -> println("Unsupported operating system")
    }
}



/**
 * Find a string inside a list. Matches if an element contains any part of the substring.
 * @param list The list to search in.
 * @param target The string to search for.
 * @return The index of the string in the list, or -1 if not found.
 */
fun findSubStringInList(list : List<String>, target : String) : Int
{
    var index = 0

    for(i in list.indices)
    {
        if(list[i].contains("$target"))
        {
            return index;
        }

        index += 1
    }

    return -1
}


/**
 * Find a string inside a list, and return that string. Matches if an element contains any part of the substring.
 * @param list The list to search in.
 * @param value The string to search for.
 * @return The string in the list that matches, or an empty string if not found.
 */
fun getSubStringInList(list : List<String>, value : String) : String
{
    val index = com.TTT.Util.findSubStringInList(list, value)

    if(index != -1)
    {
        return list[index]
    }

    return ""
}


/**
 * Combine one list into another preventing any duplicate values from being added in.
 */
fun combine(listA: List<String>, listB: List<String>) : List<String>
{
    val mergeList : MutableList<String> = listA.toMutableList()

    for(i in listB)
    {
        if(!mergeList.contains(i))
        {
            mergeList.add(i)
        }
    }

    return mergeList.toList()
}

/**
 * Copies an entire pipeline by iterating through all pipes and using constructPipeFromTemplate()
 * to fully copy each pipe and rebuild a brand new pipeline.
 *
 * @param originalPipeline The pipeline to copy.
 * @param copyFunctions Whether to copy function references from the original pipes.
 * @param copyPipes Whether to copy pipe references from the original pipes.
 * @return A new pipeline that is a complete copy of the original.
 */
fun copyPipeline(originalPipeline: Pipeline, copyFunctions: Boolean = false, copyPipes: Boolean = false): Pipeline
{
    val newPipeline = Pipeline()

    // Copy pipeline-level properties
    newPipeline.setPipelineName(originalPipeline.pipelineName)
    newPipeline.context = originalPipeline.context

    // Copy all pipes using constructPipeFromTemplate
    for(originalPipe in originalPipeline.getPipes())
    {
        val copiedPipe = constructPipeFromTemplate<Pipe>(originalPipe, copyFunctions, copyPipes)
        if(copiedPipe != null)
        {
            newPipeline.add(copiedPipe)
        }
    }

    return newPipeline
}


/**
 * Finds the smallest context window size from a list of pipes. This is often necessary when mixing different llm
 * models together. In those cases prompts would need to be truncated to fit in the given space allotted.
 *
 * @param pipes The list of pipes to search through.
 * @return The smallest context window size found.
 */
fun getLowestContextWindowSize(pipes:  List<Pipe>) : Int
{
    var lowest = Int.MAX_VALUE
    for(pipe in pipes)
    {
        val pipeSettings = pipe.toPipeSettings()
        val contextWindowSize = pipeSettings.contextWindowSize ?: Int.MAX_VALUE
        if(contextWindowSize < lowest)
        {
            lowest = contextWindowSize
        }
    }

    return lowest
}


/**
 * Removes the first occurrence of a target string and everything after it from the input string.
 * 
 * @param input The input string to process
 * @param target The target string to find and remove (along with everything after it)
 * @return The input string with the target and everything after it removed, or the original string if target not found
 */
fun removeFromFirstOccurrence(input: String, target: String): String {
    val index = input.indexOf(target)
    return if(index != -1) {
        input.substring(0, index)
    }
    else
    {
        input
    }
}


/**
 * Get the paths to all files in a given directory and returns those paths as a list.
 * @param directoryPath The path to the directory.
 * @return A list of file paths.
 */
fun getAllFilePaths(directoryPath: String): List<String> {
    val directory = File(directoryPath)
    if(!directory.exists() || !directory.isDirectory)
    {
        return emptyList()
    }

    return directory.walk()
        .filter { it.isFile }
        .map { it.absolutePath }
        .toList()
}


/**
 * Deletes a file given its path.
 * @param filePath The absolute path to the file to delete.
 * @return True if the file was successfully deleted, false otherwise.
 */
fun deleteFile(filePath: String): Boolean {
    val file = File(filePath)
    if(!file.exists())
    {
        println("Error: File not found at $filePath")
        return false
    }
    if(!file.isFile)
    {
        println("Error: Path $filePath is not a file.")
        return false
    }
    try {
        return file.delete()
    }
    catch(e: SecurityException)
    {
        println("Error deleting file $filePath: Permission denied. ${e.message}")
        return false
    }
    catch(e: Exception)
    {
        println("Unexpected error deleting file $filePath: ${e.message}")
        return false
    }
}


/**
 * Convince function to allow the automation of creating a dummy pipe to hold a container pointer. Useful for adding
 * to a pipeline as a one off when you want to route to a complex container.
 *
 * @param ptr Reference to the container pointer object cast to [P2PInterface]
 * @param pipeNameRef Optional pipe name for cleaner and more readable trace files.
 *
 * @return Returns a dummy pipe which is just an empty pipe object with the container pointer assigned to it.
 */
fun createContainerPtr(ptr: P2PInterface, pipeNameRef: String = "") : DummyPipe
{
    return DummyPipe().apply {
        setContainerPtr(ptr)
        setPipeName(pipeNameRef.ifEmpty { "ContainerPtr" })
    }
}

/**
 * Convince function that creates a dummy pipeline that houses a container ptr inside of it. Useful for handling cases like
 * [com.TTT.Pipeline.Connector] and [com.TTT.Pipeline.Splitter] which only accept pipelines.
 *
 * @param ptr P2PInterface object we're pointing to.
 * @param dummyPipe Optional, allows the dummy pipe to be created prior if desired.
 * @param pipelineName Optional, Useful for tracing.
 */
fun createContainerPtrAsPipeline(ptr: P2PInterface, dummyPipe: DummyPipe? = null, pipelineName: String = "") : Pipeline
{
    return Pipeline().apply {
        setPipelineName(pipelineName.ifEmpty { "ContainerPtrPipeline" }) //Define if supplied.

        //Automap or create new if not supplied.
        val internalPipe = dummyPipe ?: createContainerPtr(ptr, "$pipelineName-dummy-pipe")
        add(internalPipe)
    }
}
