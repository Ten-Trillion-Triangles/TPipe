package com.TTT.Native

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** JVM-side contract tests for the generic retained declared-class ABI path. */
class DeclaredClassHandleAbiTest
{
    private fun readJson(call: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, call(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, call(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun `declared class handles preserve serializer fields and mutable provider properties`()
    {
        TpipeNative.init(null)
        try {
            val budget = NativeBridge.utilityDeserializeHandleForClass(
                "com.TTT.Pipe.TokenBudgetSettings".toByteArray(),
                "{\"maxTokens\":321}".toByteArray(),
                1,
            )
            assertFalse(budget.isNull, TpipeNative.lastErrorJson())
            try {
                assertEquals(
                    "321",
                    readJson { buffer, size ->
                        NativeBridge.utilityGetDeclaredHandleFieldJson(
                            budget,
                            "maxTokens".toByteArray(),
                            buffer,
                            size,
                        )
                    },
                )
                assertEquals(
                    0,
                    NativeBridge.utilitySetDeclaredHandleFieldJson(
                        budget,
                        "maxTokens".toByteArray(),
                        "654".toByteArray(),
                    ),
                )
                val serializedBudget = readJson { buffer, size ->
                    NativeBridge.utilitySerializeDeclaredHandle(budget, 0, buffer, size)
                }

                assertTrue(serializedBudget.contains("654"), serializedBudget)
            }

            finally {
                assertEquals(0, NativeBridge.utilityReleaseAnyHandle(budget))
            }

            val model = NativeBridge.utilityDeserializeHandleForClass(
                "env.Model".toByteArray(),
                "{\"model\":\"llama3\"}".toByteArray(),
                0,
            )
            assertFalse(model.isNull)
            try {
                assertEquals(
                    0,
                    NativeBridge.utilitySetDeclaredHandleFieldJson(
                        model,
                        "from".toByteArray(),
                        "\"base-model\"".toByteArray(),
                    ),
                )
                assertEquals(
                    "\"base-model\"",
                    readJson { buffer, size ->
                        NativeBridge.utilityGetDeclaredHandleFieldJson(
                            model,
                            "from".toByteArray(),
                            buffer,
                            size,
                        )
                    },
                )
                assertEquals(
                    0,
                    NativeBridge.utilitySetDeclaredHandleFieldJson(
                        model,
                        "model".toByteArray(),
                        "\"changed\"".toByteArray(),
                    ),
                )
                assertEquals(
                    "\"changed\"",
                    readJson { buffer, size ->
                        NativeBridge.utilityGetDeclaredHandleFieldJson(
                            model,
                            "model".toByteArray(),
                            buffer,
                            size,
                        )
                    },
                )
            }

            finally {
                assertEquals(0, NativeBridge.utilityReleaseAnyHandle(model))
            }
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
