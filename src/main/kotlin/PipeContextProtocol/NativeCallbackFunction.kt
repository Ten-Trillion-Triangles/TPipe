package com.TTT.PipeContextProtocol

/**
 * Native-function wrapper whose invocation is supplied by an ABI callback.
 *
 * The PCP validator and parameter converters still operate on [signature]; only
 * the final invocation crosses the native callback boundary. This keeps C-bound
 * functions compatible with the same [FunctionInvoker] path as Kotlin functions.
 */
class NativeCallbackFunction(
    override val signature: FunctionSignature,
    private val callback: suspend (Map<String, Any?>) -> Any?,
) : NativeFunction()
{
    /** Invoke the callback with parameters already converted by [FunctionInvoker]. */
    override suspend fun invoke(parameters: Map<String, Any?>): Any? = callback(parameters)

    /** Callback-backed functions are valid when their signature is structurally present. */
    override fun validate(): Boolean = signature.name.isNotBlank()
}

/** JVM function object used by the ABI's [FunctionRegistry.registerLambda] path. */
internal class NativeCallbackLambda(
    private val callback: (List<Any?>) -> Any?,
) 
{
    /** Invoke the callback with values ordered by the registered signature. */
    fun invokeValues(values: List<Any?>): Any? = callback(values)
}

/**
 * A native dynamic-function callback returns the already formatted PCP result.
 * Keeping it as a distinct object prevents collection/object converters from
 * quoting or re-encoding the C-owned text a second time.
 */
internal class NativeDynamicCallbackResult(private val pcpText: String)
{
    override fun toString(): String = pcpText
}
