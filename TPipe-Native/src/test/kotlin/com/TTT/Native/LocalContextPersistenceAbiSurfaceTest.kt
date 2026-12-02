package com.TTT.Native

import java.nio.file.Files
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class LocalContextPersistenceAbiSurfaceTest
{
    @Test
    fun savedPageOperationsAreDeclaredAtTheNativeBoundary()
    {
        val bootstrap = Class.forName("com.TTT.Native.TPipeBootstrap")
        val entryPointNames = bootstrap.declaredMethods.flatMap { method ->
            method.annotations.mapNotNull { annotation ->
                if(annotation.annotationClass.java.name != "org.graalvm.nativeimage.c.function.CEntryPoint")
                {
                    null
                }

                else
                {
                    annotation.annotationClass.java.getMethod("name").invoke(annotation) as String
                }
            }
        }.toSet()

        val required = setOf(
            "TPipe_LocalContextPersistence_create",
            "TPipe_LocalContextPersistence_release",
            "TPipe_LocalContextPersistence_getNamespaceRoot",
            "TPipe_LocalContextPersistence_listSavedPagesJson",
            "TPipe_LocalContextPersistence_listSavedPagesPageJson",
            "TPipe_LocalContextPersistence_metadataForSavedPageJson",
            "TPipe_LocalContextPersistence_readSavedPageJson",
            "TPipe_LocalContextPersistence_revisionForSavedPageJson",
            "TPipe_LocalContextPersistence_replaceSavedPage",
            "TPipe_LocalContextPersistence_deleteSavedPage",
        )
        val activeRequired = required.intersect(entryPointNames)
        val generatedSymbols = TpipeAbiSymbols.ENABLED_SYMBOLS.toSet()
        if(TpipeAbiFeature.MEMORY)
        {
            val missing = required - entryPointNames
            assertTrue(missing.isEmpty(), "Saved-page native operations are missing: $missing")
            assertTrue(required.all(generatedSymbols::contains), "Memory feature omitted saved-page symbols")
        }

        else
        {
            assertTrue(activeRequired.isEmpty(), "Saved-page entrypoints leaked into an image without memory: $activeRequired")
            assertTrue(required.none(generatedSymbols::contains), "Memory-disabled inventory retained saved-page symbols")
        }

        val directHeader = java.nio.file.Path.of("test/native/c/graalvm_abi.h")
        val headerPath = if(Files.exists(directHeader)) directHeader else java.nio.file.Path.of("../test/native/c/graalvm_abi.h")
        val header = Files.readString(headerPath)
        val missingPrototypes = required - required.filter { header.contains(it) }.toSet()
        assertTrue(missingPrototypes.isEmpty(), "Saved-page C declarations are missing: $missingPrototypes")
    }
}
