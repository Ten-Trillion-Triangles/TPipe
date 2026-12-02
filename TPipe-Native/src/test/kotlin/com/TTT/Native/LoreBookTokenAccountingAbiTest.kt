package com.TTT.Native

import com.TTT.Pipe.LoreBookTokenAccounting
import com.TTT.Pipe.TokenBudgetSettings
import com.TTT.Pipe.TruncationSettings
import com.TTT.Pipe.toTokenBudgetSettings
import com.TTT.Pipe.toTruncationSettings
import com.TTT.Util.deepCopy
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class LoreBookTokenAccountingAbiTest
{
    @Test
    fun `legacy constructor and copy JVM bridges remain callable`()
    {
        val budget = TokenBudgetSettings(loreBookTokenAccounting = LoreBookTokenAccounting.FullContextSerialized)
        val truncation = TruncationSettings(loreBookTokenAccounting = LoreBookTokenAccounting.FullContextSerialized)

        val copiedBudget = invokeLegacyCopy(budget, oldArgumentCount = 15, changedArgumentIndex = 1, changedValue = 77)
            as TokenBudgetSettings
        val copiedTruncation = invokeLegacyCopy(
            truncation,
            oldArgumentCount = 21,
            changedArgumentIndex = 0,
            changedValue = 7,
        ) as TruncationSettings

        assertEquals(77, copiedBudget.maxTokens)
        assertEquals(LoreBookTokenAccounting.FullContextSerialized, copiedBudget.loreBookTokenAccounting)
        assertEquals(7, copiedTruncation.multiplyWindowSizeBy)
        assertEquals(LoreBookTokenAccounting.FullContextSerialized, copiedTruncation.loreBookTokenAccounting)

        val legacyBudget = invokeLegacyDefaultConstructor(TokenBudgetSettings::class.java, oldArgumentCount = 15)
            as TokenBudgetSettings
        val legacyTruncation = invokeLegacyDefaultConstructor(TruncationSettings::class.java, oldArgumentCount = 21)
            as TruncationSettings
        assertEquals(LoreBookTokenAccounting.ValueOnly, legacyBudget.loreBookTokenAccounting)
        assertEquals(LoreBookTokenAccounting.ValueOnly, legacyTruncation.loreBookTokenAccounting)
    }

    @Test
    fun `enum policy survives typed handles serialization and settings conversion`()
    {
        assumeTrue(TpipeAbiFeature.PIPE && TpipeAbiFeature.TRUNCATION)
        TpipeNative.init(null)
        val budgetHandle = NativeBridge.createTokenBudgetSettings()
        val truncationHandle = NativeBridge.createTruncationSettings()
        val pipeHandle = NativeBridge.createPipe()
        try {
            assertEquals(0, NativeBridge.tokenBudgetGetLoreBookTokenAccounting(budgetHandle))
            assertEquals(0, NativeBridge.truncationSettingsGetLoreBookTokenAccounting(truncationHandle))
            assertEquals(-5, NativeBridge.tokenBudgetSetLoreBookTokenAccounting(budgetHandle, -1))
            assertEquals(-5, NativeBridge.truncationSettingsSetLoreBookTokenAccounting(truncationHandle, 3))

            for(policy in LoreBookTokenAccounting.entries)
            {
                assertEquals(0, NativeBridge.tokenBudgetSetLoreBookTokenAccounting(budgetHandle, policy.ordinal))
                assertEquals(policy.ordinal, NativeBridge.tokenBudgetGetLoreBookTokenAccounting(budgetHandle))
                assertEquals(0, NativeBridge.truncationSettingsSetLoreBookTokenAccounting(truncationHandle, policy.ordinal))
                assertEquals(policy.ordinal, NativeBridge.truncationSettingsGetLoreBookTokenAccounting(truncationHandle))
            }

            val budget = HandleRegistry.lookup(budgetHandle)!!.target as TokenBudgetSettings
            val truncation = HandleRegistry.lookup(truncationHandle)!!.target as TruncationSettings
            val budgetJson = Json.encodeToString(TokenBudgetSettings.serializer(), budget)
            val truncationJson = Json.encodeToString(TruncationSettings.serializer(), truncation)
            assertEquals(LoreBookTokenAccounting.FullContextSerialized,
                Json.decodeFromString(TokenBudgetSettings.serializer(), budgetJson).loreBookTokenAccounting)
            assertEquals(LoreBookTokenAccounting.FullContextSerialized,
                Json.decodeFromString(TruncationSettings.serializer(), truncationJson).loreBookTokenAccounting)
            assertEquals(LoreBookTokenAccounting.FullContextSerialized, truncation.deepCopy().loreBookTokenAccounting)
            assertEquals(LoreBookTokenAccounting.FullContextSerialized, budget.deepCopy().loreBookTokenAccounting)

            val nativeBudgetCopy = NativeBridge.utilityDeepCopyHandle(budgetHandle)
            try {
                assertEquals(
                    LoreBookTokenAccounting.FullContextSerialized,
                    (HandleRegistry.lookup(nativeBudgetCopy)!!.target as TokenBudgetSettings).loreBookTokenAccounting,
                )
            }

            finally {
                NativeBridge.utilityReleaseAnyHandle(nativeBudgetCopy)
            }

            assertEquals(
                LoreBookTokenAccounting.FullContextSerialized,
                truncation.toTokenBudgetSettings().loreBookTokenAccounting,
            )
            assertEquals(
                LoreBookTokenAccounting.FullContextSerialized,
                budget.toTruncationSettings().loreBookTokenAccounting,
            )

            assertEquals(
                0,
                NativeBridge.pipeApplySettingsJson(
                    pipeHandle,
                    """{"tokenBudgetSettings":{"loreBookTokenAccounting":"FullContextSerialized"}}"""
                        .toByteArray(),
                ),
            )
            val size = intArrayOf(0)
            assertEquals(0, NativeBridge.pipeGetSettingsJson(pipeHandle, null, size))
            val settingsJson = ByteArray(size[0])
            assertEquals(0, NativeBridge.pipeGetSettingsJson(pipeHandle, settingsJson, size))
            assertEquals(
                LoreBookTokenAccounting.FullContextSerialized,
                Json.decodeFromString(
                    com.TTT.Structs.PipeSettings.serializer(),
                    String(settingsJson, 0, size[0] - 1),
                ).tokenBudgetSettings?.loreBookTokenAccounting,
            )
        }

        finally {
            NativeBridge.releasePipe(pipeHandle)
            NativeBridge.releaseTruncationSettings(truncationHandle)
            NativeBridge.releaseTokenBudgetSettings(budgetHandle)
            TpipeNative.shutdown()
        }
    }

    private fun invokeLegacyCopy(
        receiver: Any,
        oldArgumentCount: Int,
        changedArgumentIndex: Int,
        changedValue: Any,
    ): Any
    {
        val method = receiver.javaClass.declaredMethods.single {
            it.name == "copy\$default" && it.parameterCount == oldArgumentCount + 3
        }

        val arguments = arrayOfNulls<Any?>(method.parameterCount)
        arguments[0] = receiver
        for(index in 0 until oldArgumentCount)
        {
            arguments[index + 1] = if(index == changedArgumentIndex) {
                changedValue
            }

            else
            {
                primitiveDefault(method.parameterTypes[index + 1])
            }
        }

        arguments[oldArgumentCount + 1] = ((1 shl oldArgumentCount) - 1) xor (1 shl changedArgumentIndex)
        arguments[oldArgumentCount + 2] = null
        return method.invoke(null, *arguments)!!
    }

    private fun invokeLegacyDefaultConstructor(type: Class<*>, oldArgumentCount: Int): Any
    {
        val constructor = type.declaredConstructors.single {
            it.parameterCount == oldArgumentCount + 2
        }

        val arguments = arrayOfNulls<Any?>(constructor.parameterCount)
        for(index in 0 until oldArgumentCount)
        {
            arguments[index] = primitiveDefault(constructor.parameterTypes[index])
        }

        arguments[oldArgumentCount] = (1 shl oldArgumentCount) - 1
        arguments[oldArgumentCount + 1] = null
        return constructor.newInstance(*arguments)
    }

    private fun primitiveDefault(type: Class<*>): Any? = when(type) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Double.TYPE -> 0.0
        else -> null
    }
}
