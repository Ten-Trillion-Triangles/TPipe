package com.TTT.MCP.Client

import com.TTT.PipeContextProtocol.DynamicFunctionHandler
import com.TTT.PipeContextProtocol.FunctionRegistry
import com.TTT.PipeContextProtocol.FunctionSignature
import com.TTT.PipeContextProtocol.ParamType
import com.TTT.PipeContextProtocol.ParameterInfo
import com.TTT.PipeContextProtocol.PcpContext
import com.TTT.PipeContextProtocol.ReturnTypeInfo
import com.TTT.PipeContextProtocol.TPipeContextOptions
import com.TTT.PipeContextProtocol.bindDynamicFunction
import com.TTT.PipeContextProtocol.fromFunctionSignature
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Binds MCP tools from any transport (Streamable HTTP, stdio, etc.) into a [PcpContext].
 *
 * Tracks registered signatures so rebinding the same tool is idempotent, collisions with
 * other bindings fail loudly, and closing the owning client unregisters its functions.
 */
internal class McpPcpToolBinder(
    private val listTools: suspend () -> List<Tool>,
    private val callTool: suspend (name: String, arguments: Map<String, Any?>) -> String
)
{
    private val boundFunctions = ConcurrentHashMap<String, FunctionSignature>()

    /**
     * Discover tools via [listTools] and bind each one to [context] under [namespacePrefix].
     *
     * @param context Context receiving the bound functions.
     * @param namespacePrefix Optional prefix prepended to exposed PCP function names.
     * @return The supplied [context] after binding.
     */
    suspend fun bindToolsToPcp(context: PcpContext, namespacePrefix: String?): PcpContext
    {
        listTools().forEach { tool ->
            val exposedName = namespacePrefix.orEmpty() + tool.name
            val signature = tool.toFunctionSignature().copy(name = exposedName)
            val existing = FunctionRegistry.getSignature(exposedName)
            if(existing != null)
            {
                require(boundFunctions[exposedName] == signature && existing == signature) {
                    "MCP tool '$exposedName' is already registered by another binding."
                }

                context.addTPipeOption(TPipeContextOptions().fromFunctionSignature(signature))
                return@forEach
            }

            val handler: DynamicFunctionHandler = { arguments ->
                val typedArguments = signature.parameters.mapNotNull { parameter ->
                    arguments[parameter.name]?.let { value ->
                        parameter.name to value.toMcpArgument(parameter.type)
                    }
                }.toMap()
                callTool(tool.name, typedArguments)
            }
            context.bindDynamicFunction(exposedName, signature, handler)
            boundFunctions[exposedName] = signature
        }

        return context
    }

    /**
     * Unregister all functions previously bound by this binder from [FunctionRegistry].
     */
    fun unbindAll()
    {
        boundFunctions.forEach { (name, signature) ->
            FunctionRegistry.unregisterFunction(name, signature)
        }

        boundFunctions.clear()
    }
}

/**
 * Convert an MCP SDK [Tool] definition into a PCP [FunctionSignature].
 *
 * @return Signature preserving parameter types, optionality, enums, and descriptions.
 */
internal fun Tool.toFunctionSignature(): FunctionSignature
{
    val properties: JsonObject = inputSchema.properties ?: JsonObject(emptyMap())
    val parameters = properties.map { (name, definition) ->
        val objectDefinition = definition as? JsonObject
        val enumValues = objectDefinition?.get("enum")?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        ParameterInfo(
            name = name,
            type = objectDefinition?.get("type").toPcpType(enumValues),
            kotlinType = objectDefinition?.get("type").toPcpKotlinType(enumValues),
            isOptional = name !in inputSchema.required.orEmpty(),
            enumValues = enumValues,
            description = objectDefinition?.get("description")?.jsonPrimitive?.content.orEmpty()
        )
    }

    return FunctionSignature(
        name = name,
        parameters = parameters,
        returnType = ReturnTypeInfo(ParamType.String, "kotlin.String", isNullable = false),
        description = description.orEmpty()
    )
}

private fun JsonElement?.schemaType(): String? = when(this)
{
    is JsonPrimitive -> content.takeIf { it != "null" }
    is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.content }
        .filter { it != "null" }
        .singleOrNull()
    is JsonObject -> this["type"].schemaType()
    else -> null
}

private fun JsonElement?.toPcpType(enumValues: List<String>): ParamType = when {
    enumValues.isNotEmpty() -> ParamType.Enum
    schemaType() == "integer" -> ParamType.Int
    schemaType() == "number" -> ParamType.Float
    schemaType() == "boolean" -> ParamType.Bool
    schemaType() == "array" -> ParamType.List
    schemaType() == "object" -> ParamType.Map
    schemaType() == "string" -> ParamType.String
    else -> ParamType.Any
}

internal fun JsonElement?.toPcpKotlinType(enumValues: List<String>): String = when {
    enumValues.isNotEmpty() -> "kotlin.String"
    schemaType() == "integer" -> "kotlin.Int"
    schemaType() == "number" -> "kotlin.Double"
    schemaType() == "boolean" -> "kotlin.Boolean"
    schemaType() == "array" -> "kotlin.collections.List<kotlin.Any?>"
    schemaType() == "object" -> "kotlin.collections.Map<kotlin.String, kotlin.Any?>"
    schemaType() == "string" -> "kotlin.String"
    else -> "kotlin.Any"
}

/** Preserve the existing internal schema-helper call shape for module tests and adapters. */
internal fun String?.toPcpKotlinType(enumValues: List<String>): String = when {
    enumValues.isNotEmpty() -> "kotlin.String"
    this == "integer" -> "kotlin.Int"
    this == "number" -> "kotlin.Double"
    this == "boolean" -> "kotlin.Boolean"
    this == "array" -> "kotlin.collections.List<kotlin.Any?>"
    this == "object" -> "kotlin.collections.Map<kotlin.String, kotlin.Any?>"
    this == "string" -> "kotlin.String"
    else -> "kotlin.Any"
}

internal fun String.toMcpArgument(type: ParamType): Any? = when(type)
{
    ParamType.String, ParamType.Enum -> this
    ParamType.Int -> toIntOrNull()
        ?: throw IllegalArgumentException("Expected an integer MCP argument, got '$this'.")
    ParamType.Float -> toDoubleOrNull()
        ?: throw IllegalArgumentException("Expected a number MCP argument, got '$this'.")
    ParamType.Bool -> when(lowercase())
    {
        "true" -> true
        "false" -> false
        else -> throw IllegalArgumentException("Expected a boolean MCP argument, got '$this'.")
    }
    ParamType.List -> parseNativeJsonArgument(this) as? List<*>
        ?: throw IllegalArgumentException("Expected a JSON array MCP argument.")
    ParamType.Map, ParamType.Object -> parseNativeJsonArgument(this) as? Map<*, *>
        ?: throw IllegalArgumentException("Expected a JSON object MCP argument.")
    ParamType.Any -> runCatching { parseNativeJsonArgument(this) }.getOrElse { this }
}

private fun parseNativeJsonArgument(value: String): Any? =
    Json.parseToJsonElement(value).toNativeMcpValue()

private fun JsonElement.toNativeMcpValue(): Any? = when(this)
{
    JsonNull -> null
    is JsonObject -> mapValues { (_, value) -> value.toNativeMcpValue() }
    is JsonArray -> map { it.toNativeMcpValue() }
    is JsonPrimitive -> if(isString)
    {
        content
    }

    else
    {
        booleanOrNull ?: longOrNull ?: doubleOrNull ?: content
    }
}
