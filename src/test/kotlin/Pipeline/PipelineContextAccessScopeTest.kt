package com.TTT.Pipeline

import com.TTT.Context.ContextAccess
import com.TTT.Context.ContextAccessDeniedException
import com.TTT.Context.ContextAccessEnforcementMode
import com.TTT.Context.ContextAccessRights
import com.TTT.Context.ContextAccessUnscopedPolicy
import com.TTT.Context.ContextBank
import com.TTT.Context.ContextAccessOperation
import com.TTT.Context.ContextResourceKind
import com.TTT.Context.ExecutionPrincipal
import com.TTT.Pipe.MultimodalContent
import com.TTT.Pipe.Pipe
import com.TTT.P2P.P2PRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class PipelineContextAccessScopeTest
{
    private class ThrowingAccessDeniedPipe : Pipe()
    {
        override fun truncateModuleContext(): Pipe = this

        override suspend fun generateText(promptInjector: String): String = promptInjector

        override suspend fun execute(content: MultimodalContent): MultimodalContent
        {
            throw ContextAccessDeniedException(
                ContextAccessOperation.READ,
                ContextResourceKind.CONTEXT_WINDOW,
                "pipe-denial-probe",
            )
        }
    }

    @Test
    fun `execute propagates a thread-local scope across dispatcher changes`()
    {
        val previousPolicy = ContextAccess.currentUnscopedPolicy()
        ContextAccess.setUnscopedPolicy(ContextAccessUnscopedPolicy.LEGACY_ALLOWED)
        val pipeline = Pipeline()
        val denied = AtomicBoolean()
        pipeline.preValidationFunction = { _, _, _ ->
            withContext(Dispatchers.Default) {
                try {
                    ContextBank.getContextFromBankSuspend(
                        "pipeline-scope-probe",
                        copy = true,
                        skipRemote = true,
                    )
                }

                catch(_: ContextAccessDeniedException)
                {
                    denied.set(true)
                }
            }
        }

        val scope = ContextAccess.issueRootScope(
            ExecutionPrincipal("pipeline-scope-test"),
            ContextAccessRights(),
            ContextAccessEnforcementMode.REQUIRE_ENROLLMENT,
        )

        try {
            ContextAccess.withScope(scope) {
                runBlocking { pipeline.execute(MultimodalContent()) }
            }

            assertEquals(true, denied.get(), "Pipeline.execute must reinstall the scope before dispatcher changes")
        }

        finally {
            ContextAccess.setUnscopedPolicy(previousPolicy)
        }
    }

    @Test
    fun `pre-validation access denial does not fire pipeline completion callback`() = runBlocking {
        val pipeline = Pipeline()
        val callbackCalls = AtomicInteger()
        pipeline.setPipelineCompletionCallback { _, _ -> callbackCalls.incrementAndGet() }
        pipeline.preValidationFunction = { _, _, _ ->
            ContextBank.getContextFromBankSuspend(
                "pipeline-denial-probe",
                copy = true,
                skipRemote = true,
            )
        }

        val scope = ContextAccess.issueRootScope(
            ExecutionPrincipal("pipeline-denial-test"),
            ContextAccessRights(),
            ContextAccessEnforcementMode.REQUIRE_ENROLLMENT,
        )

        var accessDenied = false
        try {
            ContextAccess.withCoroutineScope(scope) { pipeline.execute(MultimodalContent()) }
        }

        catch(_: ContextAccessDeniedException)
        {
            accessDenied = true
        }

        assertEquals(true, accessDenied, "pre-validation denial must be propagated")
        assertEquals(0, callbackCalls.get(), "authorization rejection occurs before pipeline execution completion")
    }

    @Test
    fun `P2P pipeline execution propagates a thread-local scope across dispatcher changes`()
    {
        val previousPolicy = ContextAccess.currentUnscopedPolicy()
        ContextAccess.setUnscopedPolicy(ContextAccessUnscopedPolicy.LEGACY_ALLOWED)
        val pipeline = Pipeline()
        pipeline.preValidationFunction = { _, _, _ ->
            withContext(Dispatchers.Default) {
                ContextBank.getContextFromBankSuspend(
                    "pipeline-p2p-scope-probe",
                    copy = true,
                    skipRemote = true,
                )
            }
        }

        val scope = ContextAccess.issueRootScope(
            ExecutionPrincipal("pipeline-p2p-scope-test"),
            ContextAccessRights(),
            ContextAccessEnforcementMode.REQUIRE_ENROLLMENT,
        )
        var accessDenied = false

        try {
            try {
                ContextAccess.withScope(scope) {
                    runBlocking { pipeline.executeP2PRequest(P2PRequest()) }
                }
            }

            catch(_: ContextAccessDeniedException)
            {
                accessDenied = true
            }

            assertEquals(true, accessDenied, "executeP2PRequest must reinstall the scope before dispatcher changes")
        }

        finally {
            ContextAccess.setUnscopedPolicy(previousPolicy)
        }
    }

    @Test
    fun `pipe access denial propagates without pipe or pipeline completion callbacks`() = runBlocking {
        val pipeline = Pipeline()
        val pipeCallbackCalls = AtomicInteger()
        val pipelineCallbackCalls = AtomicInteger()
        pipeline.add(ThrowingAccessDeniedPipe())
        pipeline.pipeCompletionCallback = { _, _ -> pipeCallbackCalls.incrementAndGet() }
        pipeline.setPipelineCompletionCallback { _, _ -> pipelineCallbackCalls.incrementAndGet() }

        var accessDenied = false
        try {
            pipeline.execute(MultimodalContent())
        }

        catch(_: ContextAccessDeniedException)
        {
            accessDenied = true
        }

        assertEquals(true, accessDenied, "pipe access denial must not be swallowed as a generic pipe failure")
        assertEquals(0, pipeCallbackCalls.get(), "a denied pipe did not complete successfully")
        assertEquals(0, pipelineCallbackCalls.get(), "a denied execution does not complete the pipeline")
    }
}
