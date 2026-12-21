@file:Suppress("unused")

package com.TTT.PipeContextProtocol.scripting

import kotlin.script.experimental.annotations.KotlinScript
import kotlin.script.experimental.api.ScriptCompilationConfiguration
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.api.compilerOptions
import kotlin.script.experimental.api.defaultImports

/**
 * Implicit receiver attached to [TPipePcpScript] when live `print`/`println`
 * output streaming is enabled by [com.TTT.PipeContextProtocol.KotlinExecutor].
 *
 * @param onOutputChunk Optional callback invoked incrementally with `("stdout", chunk)`.
 */
class KotlinScriptOutputReceiver(
    private val onOutputChunk: ((stream: String, chunk: String) -> Unit)? = null
)
{
    private val buffer = StringBuilder()

    /** Writes a blank newline to captured stdout. */
    fun println()
    {
        emit("\n")
    }

    /** Writes [value] followed by a newline to captured stdout. */
    fun println(value: Any?)
    {
        emit("${value}\n")
    }

    /** Writes [value] to captured stdout without a trailing newline. */
    fun print(value: Any?)
    {
        emit(value.toString())
    }

    /** Returns all captured stdout emitted during script evaluation. */
    fun capturedStdout(): String = synchronized(buffer) { buffer.toString() }

    private fun emit(chunk: String)
    {
        if(chunk.isEmpty())
        {
            return
        }

        synchronized(buffer) {
            buffer.append(chunk)
        }
        onOutputChunk?.invoke("stdout", chunk)
    }
}

/**
 * Script template used by the TPipe-owned PCP Kotlin host.
 */
@KotlinScript(
    fileExtension = "tpipe.kts",
    compilationConfiguration = TPipePcpScriptCompilationConfiguration::class,
    evaluationConfiguration = TPipePcpScriptEvaluationConfiguration::class
)
internal abstract class TPipePcpScript

/**
 * Static base compilation configuration for [PcpKotlinDialectV1].
 */
internal object TPipePcpScriptCompilationConfiguration : ScriptCompilationConfiguration({
    compilerOptions(PcpKotlinDialectV1.compilerOptions)
    defaultImports("kotlin.collections.*")
})

/**
 * Minimal static evaluation configuration for [TPipePcpScript].
 */
internal object TPipePcpScriptEvaluationConfiguration : ScriptEvaluationConfiguration()
