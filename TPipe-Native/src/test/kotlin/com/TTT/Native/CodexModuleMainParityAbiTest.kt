package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import codexPipe.CodexConstants
import codexPipe.auth.CodexAuthManager
import codexPipe.auth.FileCodexCredentialStore
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference

class CodexModuleMainParityAbiTest
{
    @Test
    fun selectedMainCodexRuntimeIsAvailableToTheAbiHost()
    {
        val codexAccessProfile = runCatching {
            Class.forName("codexPipe.CodexAccessProfile")
        }.getOrNull()

        assertNotNull(
            codexAccessProfile,
            "The selected-main TPipe-Codex runtime must be on the ABI host classpath.",
        )
        assertTrue(
            TpipeAbiFeature.enabledGroups().contains("codex"),
            "The native capability inventory must report the enabled Codex feature group.",
        )
    }

    @Test
    fun selectedMainCodexDefaultsBuildAConfiguredManagerPipeline()
    {
        val configurationType = runCatching {
            Class.forName("Defaults.CodexConfiguration")
        }.getOrNull()
        assertNotNull(
            configurationType,
            "TPipe-Defaults must expose the selected-main CodexConfiguration to the ABI host.",
        )

        val configuration = Defaults.CodexConfiguration(model = "gpt-5-codex")
        val defaultsClass = Class.forName("Defaults.ManifoldDefaults")
        val defaults = defaultsClass.getField("INSTANCE").get(null)
        val manifold = defaultsClass
            .getMethod("withCodex", configuration.javaClass)
            .invoke(defaults, configuration) as com.TTT.Pipeline.Manifold
        val pipeline = manifold.getManagerPipeline()

        assertEquals(2, pipeline.getPipes().size)
        assertTrue(
            pipeline.getPipes().all { it is genericOpenAIPipe.GenericOpenAIPipe },
            "Codex defaults must create the configured GenericOpenAI-backed worker pipes.",
        )
    }

    @Test
    fun nativeCodexDefaultsRetainJvmPathRequirementAndExposeExplicitPathConfiguration()
    {
        val configuration = NativeBridge.createCodexConfiguration("gpt-5-codex".toByteArray())
        assertTrue(!configuration.isNull)
        val managedHandles = mutableListOf<Pair<TpipeHandle, (TpipeHandle) -> Int>>()

        try {
            val managerPipeline = NativeBridge.manifoldDefaultsBuildDefaultManagerPipelineCodex(configuration)
            assertTrue(!managerPipeline.isNull, "managed factory reflection must build the provider pipeline")
            managedHandles += managerPipeline to NativeBridge::releasePipeline

            val manifold = NativeBridge.manifoldDefaultsWithCodex(configuration)
            assertTrue(!manifold.isNull, "managed factory reflection must build the Codex Manifold")
            managedHandles += manifold to NativeBridge::releaseManifold

            val noPathStation = NativeBridge.pumpStationDefaultsWithCodex(configuration)
            assertTrue(noPathStation.isNull, "the no-op configure path must preserve the JVM required-path failure")

            val station = NativeBridge.pumpStationDefaultsWithCodexAndPathJson(
                configuration,
                "{\"pathName\":\"done\",\"pathDescription\":\"Finish task\"}".toByteArray(),
            )
            assertTrue(!station.isNull, "the C-specific path descriptor route must build the same Defaults station")
            assertEquals(1, NativeBridge.pumpStationGetPathCount(station))
            managedHandles += station to NativeBridge::releasePumpStation
        }

        finally {
            managedHandles.asReversed().forEach { (handle, release) -> release(handle) }
            NativeBridge.releaseCodexConfiguration(configuration)
        }

        assertTrue(
            NativeBridge.closeNativeOwnedCodexManagers().isEmpty(),
            "the native bridge must close and join every manager created in this test",
        )
    }

    @Test
    fun nativeCodexCredentialStoreHasTypedCreateLoadSaveAndDeleteEntrypoints()
    {
        val expectedSymbols = setOf(
            "TPipe_CodexOAuthCredentials_createFromJson",
            "TPipe_CodexOAuthCredentials_getJson",
            "TPipe_CodexOAuthCredentials_release",
            "TPipe_CodexCredentialStore_createForPath",
            "TPipe_CodexCredentialStore_getPath",
            "TPipe_CodexCredentialStore_load",
            "TPipe_CodexCredentialStore_save",
            "TPipe_CodexCredentialStore_delete",
            "TPipe_CodexCredentialStore_release",
        )
        val actualSymbols = com.TTT.Native.TPipeBootstrap::class.java.declaredMethods
            .mapNotNull { method -> method.getAnnotation(org.graalvm.nativeimage.c.function.CEntryPoint::class.java)?.name }
            .toSet()

        assertTrue(
            actualSymbols.containsAll(expectedSymbols),
            "The Codex credential-store object lifecycle must be available through typed C entrypoints.",
        )
    }

    @Test
    fun nativeCodexAuthManagerExportsTheOfflineAuthLifecycle()
    {
        val expectedSymbols = setOf(
            "TPipe_CodexAuthManager_createFromConfig",
            "TPipe_CodexAuthManager_getCurrentAccountJson",
            "TPipe_CodexAuthManager_getAuthorizationHeadersJson",
            "TPipe_CodexAuthManager_getCredentialStore",
            "TPipe_CodexAuthManager_refreshIfNeeded",
            "TPipe_CodexAuthManager_logout",
            "TPipe_CodexAuthManager_release",
        )
        val actualSymbols = com.TTT.Native.TPipeBootstrap::class.java.declaredMethods
            .mapNotNull { method -> method.getAnnotation(org.graalvm.nativeimage.c.function.CEntryPoint::class.java)?.name }
            .toSet()

        assertTrue(
            actualSymbols.containsAll(expectedSymbols),
            "The C ABI must expose Codex auth state, headers, refresh, logout, store access, and ownership.",
        )
    }

    @Test
    fun nativeCodexAuthManagerExportsTheDeviceLoginLifecycle()
    {
        val expectedSymbols = setOf(
            "TPipe_CodexAuthManager_requestDeviceCode",
            "TPipe_CodexDeviceCode_getDisplayJson",
            "TPipe_CodexAuthManager_completeDeviceLogin",
            "TPipe_CodexDeviceCode_release",
        )
        val actualSymbols = com.TTT.Native.TPipeBootstrap::class.java.declaredMethods
            .mapNotNull { method -> method.getAnnotation(org.graalvm.nativeimage.c.function.CEntryPoint::class.java)?.name }
            .toSet()

        assertTrue(
            actualSymbols.containsAll(expectedSymbols),
            "The C ABI must support device-code request, display, completion, and release.",
        )
    }

    @Test
    fun nativeCodexDeviceLoginKeepsSessionOpaqueAndUsesTheJvmPollingAndExchangeFlow()
    {
        val directory = Files.createTempDirectory("tpipe-codex-device-abi-test")
        val credentialPath = directory.resolve("credentials.json")
        val cliPath = directory.resolve("codex-cli-auth.json")
        val userCodeRequest = AtomicReference("")
        val pollRequest = AtomicReference("")
        val exchangeRequest = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        fun respond(exchange: HttpExchange, body: String)
        {
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        server.createContext(CodexConstants.DEVICE_USER_CODE_PATH) { exchange ->
            userCodeRequest.set(exchange.requestBody.use { it.readAllBytes().decodeToString() })
            respond(exchange, """{"device_auth_id":"opaque-session-id","user_code":"ABCD-1234","interval":1}""")
        }

        server.createContext(CodexConstants.DEVICE_TOKEN_PATH) { exchange ->
            pollRequest.set(exchange.requestBody.use { it.readAllBytes().decodeToString() })
            respond(exchange, """{"authorization_code":"native-abi-code","code_challenge":"challenge","code_verifier":"verifier"}""")
        }

        server.createContext(CodexConstants.OAUTH_TOKEN_PATH) { exchange ->
            exchangeRequest.set(exchange.requestBody.use { it.readAllBytes().decodeToString() })
            respond(exchange, """{"id_token":"device-id-token","access_token":"device-access-token","refresh_token":"device-refresh-token"}""")
        }

        var managerHandle = TpipeHandle.NULL
        var deviceCodeHandle = TpipeHandle.NULL
        var manager: CodexAuthManager? = null
        server.start()
        try {
            manager = CodexAuthManager(
                credentialStore = FileCodexCredentialStore(credentialPath),
                httpClient = HttpClient(CIO),
                issuer = "http://127.0.0.1:${server.address.port}",
                clientId = "native-abi-test-client",
                importCodexCliCredentialsIfMissing = false,
                cliAuthFile = cliPath,
            )
            managerHandle = HandleRegistry.allocate(HandleKind.CODEX_AUTH_MANAGER, manager)
            assertTrue(!managerHandle.isNull)

            deviceCodeHandle = NativeBridge.codexAuthManagerRequestDeviceCode(managerHandle)
            assertTrue(!deviceCodeHandle.isNull, "requestDeviceCode must return a typed challenge handle")
            val displaySize = intArrayOf(0)
            assertEquals(0, NativeBridge.codexDeviceCodeGetDisplayJson(deviceCodeHandle, null, displaySize))
            val displayBuffer = ByteArray(displaySize.single())
            assertEquals(
                0,
                NativeBridge.codexDeviceCodeGetDisplayJson(deviceCodeHandle, displayBuffer, intArrayOf(displayBuffer.size)),
            )
            val displayJson = displayBuffer.decodeToString().trimEnd('\u0000')
            assertTrue(displayJson.contains("\"verificationUrl\":\"http://127.0.0.1:${server.address.port}/codex/device\""), displayJson)
            assertTrue(displayJson.contains("\"userCode\":\"ABCD-1234\""), displayJson)
            assertFalse(displayJson.contains("opaque-session-id"), "the opaque session identifier must stay inside its handle")

            val resultSize = intArrayOf(0)
            assertEquals(
                0,
                NativeBridge.codexAuthManagerCompleteDeviceLogin(managerHandle, deviceCodeHandle, null, resultSize),
            )
            val resultBuffer = ByteArray(resultSize.single())
            assertEquals(
                0,
                NativeBridge.codexAuthManagerCompleteDeviceLogin(
                    managerHandle,
                    deviceCodeHandle,
                    resultBuffer,
                    intArrayOf(resultBuffer.size),
                ),
            )
            val accountJson = resultBuffer.decodeToString().trimEnd('\u0000')
            assertTrue(accountJson.contains("\"isFedramp\":false"), accountJson)
            assertTrue(userCodeRequest.get().contains("native-abi-test-client"), userCodeRequest.get())
            assertTrue(pollRequest.get().contains("opaque-session-id"), pollRequest.get())
            assertTrue(pollRequest.get().contains("ABCD-1234"), pollRequest.get())
            assertTrue(exchangeRequest.get().contains("code=native-abi-code"), exchangeRequest.get())
            assertTrue(exchangeRequest.get().contains("code_verifier=verifier"), exchangeRequest.get())
            assertEquals("device-access-token", FileCodexCredentialStore(credentialPath).load()?.accessToken)

            assertEquals(0, NativeBridge.codexDeviceCodeRelease(deviceCodeHandle))
            deviceCodeHandle = TpipeHandle.NULL
            assertEquals(0, NativeBridge.codexAuthManagerRelease(managerHandle))
            managerHandle = TpipeHandle.NULL
        }

        finally {
            if(!deviceCodeHandle.isNull) NativeBridge.codexDeviceCodeRelease(deviceCodeHandle)
            if(!managerHandle.isNull) NativeBridge.codexAuthManagerRelease(managerHandle)
            manager?.javaClass?.getMethod("closeForNativeAbi")?.invoke(manager)
            server.stop(0)
            Files.deleteIfExists(credentialPath)
            Files.deleteIfExists(cliPath)
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun nativeCodexAuthManagerPreservesOfflineAccountHeaderRefreshAndLogoutBehavior()
    {
        val directory = Files.createTempDirectory("tpipe-codex-auth-abi-test")
        val credentialPath = directory.resolve("credentials.json")
        val cliPath = directory.resolve("codex-cli-auth.json")
        var configuration = TpipeHandle.NULL
        var store = TpipeHandle.NULL
        var credentials = TpipeHandle.NULL
        var manager = TpipeHandle.NULL
        var managerStore = TpipeHandle.NULL

        fun output(getter: (ByteArray?, IntArray) -> Int): String
        {
            val requiredSize = intArrayOf(0)
            assertEquals(0, getter(null, requiredSize))
            val buffer = ByteArray(requiredSize.single())
            assertEquals(0, getter(buffer, intArrayOf(buffer.size)))
            val terminator = buffer.indexOf(0).let { if(it < 0) buffer.size else it }
            return buffer.decodeToString(0, terminator)
        }

        try {
            configuration = NativeBridge.createCodexConfiguration("gpt-5-codex".toByteArray())
            assertTrue(!configuration.isNull)
            assertEquals(
                0,
                NativeBridge.codexConfigSetCredentialStorePath(
                    configuration,
                    credentialPath.toString().toByteArray(),
                    1,
                ),
            )
            assertEquals(0, NativeBridge.codexConfigSetImportCodexCliCredentialsIfMissing(configuration, 0))
            assertEquals(0, NativeBridge.codexConfigSetCliAuthFile(configuration, cliPath.toString().toByteArray(), 1))

            store = NativeBridge.codexCredentialStoreCreateForPath(credentialPath.toString().toByteArray())
            credentials = NativeBridge.codexOAuthCredentialsCreateFromJson(
                """{"id_token":"offline-id","access_token":"offline-access","refresh_token":"offline-refresh","account_id":"offline-account","is_fedramp":true,"last_refresh":${System.currentTimeMillis() + 86_400_000L}}"""
                    .toByteArray(),
            )
            assertTrue(!store.isNull && !credentials.isNull)
            assertEquals(0, NativeBridge.codexCredentialStoreSave(store, credentials))

            manager = NativeBridge.codexAuthManagerCreateFromConfig(configuration)
            assertTrue(!manager.isNull, "the ABI must construct through the existing selected-main Defaults factory")
            val accountJson = output { buffer, size ->
                NativeBridge.codexAuthManagerGetCurrentAccountJson(manager, buffer, size)
            }

            assertTrue(accountJson.contains("\"accountId\":\"offline-account\""), accountJson)
            assertTrue(accountJson.contains("\"isFedramp\":true"), accountJson)

            val headersJson = output { buffer, size ->
                NativeBridge.codexAuthManagerGetAuthorizationHeadersJson(manager, buffer, size)
            }

            assertTrue(headersJson.contains("\"Authorization\":\"Bearer offline-access\""), headersJson)
            assertTrue(headersJson.contains("\"ChatGPT-Account-ID\":\"offline-account\""), headersJson)
            assertTrue(headersJson.contains("\"X-OpenAI-Fedramp\":\"true\""), headersJson)
            assertEquals(0, NativeBridge.codexAuthManagerRefreshIfNeeded(manager, 0))

            managerStore = NativeBridge.codexAuthManagerGetCredentialStore(manager)
            assertTrue(!managerStore.isNull)
            val managerStorePath = output { buffer, size ->
                NativeBridge.codexCredentialStoreGetPath(managerStore, buffer, size)
            }

            assertEquals(credentialPath.toString(), managerStorePath)

            assertEquals(1, NativeBridge.codexAuthManagerLogout(manager))
            assertTrue(!Files.exists(credentialPath), "logout must delete only the configured TPipe profile")
            assertEquals(
                "null",
                output { buffer, size -> NativeBridge.codexAuthManagerGetCurrentAccountJson(manager, buffer, size) },
            )
            assertTrue(!Files.exists(cliPath), "disabled CLI import must not create or inspect another profile")
        }

        finally {
            if(!managerStore.isNull) NativeBridge.codexCredentialStoreRelease(managerStore)
            if(!manager.isNull) NativeBridge.codexAuthManagerRelease(manager)
            val cleanupFailures = NativeBridge.closeNativeOwnedCodexManagers()
            if(!credentials.isNull) NativeBridge.codexOAuthCredentialsRelease(credentials)
            if(!store.isNull) NativeBridge.codexCredentialStoreRelease(store)
            if(!configuration.isNull) NativeBridge.releaseCodexConfiguration(configuration)
            Files.deleteIfExists(credentialPath)
            Files.deleteIfExists(cliPath)
            Files.deleteIfExists(directory)
            assertTrue(
                cleanupFailures.isEmpty(),
                "native-owned Codex HTTP clients close during lifecycle cleanup: $cleanupFailures",
            )
        }
    }

    @Test
    fun nativeCodexCredentialStoreUsesOnlyItsExplicitPathAndDeclaredSerializer()
    {
        val directory = Files.createTempDirectory("tpipe-codex-abi-test")
        val path = directory.resolve("credentials.json")
        var store = TpipeHandle.NULL
        var inputCredentials = TpipeHandle.NULL
        var loadedCredentials = TpipeHandle.NULL
        try {
            store = NativeBridge.codexCredentialStoreCreateForPath(path.toString().toByteArray())
            assertTrue(!store.isNull)
            val queriedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.codexCredentialStoreGetPath(store, null, queriedSize))
            val pathBuffer = ByteArray(queriedSize[0])
            val pathSize = intArrayOf(pathBuffer.size)
            assertEquals(0, NativeBridge.codexCredentialStoreGetPath(store, pathBuffer, pathSize))
            val pathLength = pathBuffer.indexOf(0).let { if(it < 0) pathBuffer.size else it }
            assertEquals(path.toString(), pathBuffer.decodeToString(0, pathLength))

            assertTrue(NativeBridge.codexCredentialStoreLoad(store).isNull, "an empty store loads as null")
            inputCredentials = NativeBridge.codexOAuthCredentialsCreateFromJson(
                """{"id_token":"offline-id","access_token":"offline-access","refresh_token":"offline-refresh","account_id":"offline-account"}"""
                    .toByteArray(),
            )
            assertTrue(!inputCredentials.isNull)
            assertEquals(0, NativeBridge.codexCredentialStoreSave(store, inputCredentials))

            loadedCredentials = NativeBridge.codexCredentialStoreLoad(store)
            assertTrue(!loadedCredentials.isNull)
            val serializedSize = intArrayOf(0)
            assertEquals(0, NativeBridge.codexOAuthCredentialsGetJson(loadedCredentials, 0, null, serializedSize))
            val serialized = ByteArray(serializedSize[0])
            assertEquals(
                0,
                NativeBridge.codexOAuthCredentialsGetJson(
                    loadedCredentials,
                    0,
                    serialized,
                    intArrayOf(serialized.size),
                ),
            )
            val serializedLength = serialized.indexOf(0).let { if(it < 0) serialized.size else it }
            val serializedJson = serialized.decodeToString(0, serializedLength)
            assertTrue(serializedJson.contains("offline-access"))
            assertTrue(serializedJson.contains("offline-refresh"))

            assertEquals(1, NativeBridge.codexCredentialStoreDelete(store))
            assertTrue(NativeBridge.codexCredentialStoreLoad(store).isNull)
            assertEquals(0, NativeBridge.codexCredentialStoreDelete(store))
            assertEquals(-2, NativeBridge.codexCredentialStoreRelease(inputCredentials), "wrong-kind release is rejected")
            assertNotNull(HandleRegistry.lookup(inputCredentials))
        }

        finally {
            if(!loadedCredentials.isNull) NativeBridge.codexOAuthCredentialsRelease(loadedCredentials)
            if(!inputCredentials.isNull) NativeBridge.codexOAuthCredentialsRelease(inputCredentials)
            if(!store.isNull) NativeBridge.codexCredentialStoreRelease(store)
            Files.deleteIfExists(path)
            Files.deleteIfExists(directory)
        }
    }
}
