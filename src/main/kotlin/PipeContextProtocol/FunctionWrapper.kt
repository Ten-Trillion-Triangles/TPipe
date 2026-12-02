package com.TTT.PipeContextProtocol

import java.lang.reflect.InvocationTargetException
import kotlinx.coroutines.CancellationException
import kotlin.reflect.*
import kotlin.reflect.full.*

/**
 * Abstract base class for all native function wrappers.
 * Provides common interface for function invocation regardless of source type,
 * enabling uniform handling of Kotlin functions, Java methods, and lambda expressions.
 */
abstract class NativeFunction 
{
    abstract val signature: FunctionSignature
    
    /**
     * Invoke the wrapped function with converted parameters.
     * Parameters are provided as a map of parameter names to converted values.
     * 
     * @param parameters Map of parameter names to their converted native values
     * @return The function's return value, or null if the function returns Unit
     */
    abstract suspend fun invoke(parameters: Map<String, Any?>): Any?
    
    /**
     * Validate that the wrapped function is properly configured and callable.
     * Performs basic validation of function signature and parameter compatibility.
     * 
     * @return True if the function is valid and can be invoked, false otherwise
     */
    abstract fun validate(): Boolean
}

/**
 * Native-function wrapper for an implementation resolved at runtime.
 * Validation is still performed by [FunctionInvoker] before this handler runs.
 *
 * @param signature Function metadata advertised to PCP callers.
 * @param handler Dynamic implementation receiving string-compatible arguments.
 */
class DynamicFunction(
    override val signature: FunctionSignature,
    private val handler: DynamicFunctionHandler,
) : NativeFunction()
{
    override suspend fun invoke(parameters: Map<String, Any?>): Any?
    {
        return handler(parameters.mapValues { (_, value) -> value?.toString() ?: "" })
    }

    override fun validate(): Boolean = signature.name.isNotBlank()
}

/**
 * Wrapper for Kotlin functions using reflection.
 * Handles KFunction objects and provides type-safe invocation with automatic
 * parameter mapping and return value extraction.
 */
class KotlinFunction(
    private val function: KFunction<*>,
    override val signature: FunctionSignature
) : NativeFunction()
{
    override suspend fun invoke(parameters: Map<String, Any?>): Any?
    {
        // Reject unbound member or extension references where we cannot infer receivers.
        function.instanceParameter?.let {
            throw IllegalStateException(
                "Unbound member references are not supported. Bind an instance before registering '${function.name}'."
            )
        }

        function.extensionReceiverParameter?.let {
            throw IllegalStateException(
                "Extension functions are not supported for native binding (${function.name})."
            )
        }

        val callArguments = mutableMapOf<KParameter, Any?>()

        function.valueParameters.forEach { kParameter ->
            val name = kParameter.name ?: return@forEach
            if(parameters.containsKey(name))
            {
                callArguments[kParameter] = parameters[name]
            }
        }

        return if(function.isSuspend)
        {
            function.callSuspendBy(callArguments)
        }
        else
        {
            function.callBy(callArguments)
        }
    }

    /**
     * Validate that the KFunction matches the provided signature.
     * Checks parameter count and basic type compatibility.
     */
    override fun validate(): Boolean 
    {
        return try 
        {
            if(function.instanceParameter != null || function.extensionReceiverParameter != null)
            {
                false
            }
            else
            {
                // Basic validation - check parameter count matches value parameters
                function.valueParameters.size == signature.parameters.size
            }
        } 
        catch(e: Exception)
        {
            false
        }
    }
}

/**
 * Wrapper for an instance [KFunction] with an explicitly retained receiver.
 *
 * Kotlin reflection represents a member function discovered from a class as an
 * unbound function whose instance parameter must be supplied to [KFunction.callBy].
 * The receiver is therefore kept here, rather than reconstructed by the ABI or
 * by the function invoker. This preserves member defaults, suspend invocation,
 * parameter names, and exception behavior on the original JVM reflection path.
 */
class BoundKotlinFunction(
    private val receiver: Any,
    private val function: KFunction<*>,
    override val signature: FunctionSignature,
) : NativeFunction()
{
    override suspend fun invoke(parameters: Map<String, Any?>): Any?
    {
        val instanceParameter = function.instanceParameter
            ?: throw IllegalStateException("Bound function '${function.name}' has no instance receiver")
        if(function.extensionReceiverParameter != null)
        {
            throw IllegalStateException(
                "Extension functions are not supported for native binding (${function.name}).",
            )
        }

        val callArguments = mutableMapOf<KParameter, Any?>(instanceParameter to receiver)
        function.valueParameters.forEach { kParameter ->
            val name = kParameter.name ?: return@forEach
            if(parameters.containsKey(name))
            {
                callArguments[kParameter] = parameters[name]
            }
        }

        return if(function.isSuspend)
        {
            function.callSuspendBy(callArguments)
        }

        else
        {
            function.callBy(callArguments)
        }
    }

    override fun validate(): Boolean
    {
        return try
        {
            function.instanceParameter != null &&
                function.extensionReceiverParameter == null &&
                function.valueParameters.size == signature.parameters.size &&
                function.instanceParameter!!.type.classifier is KClass<*> &&
                function.instanceParameter!!.type.classifier.let { classifier ->
                    (classifier as KClass<*>).java.isAssignableFrom(receiver.javaClass)
                }
        }

        catch(_: Exception)
        {
            false
        }
    }
}

/**
 * Wrapper for lambda expressions and function objects.
 * Provides simplified binding for functional programming patterns with
 * explicit signature definition for type safety.
 */
class LambdaFunction<T>(
    private val lambda: T,
    override val signature: FunctionSignature
) : NativeFunction() 
{
    /**
     * Invoke the lambda function with parameter conversion.
     * Uses reflection to call the lambda's invoke method with converted parameters.
     */
    override suspend fun invoke(parameters: Map<String, Any?>): Any? 
    {
        // Create ordered parameter array based on signature
        val orderedParams = signature.parameters.map { paramInfo ->
            parameters[paramInfo.name] ?: if(paramInfo.isOptional) null
            else throw IllegalArgumentException("Required parameter '${paramInfo.name}' not provided")
        }.toTypedArray()
        
        if(lambda is NativeCallbackLambda)
        {
            return lambda.invokeValues(orderedParams.toList())
        }

        // Use reflection to invoke the lambda
        val invokeMethod = lambda!!::class.java.methods.find { it.name == "invoke" }
            ?: throw IllegalStateException("Lambda function does not have invoke method")
        // Kotlin lambdas are commonly emitted as non-public synthetic classes. The public
        // invoke method is still the lambda's callable contract, so make that method
        // accessible before invoking it. Without this, a lambda registered from another
        // package fails with IllegalAccessException even though its signature is valid.
        invokeMethod.isAccessible = true
        return try
        {
            invokeMethod.invoke(lambda, *orderedParams)
        }
        catch(e: InvocationTargetException)
        {
            val cause = e.targetException ?: e.cause
            var causeType: Class<*>? = cause?.javaClass
            var isContextAccessDenied = false
            while(causeType != null)
            {
                if(causeType.name == "com.TTT.Context.ContextAccessDeniedException")
                {
                    isContextAccessDenied = true
                    break
                }

                causeType = causeType.superclass
            }

            if(cause != null && (cause is CancellationException || isContextAccessDenied))
            {
                throw cause
            }
            throw e
        }
    }
    
    /**
     * Validate that the lambda is not null and has an invoke method.
     * Basic validation for lambda function wrapper.
     */
    override fun validate(): Boolean 
    {
        return try 
        {
            lambda != null && lambda!!::class.java.methods.any { it.name == "invoke" }
        } 
        catch(e: Exception)
        {
            false
        }
    }
}
