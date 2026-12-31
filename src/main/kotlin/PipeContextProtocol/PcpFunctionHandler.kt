package com.TTT.PipeContextProtocol

import com.TTT.Context.ContextAccessDeniedException
import com.TTT.Util.findUniqueFuzzyParamRemaps
import com.TTT.Util.normalizeCompactParamKey
import com.TTT.Util.suggestSimilarParamNames

/**
 * Handler for PCP requests that involve native function calls.
 * Integrates with existing PCP request processing pipeline to execute
 * bound native functions when requested by LLM.
 */
class PcpFunctionHandler : PcpExecutor 
{
    private val functionInvoker = FunctionInvoker()
    private val returnValueHandler = ReturnValueHandler()
    
    /**
     * Execute PCP request with context validation and function whitelist enforcement.
     * 
     * @param request The PCP request to execute
     * @param context The security context defining allowed operations
     * @return PcpRequestResult with execution results or validation errors
     */
    override suspend fun execute(request: PcPRequest, context: PcpContext): PcpRequestResult
    {
        val startTime = System.currentTimeMillis()
        
        // Check if function execution is allowed in context
        if(context.tpipeOptions.isEmpty())
        {
            return PcpRequestResult(
                success = false,
                output = "",
                executionTimeMs = System.currentTimeMillis() - startTime,
                transport = Transport.Tpipe,
                error = "Function execution not enabled in context"
            )
        }
        
        // Find matching function in context
        val functionName = request.tPipeContextOptions.functionName
        val matchingFunction = context.tpipeOptions.find { it.functionName == functionName }
        
        if(matchingFunction == null)
        {
            return PcpRequestResult(
                success = false,
                output = "",
                executionTimeMs = System.currentTimeMillis() - startTime,
                transport = Transport.Tpipe,
                error = "Function '$functionName' not in context whitelist"
            )
        }
        
        // Execute with validation (parameter validation already integrated)
        return executeSecure(request, context)
    }
    
    /**
     * Execute function with context validation.
     */
    private suspend fun executeSecure(request: PcPRequest, context: PcpContext): PcpRequestResult
    {
        val functionResponse = handleFunctionRequest(request, context.allowFuzzySuffixParamMatch)
        val nativeOutput = if(functionResponse.returnValueKey.isEmpty())
        {
            null
        }
        else
        {
            try
            {
                returnValueHandler.getReturnValue(functionResponse.returnValueKey)
            }
            finally
            {
                returnValueHandler.clearReturnValue(functionResponse.returnValueKey)
            }
        }
        
        return PcpRequestResult(
            success = functionResponse.success,
            output = functionResponse.result,
            executionTimeMs = functionResponse.executionTimeMs,
            transport = Transport.Tpipe,
            error = functionResponse.error
        ).apply {
            this.nativeOutput = nativeOutput
        }
    }
    
    /**
     * Process PCP requests containing native function calls.
     * Handles function execution and return value management.
     * 
     * @param request The PCP request from LLM
     * @return PcpFunctionResponse with execution results
     */
    suspend fun handleFunctionRequest(request: PcPRequest): PcpFunctionResponse =
        handleFunctionRequest(request, allowSuffixMatch = false)

    /**
     * Process PCP requests containing native function calls with optional suffix-token
     * fuzzy parameter matching.
     *
     * @param request The PCP request from LLM
     * @param allowSuffixMatch Whether trailing whole-token (suffix) fuzzy parameter matches
     *        are permitted (e.g., `name` -> `symbolName`). Defaults to `false`.
     * @return PcpFunctionResponse with execution results
     */
    suspend fun handleFunctionRequest(
        request: PcPRequest,
        allowSuffixMatch: Boolean
    ): PcpFunctionResponse
    {
        return try 
        {
            val functionName = request.tPipeContextOptions.functionName
            if(functionName.isEmpty())
            {
                return PcpFunctionResponse(
                    success = false,
                    result = "",
                    error = "No function name specified in request"
                )
            }
            
            // Convert arguments to parameter map
            val rawParameters = convertArgumentsToParameters(functionName, request.argumentsOrFunctionParams, request.callParams)
            val signature = getFunctionSignature(functionName)
            val parameters = if(signature != null)
            {
                normalizeNamedParameters(signature, rawParameters, allowSuffixMatch).first
            }

            else
            {
                rawParameters
            }

            // Validate function parameters
            val parameterValidation = validateFunctionParameters(functionName, parameters)
            if(!parameterValidation.isValid)
            {
                return PcpFunctionResponse(
                    success = false,
                    result = "",
                    error = parameterValidation.error ?: "Function parameter validation failed"
                )
            }
            
            // Execute the function
            val invocationResult = executeFunction(functionName, parameters)
            
            // Store return value if successful
            var returnKey = ""
            if(invocationResult.success && invocationResult.returnValue != null)
            {
                returnKey = returnValueHandler.storeReturnValue(value = invocationResult.returnValue)
            }
            
            PcpFunctionResponse(
                success = invocationResult.success,
                result = invocationResult.returnValueAsString,
                returnValueKey = returnKey,
                executionTimeMs = invocationResult.executionTimeMs,
                error = invocationResult.error
            )
        } 
        catch(e: ContextAccessDeniedException)
        {
            throw e
        }
        catch(e: Exception)
        {
            PcpFunctionResponse(
                success = false,
                result = "",
                error = "Function request handling failed: ${e.message}"
            )
        }
    }
    
    /**
     * Execute native function and return formatted response.
     * Uses FunctionInvoker to handle the actual function execution.
     * 
     * @param functionName The name of the function to execute
     * @param parameters The parameters to pass to the function
     * @return InvocationResult with execution details
     */
    private suspend fun executeFunction(functionName: String, parameters: Map<String, String>): InvocationResult 
    {
        return functionInvoker.invoke(functionName, parameters)
    }
    
    /**
     * Convert PCP argument list to parameter map.
     * Maps positional arguments to named parameters based on function signature.
     * 
     * @param functionName The name of the function to get signature for
     * @param arguments List of argument strings from PCP request
     * @return Map of parameter names to values
     */
    private fun convertArgumentsToParameters(functionName: String, arguments: List<String>, callParams: Map<String, String>): Map<String, String>
    {
        val parameters = mutableMapOf<String, String>()
        val nativeFunction = FunctionRegistry.getFunction(functionName)
        
        if(nativeFunction != null)
        {
            // Map arguments to actual parameter names from signature
            nativeFunction.signature.parameters.forEachIndexed { index, paramInfo ->
                if(index < arguments.size)
                {
                    parameters[paramInfo.name] = arguments[index]
                }
            }
        } 
        else 
        {
            // Fallback to generic parameter names
            arguments.forEachIndexed { index, value ->
                parameters["param$index"] = value
            }
        }
        
        // Merge callParams (named parameters), overriding positional ones
        callParams.forEach { (key, value) ->
            parameters[key] = value
        }

        return parameters
    }
    
    /**
     * Get stored return value by key.
     * Allows retrieval of previously stored function return values.
     * 
     * @param key The return value key
     * @return The stored return value or null if not found
     */
    fun getStoredReturnValue(key: String): Any? 
    {
        return returnValueHandler.getReturnValue(key)
    }
    
    /**
     * Validate function parameters before execution.
     */
    private fun validateFunctionParameters(functionName: String, parameters: Map<String, String>): FunctionValidationResult
    {
        // Get function signature
        val signature = getFunctionSignature(functionName)
            ?: return FunctionValidationResult(false, "Function '$functionName' not found")
        
        // Validate parameters
        return validateParameters(signature, parameters)
    }
    
    /**
     * Normalizes caller-supplied parameter keys against [signature] using deterministic,
     * fail-closed steps:
     * 1. Unique compact case/separator remap (`symbol_name` -> `symbolName`).
     * 2. Unambiguous fuzzy remap (`symbol` -> `symbolName`, `symblName` -> `symbolName`).
     */
    private fun normalizeNamedParameters(
        signature: FunctionSignature,
        parameters: Map<String, String>,
        allowSuffixMatch: Boolean
    ): Pair<Map<String, String>, List<String>>
    {
        val declaredNames = signature.parameters.map { it.name }.toSet()
        if(parameters.isEmpty() || declaredNames.isEmpty())
        {
            return parameters to emptyList()
        }

        val updated = LinkedHashMap<String, String>(parameters)
        val rules = mutableListOf<String>()
        val normalizedIndex = declaredNames.groupBy { normalizeCompactParamKey(it) }

        // Step A: unique case/separator remap.
        for(key in updated.keys.toList())
        {
            if(key in declaredNames)
            {
                continue
            }

            val matches = normalizedIndex[normalizeCompactParamKey(key)] ?: continue
            if(matches.size == 1)
            {
                val canonical = matches[0]
                if(!updated.containsKey(canonical))
                {
                    val value = updated.remove(key) ?: continue
                    updated[canonical] = value
                    rules.add("pcp_key_case_remap:$key->$canonical")
                }
            }
        }

        // Step B: unambiguous fuzzy remap against unset declared parameters.
        val remainingUnknown = updated.keys.filter { it !in declaredNames }
        val unsetDeclared = declaredNames.filter { !updated.containsKey(it) }
        val fuzzyRemaps = findUniqueFuzzyParamRemaps(remainingUnknown, unsetDeclared, allowSuffixMatch)
        for((fromKey, toKey) in fuzzyRemaps)
        {
            val value = updated.remove(fromKey) ?: continue
            updated[toKey] = value
            rules.add("pcp_fuzzy_param_remap:$fromKey->$toKey")
        }

        return updated to rules
    }

    /**
     * Validate function parameters against signature.
     */
    private fun validateParameters(signature: FunctionSignature, parameters: Map<String, String>): FunctionValidationResult
    {
        val declaredNames = signature.parameters.map { it.name }.toSet()
        val unexpectedKeys = parameters.keys.filter { it !in declaredNames }

        // Check each parameter in signature
        for(paramInfo in signature.parameters)
        {
            val paramName = paramInfo.name
            val providedValue = parameters[paramName]
            
            // Check required parameters
            if(!paramInfo.isOptional && providedValue == null)
            {
                val baseError = "Missing required parameter: $paramName"
                val detail = if(unexpectedKeys.isNotEmpty())
                {
                    val suggestions = unexpectedKeys
                        .flatMap { suggestSimilarParamNames(it, declaredNames) }
                        .distinct()
                    val suggestionSuffix = if(suggestions.isNotEmpty())
                    {
                        "; did you mean ${suggestions.joinToString(", ")}?"
                    }

                    else
                    {
                        ""
                    }

                    " (unexpected parameter: ${unexpectedKeys.joinToString(", ")}$suggestionSuffix)"
                }

                else
                {
                    ""
                }

                return FunctionValidationResult(false, "$baseError$detail")
            }
            
            // Validate enum values
            if(providedValue != null && paramInfo.enumValues.isNotEmpty())
            {
                if(!paramInfo.enumValues.contains(providedValue))
                {
                    return FunctionValidationResult(false, "Invalid value '$providedValue' for parameter '$paramName'. Allowed: ${paramInfo.enumValues.joinToString(", ")}")
                }
            }
        }
        
        return FunctionValidationResult(true, null)
    }
    
    /**
     * Get function signature by name.
     */
    private fun getFunctionSignature(functionName: String): FunctionSignature?
    {
        // Access registered functions to get signature
        return FunctionRegistry.getSignature(functionName)
    }
    
    /**
     * Function validation result.
     */
    private data class FunctionValidationResult(val isValid: Boolean, val error: String?)
    
    /**
     * Clear stored return values.
     * Useful for cleanup between pipeline executions.
     */
    fun clearStoredReturnValues() 
    {
        returnValueHandler.clearAll()
    }
}

/**
 * Response from PCP function execution.
 * Contains all information about function call results for LLM consumption.
 */
data class PcpFunctionResponse(
    val success: Boolean,
    val result: String,
    val returnValueKey: String = "",
    val executionTimeMs: Long = 0,
    val error: String? = null
)
