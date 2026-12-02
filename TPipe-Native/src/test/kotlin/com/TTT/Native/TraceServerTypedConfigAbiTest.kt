package com.TTT.Native

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies typed TraceServer configuration handles retain provider field semantics. */
class TraceServerTypedConfigAbiTest
{
    private fun readString(reader: (ByteArray?, IntArray) -> Int): String
    {
        val size = intArrayOf(0)
        assertEquals(0, reader(null, size))
        val buffer = ByteArray(size[0])
        assertEquals(0, reader(buffer, size))
        return String(buffer, 0, size[0] - 1, Charsets.UTF_8)
    }

    private fun withAbi(block: () -> Unit)
    {
        assertTrue(TpipeAbiFeature.TRACING)
        val initializedHere = !TpipeNative.isInitialized() && TpipeNative.init(null)
        assertTrue(initializedHere || TpipeNative.isInitialized())
        try {
            block()
        }

        finally {
            if(initializedHere) assertTrue(TpipeNative.shutdown())
        }
    }

    @Test
    fun `typed nested config handles preserve fields and provider predicates`() = withAbi {
        val tls = NativeBridge.createTraceTlsConfigJson(
            """{"enabled":true,"keyStorePath":"/tmp/server.p12","keyStorePassword":"store-secret","keyAlias":"server","keyPassword":"key-secret","trustStorePath":"/tmp/trust.p12","trustStorePassword":"trust-secret","mutualTls":true,"protocols":["TLSv1.2"]}""".toByteArray(),
        )
        val cors = NativeBridge.createTraceCorsConfigJson(
            """{"allowedHosts":["example.test"],"allowedMethods":["GET"],"allowedHeaders":["X-Test"],"allowCredentials":true}""".toByteArray(),
        )
        try {
            assertFalse(tls.isNull)
            assertFalse(cors.isNull)
            assertEquals(1, NativeBridge.traceTlsConfigGetEnabled(tls))
            assertEquals("/tmp/server.p12", readString { b, s -> NativeBridge.traceTlsConfigGetKeyStorePath(tls, b, s) })
            assertEquals("server", readString { b, s -> NativeBridge.traceTlsConfigGetKeyAlias(tls, b, s) })
            assertEquals("[\"TLSv1.2\"]", readString { b, s -> NativeBridge.traceTlsConfigGetProtocolsJson(tls, b, s) })
            assertEquals(1, NativeBridge.traceTlsConfigGetMutualTls(tls))
            assertEquals(1, NativeBridge.traceTlsConfigIsValid(tls))

            assertEquals("[\"example.test\"]", readString { b, s -> NativeBridge.traceCorsConfigGetAllowedHostsJson(cors, b, s) })
            assertEquals(1, NativeBridge.traceCorsConfigGetAllowCredentials(cors))
            assertEquals(0, NativeBridge.traceCorsConfigIsWildcard(cors))
            assertEquals(0, NativeBridge.traceCorsConfigIsWildcard(cors))
        }

        finally {
            assertEquals(0, NativeBridge.releaseTraceCorsConfig(cors))
            assertEquals(0, NativeBridge.releaseTraceTlsConfig(tls))
        }
    }

    @Test
    fun `typed store auth rate compression and metrics handles round trip provider values`() = withAbi {
        val store = NativeBridge.createTraceStoreConfigJson(
            """{"type":"IN_MEMORY","directory":"/tmp/abi-traces","maxTraces":17,"ttl":2500,"perTenantQuota":9}""".toByteArray(),
        )
        val defaultAuth = NativeBridge.createTraceAuthConfigJson("{}".toByteArray())
        val auth = NativeBridge.createTraceAuthConfigJson(
            """{"passwordHasherEnabled":false,"accessTokenTtlMillis":120000,"refreshTokenTtlMillis":3600000}""".toByteArray(),
        )
        val rate = NativeBridge.createTraceRateLimitConfigJson(
            """{"enabled":false,"perIpWrites":11,"perTenantWrites":22,"windowMillis":45000}""".toByteArray(),
        )
        val compression = NativeBridge.createTraceCompressionConfigJson(
            """{"enabled":false,"minSize":4096,"gzip":false,"deflate":true}""".toByteArray(),
        )
        val metrics = NativeBridge.createTraceMetricsConfigJson(
            """{"enabled":false,"path":"/internal/metrics"}""".toByteArray(),
        )
        var resolvedStore = TpipeHandle.NULL
        try {
            assertFalse(defaultAuth.isNull)
            assertEquals(1, NativeBridge.traceAuthConfigGetPasswordHasherEnabled(defaultAuth))
            assertEquals(900000L, NativeBridge.traceAuthConfigGetAccessTokenTtlMillis(defaultAuth))
            assertEquals(604800000L, NativeBridge.traceAuthConfigGetRefreshTokenTtlMillis(defaultAuth))
            assertEquals(0L, NativeBridge.traceAuthConfigGetExpectedHashHandle(defaultAuth))

            assertEquals("IN_MEMORY", readString { b, s -> NativeBridge.traceStoreConfigGetType(store, b, s) })
            assertEquals("/tmp/abi-traces", readString { b, s -> NativeBridge.traceStoreConfigGetDirectory(store, b, s) })
            assertEquals(17, NativeBridge.traceStoreConfigGetMaxTraces(store))
            val ttl = longArrayOf(0)
            val ttlPresent = intArrayOf(0)
            assertEquals(0, NativeBridge.traceStoreConfigGetTtlMillis(store, ttl, ttlPresent))
            assertEquals(2500L, ttl[0])
            assertEquals(1, ttlPresent[0])
            val quota = intArrayOf(99)
            val quotaPresent = intArrayOf(1)
            assertEquals(0, NativeBridge.traceStoreConfigGetPerTenantQuota(store, quota, quotaPresent))
            assertEquals(1, quotaPresent[0])
            assertEquals(9, quota[0])
            resolvedStore = NativeBridge.traceStoreConfigResolveStore(store)
            assertFalse(resolvedStore.isNull)

            assertFalse(NativeBridge.traceAuthConfigGetPasswordHasherEnabled(auth) != 0)
            assertEquals(120000L, NativeBridge.traceAuthConfigGetAccessTokenTtlMillis(auth))
            assertEquals(3600000L, NativeBridge.traceAuthConfigGetRefreshTokenTtlMillis(auth))

            assertEquals(0, NativeBridge.traceRateLimitConfigGetEnabled(rate))
            assertEquals(11, NativeBridge.traceRateLimitConfigGetPerIpWrites(rate))
            assertEquals(22, NativeBridge.traceRateLimitConfigGetPerTenantWrites(rate))
            assertEquals(45000L, NativeBridge.traceRateLimitConfigGetWindowMillis(rate))

            assertEquals(0, NativeBridge.traceCompressionConfigGetEnabled(compression))
            assertEquals(4096L, NativeBridge.traceCompressionConfigGetMinSize(compression))
            assertEquals(0, NativeBridge.traceCompressionConfigGetGzip(compression))
            assertEquals(1, NativeBridge.traceCompressionConfigGetDeflate(compression))

            assertEquals(0, NativeBridge.traceMetricsConfigGetEnabled(metrics))
            assertEquals("/internal/metrics", readString { b, s -> NativeBridge.traceMetricsConfigGetPath(metrics, b, s) })
        }

        finally {
            if(!resolvedStore.isNull) assertEquals(0, NativeBridge.releaseTraceStore(resolvedStore))
            assertEquals(0, NativeBridge.releaseTraceMetricsConfig(metrics))
            assertEquals(0, NativeBridge.releaseTraceCompressionConfig(compression))
            assertEquals(0, NativeBridge.releaseTraceRateLimitConfig(rate))
            assertEquals(0, NativeBridge.releaseTraceAuthConfig(auth))
            assertEquals(0, NativeBridge.releaseTraceAuthConfig(defaultAuth))
            assertEquals(0, NativeBridge.releaseTraceStoreConfig(store))
        }
    }

    @Test
    fun `top-level config exposes nested handles and scalar fields`() = withAbi {
        val config = NativeBridge.createTraceServerConfigJson(
            """{"port":9090,"host":"127.0.0.1","tlsPort":9443,"authMode":"BOTH","maxPayloadBytes":1234,"version":"v2","defaultTenant":"tenant-a","compression":{"minSize":2048}}""".toByteArray(),
        )
        var compression = TpipeHandle.NULL
        try {
            assertEquals(9090, NativeBridge.traceServerConfigGetPort(config))
            assertEquals("127.0.0.1", readString { b, s -> NativeBridge.traceServerConfigGetHost(config, b, s) })
            assertEquals(9443, NativeBridge.traceServerConfigGetTlsPort(config))
            assertEquals("BOTH", readString { b, s -> NativeBridge.traceServerConfigGetAuthMode(config, b, s) })
            assertEquals(1234L, NativeBridge.traceServerConfigGetMaxPayloadBytes(config))
            assertEquals("tenant-a", readString { b, s -> NativeBridge.traceServerConfigGetDefaultTenant(config, b, s) })

            compression = TpipeHandle.fromRaw(NativeBridge.traceServerConfigGetCompressionHandle(config))
            assertFalse(compression.isNull)
            assertEquals(2048L, NativeBridge.traceCompressionConfigGetMinSize(compression))

            val aggregate = Json.parseToJsonElement(readString { b, s -> NativeBridge.traceServerConfigGetJson(config, b, s) }).jsonObject
            assertEquals(9090, aggregate.getValue("port").jsonPrimitive.int)
            assertEquals(2048L, aggregate.getValue("compression").jsonObject.getValue("minSize").jsonPrimitive.long)
            assertEquals("BOTH", aggregate.getValue("authMode").jsonPrimitive.content)
        }

        finally {
            if(!compression.isNull) assertEquals(0, NativeBridge.releaseTraceCompressionConfig(compression))
            assertEquals(0, NativeBridge.releaseTraceServerConfig(config))
        }
    }
}
