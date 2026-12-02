package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies connector symbols use the independently selectable connector feature group. */
class ConnectorFeatureSelectionAbiTest
{
    private fun readNativeString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    @Test
    fun `connector and multi connector remain available without pipeline feature`()
    {
        assertTrue(TpipeAbiFeature.CONNECTOR)
        if(TpipeAbiFeature.PIPELINE) return

        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        val connector = NativeBridge.createConnector()
        val multiConnector = NativeBridge.createMultiConnector()
        try {
            assertFalse(connector.isNull)
            assertFalse(multiConnector.isNull)
            assertEquals(0, NativeBridge.connectorGetBranchCount(connector))
            assertEquals(
                emptyList<String>(),
                Json.parseToJsonElement(readNativeString { buffer, size ->
                    NativeBridge.connectorGetBranchKeysJson(connector, buffer, size)
                }).jsonArray.map { it.toString() },
            )
            assertEquals(0, NativeBridge.multiConnectorGetConnectorCount(multiConnector))
        }

        finally {
            if(!multiConnector.isNull) assertEquals(0, NativeBridge.releaseMultiConnector(multiConnector))
            if(!connector.isNull) assertEquals(0, NativeBridge.releaseConnector(connector))
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }
}
