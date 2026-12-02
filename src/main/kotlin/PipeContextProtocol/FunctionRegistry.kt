package com.TTT.PipeContextProtocol

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.*
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.extensionReceiverParameter
import kotlin.reflect.full.instanceParameter
import kotlin.reflect.full.valueParameters
import kotlin.reflect.jvm.javaType

/**
 * Provider-neutral handler for functions whose implementation is resolved at
 * runtime, such as a remote MCP tool.
 */
typealias DynamicFunctionHandler = suspend (Map<String, String>) -> Any?

/**
 * Thread-safe singleton registry for managing all bound native functions.
 * Provides registration, lookup, validation, and lifecycle management for
 * native functions integrated with the PCP protocol.
 */
object FunctionRegistry 
{
    private val functions = ConcurrentHashMap<String, NativeFunction>()
    private val typeConverters = mutableListOf<TypeConverter>()
    
    init 
    {
        // Initialize default type converters
        typeConverters.add(PrimitiveConverter())
        typeConverters.add(CollectionConverter())
        typeConverters.add(ObjectConverter())
    }
    
    /**
     * Register a native function with automatic signature detection.
     * Uses reflection to analyze the KFunction and create appropriate signature metadata.
     *
     * Note: passing unbound member or extension references is not supported. Bind the receiver
     * before registration (e.g. `instance::method`).
     * 
     * @param name The name to register the function under
     * @param function The KFunction to register
     * @return The generated function signature
     */
    fun registerFunction(name: String, function: KFunction<*>): FunctionSignature 
    {
        val signature = createSignatureFromKFunction(name, function)
        val wrapper = KotlinFunction(function, signature)
        functions[name] = wrapper
        return signature
    }

    /**
     * Register a member function with its live receiver already resolved.
     *
     * The receiver is retained by the wrapper and the original Kotlin
     * reflection call path remains authoritative for invocation, defaults,
     * suspend functions, and thrown exceptions.
     *
     * @param name The name to register the function under.
     * @param receiver The object on which the member function is invoked.
     * @param function An unbound member [KFunction] belonging to [receiver].
     * @return The generated function signature.
     */
    fun registerBoundFunction(
        name: String,
        receiver: Any,
        function: KFunction<*>,
    ): FunctionSignature
    {
        require(function.instanceParameter != null) {
            "Bound function '${function.name}' must have an instance receiver"
        }

        require(function.extensionReceiverParameter == null) {
            "Extension functions are not supported for native binding (${function.name})"
        }

        val instanceClassifier = function.instanceParameter?.type?.classifier as? KClass<*>
            ?: throw IllegalArgumentException("Bound function '${function.name}' has no concrete receiver type")
        require(instanceClassifier.java.isAssignableFrom(receiver.javaClass)) {
            "Receiver ${receiver.javaClass.name} is not compatible with ${instanceClassifier.qualifiedName}"
        }

        val signature = createSignatureFromKFunction(name, function)
        functions[name] = BoundKotlinFunction(receiver, function, signature)
        return signature
    }

    /**
     * Register an alternate public name for the function currently bound to [sourceName].
     * The alias captures that function object, advertises the same parameter and return
     * contract under [aliasName], and continues to invoke the captured binding if the
     * source registry entry is later replaced.
     *
     * @param aliasName Name exposed to PCP callers for the captured function.
     * @param sourceName Name of the currently registered function to capture.
     * @return The alias signature with the captured contract and alias name.
     * @throws IllegalArgumentException if either name is blank, the names are identical,
     * or no function is currently registered under [sourceName].
     */
    fun registerAlias(aliasName: String, sourceName: String): FunctionSignature
    {
        require(aliasName.isNotBlank()) { "Alias function name must not be blank." }
        require(sourceName.isNotBlank()) { "Source function name must not be blank." }
        require(aliasName != sourceName) { "Alias and source function names must differ." }

        val source = functions[sourceName]
            ?: throw IllegalArgumentException("Cannot alias unregistered function '$sourceName'.")
        val aliasSignature = source.signature.copy(name = aliasName)
        val alias = object : NativeFunction()
        {
            override val signature: FunctionSignature = aliasSignature

            override suspend fun invoke(parameters: Map<String, Any?>): Any?
            {
                return source.invoke(parameters)
            }

            override fun validate(): Boolean = source.validate()
        }

        functions[aliasName] = alias
        return aliasSignature
    }

    /**
     * Register an alias for the current source function, then remove that source binding if it still points to the
     * captured function. This lets generation-scoped callers retain the implementation without leaving its canonical
     * process-wide name callable after staging.
     *
     * @param aliasName Name exposed to callers for the captured function.
     * @param sourceName Name of the currently registered function to capture and remove.
     * @return The alias signature with the captured contract and alias name.
     * @throws IllegalArgumentException if either name is blank, the names are identical, or the source is unregistered.
     */
    fun registerAliasAndRemoveSource(aliasName: String, sourceName: String): FunctionSignature
    {
        require(aliasName.isNotBlank()) { "Alias function name must not be blank." }
        require(sourceName.isNotBlank()) { "Source function name must not be blank." }
        require(aliasName != sourceName) { "Alias and source function names must differ." }

        val source = functions[sourceName]
            ?: throw IllegalArgumentException("Cannot alias unregistered function '$sourceName'.")
        val aliasSignature = source.signature.copy(name = aliasName)
        val alias = object : NativeFunction()
        {
            override val signature: FunctionSignature = aliasSignature

            override suspend fun invoke(parameters: Map<String, Any?>): Any? = source.invoke(parameters)

            override fun validate(): Boolean = source.validate()
        }

        try
        {
            functions[aliasName] = alias
            return aliasSignature
        }
        finally
        {
            functions.remove(sourceName, source)
        }
    }
    
    /**
     * Register a lambda function with explicit signature.
     * Requires manual signature definition since lambda type information is limited.
     * 
     * @param name The name to register the lambda under
     * @param lambda The lambda function to register
     * @param signature The explicit function signature
     * @return The provided function signature
     */
    fun <T> registerLambda(name: String, lambda: T, signature: FunctionSignature): FunctionSignature 
    {
        registerLambdaWithPrevious(name, lambda, signature)
        return signature
    }

    /** Register a lambda wrapper atomically and return the replaced wrapper and new lambda. */
    internal fun <T> registerLambdaWithPrevious(
        name: String,
        lambda: T,
        signature: FunctionSignature,
    ): Pair<NativeFunction?, LambdaFunction<T>>
    {
        val wrapper = LambdaFunction(lambda, signature)
        return functions.put(name, wrapper) to wrapper
    }

    /**
     * Register a dynamic function while preserving the normal PCP signature,
     * whitelist, and parameter-validation path.
     *
     * @param name Name exposed to PCP.
     * @param signature Parameters and return metadata for the function.
     * @param handler Suspendable implementation receiving validated string values.
     * @return The registered signature.
     */
    fun registerDynamicFunction(
        name: String,
        signature: FunctionSignature,
        handler: DynamicFunctionHandler,
    ): FunctionSignature
    {
        require(name.isNotBlank()) { "Dynamic function name must not be blank." }
        require(signature.name == name) {
            "Dynamic function signature name '${signature.name}' does not match '$name'."
        }
        functions[name] = DynamicFunction(signature, handler)
        return signature
    }

    /**
     * Register an already-constructed native-function wrapper.
     *
     * This lets the C ABI callback bridge participate in the ordinary PCP
     * registry without pretending that a C function pointer is a Kotlin
     * [KFunction].
     *
     * @return the function previously registered under [name], if any.
     */
    fun registerNativeFunction(name: String, function: NativeFunction): NativeFunction? =
        functions.put(name, function)

    /**
     * Remove a registered function, optionally only when its signature still
     * matches the caller's binding.
     *
     * @param name Name of the function to remove.
     * @param expectedSignature Signature originally associated with the binding.
     * @return True when this call removed the function.
     */
    fun unregisterFunction(name: String, expectedSignature: FunctionSignature? = null): Boolean
    {
        val current = functions[name] ?: return false
        if(expectedSignature != null && current.signature != expectedSignature) return false
        return functions.remove(name, current)
    }

    /** Remove a registered function and return its wrapper for internal ABI cleanup. */
    internal fun unregisterFunctionAndGet(name: String): NativeFunction? = functions.remove(name)

    /** Remove [expectedFunction] only if it is still the registered wrapper. */
    internal fun unregisterFunctionAndGet(name: String, expectedFunction: NativeFunction): NativeFunction? =
        if(functions.remove(name, expectedFunction)) expectedFunction else null

    /** Replace [expectedFunction] only if it is still the registered wrapper. */
    internal fun replaceNativeFunctionIfCurrent(
        name: String,
        expectedFunction: NativeFunction,
        replacement: NativeFunction,
    ): Boolean = functions.replace(name, expectedFunction, replacement)
    
    /**
     * Lookup registered function by name.
     * Returns null if no function is registered with the given name.
     * 
     * @param name The name of the function to lookup
     * @return The registered NativeFunction or null if not found
     */
    fun getFunction(name: String): NativeFunction? 
    {
        return functions[name]
    }
    
    /**
     * Get function signature by name.
     */
    fun getSignature(name: String): FunctionSignature?
    {
        return functions[name]?.signature
    }
    
    /**
     * Get all registered function names.
     * Useful for debugging and PCP context generation.
     * 
     * @return Set of all registered function names
     */
    fun getFunctionNames(): Set<String> 
    {
        return functions.keys.toSet()
    }
    
    /**
     * Validate all registered functions.
     * Checks that all registered functions are properly configured and callable.
     * 
     * @return List of validation error messages, empty if all functions are valid
     */
    fun validateAll(): List<String> 
    {
        val errors = mutableListOf<String>()
        functions.forEach { (name, function) ->
            if(!function.validate())
            {
                errors.add("Function '$name' failed validation")
            }
        }
        return errors
    }
    
    /**
     * Get available type converters for parameter conversion.
     * Used by FunctionInvoker to convert PCP parameters to native types.
     *
     * @return List of available type converters
     */
    fun getTypeConverters(): List<TypeConverter>
    {
        return typeConverters.toList()
    }

    /**
     * Data class representing a function with its full metadata.
     * Used by MCP server to enumerate available tools.
     */
    data class FunctionDescriptor(
        val name: String,
        val signature: FunctionSignature,
        val isValid: Boolean
    )

    /**
     * List all registered functions with their full signatures.
     * Used by MCP server tools/list to enumerate all available functions.
     *
     * @return List of FunctionDescriptor for each registered function
     */
    fun listFunctions(): List<FunctionDescriptor>
    {
        return functions.map { (name, fn) ->
            FunctionDescriptor(name, fn.signature, fn.validate())
        }
    }

    /**
     * Clear all registered functions.
     * Useful for testing and cleanup scenarios.
     */
    fun clear() 
    {
        functions.clear()
    }
    
    /**
     * Create function signature from KFunction using reflection.
     * Analyzes parameter types and return type to generate complete signature metadata.
     */
    private fun createSignatureFromKFunction(name: String, function: KFunction<*>): FunctionSignature 
    {
        val parameters = function.valueParameters.map { param ->
            val paramType = mapKotlinTypeToParamType(param.type)
            val kotlinType = param.type.toString()
            val enumValues = extractEnumValues(param.type)

            ParameterInfo(
                name = param.name ?: "param${param.index}",
                type = paramType,
                kotlinType = kotlinType,
                isOptional = param.isOptional,
                defaultValue = null, // Kotlin defaults cannot be extracted via reflection
                enumValues = enumValues,
                description = ""
            )
        }

        val returnKotlinType = function.returnType.toString()
        val returnType = ReturnTypeInfo(
            type = mapKotlinTypeToParamType(function.returnType),
            kotlinType = returnKotlinType,
            isNullable = function.returnType.isMarkedNullable,
            description = ""
        )
        
        return FunctionSignature(
            name = name,
            parameters = parameters,
            returnType = returnType,
            description = ""
        )
    }
    
    private fun extractEnumValues(type: KType): List<String>
    {
        val classifier = type.classifier as? KClass<*>
        return if(classifier?.java?.isEnum == true) {
            classifier.java.enumConstants.map { it.toString() }
        }
        else
        {
            emptyList()
        }
    }
    
    /**
     * Map Kotlin type strings to PCP ParamType enum values.
     * Provides basic type mapping for automatic signature generation.
     */
    private fun mapKotlinTypeToParamType(type: KType): ParamType
    {
        val classifier = type.classifier as? KClass<*> ?: return ParamType.Object

        return when
        {
            classifier.java.isEnum || classifier.isSubclassOf(Enum::class) -> ParamType.Enum
            classifier == String::class -> ParamType.String
            classifier == Int::class || classifier == Long::class ||
                classifier == Short::class || classifier == Byte::class -> ParamType.Int
            classifier == Boolean::class -> ParamType.Bool
            classifier == Float::class || classifier == Double::class -> ParamType.Float
            classifier == List::class || classifier == MutableList::class -> ParamType.List
            classifier == Set::class || classifier == MutableSet::class -> ParamType.List
            classifier == Array::class -> ParamType.List
            classifier == Map::class || classifier == MutableMap::class -> ParamType.Map
            classifier == Any::class -> ParamType.Any
            classifier == Number::class -> ParamType.Float
            classifier.isSubclassOf(Collection::class) -> ParamType.List
            classifier.isSubclassOf(Map::class) -> ParamType.Map
            else -> ParamType.Object
        }
    }
}
