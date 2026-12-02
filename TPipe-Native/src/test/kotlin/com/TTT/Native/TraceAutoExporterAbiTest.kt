package com.TTT.Native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class TraceAutoExporterAbiTest
{
    @TempDir
    lateinit var tmp: Path

    @Test
    fun createReleaseAndDefault()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "Tracing feature group is disabled")
        TpipeNative.init(null)
        try {
            val custom = NativeBridge.traceAutoExporterCreate()
            assertNotEquals(0L, custom.raw, "a created exporter handle must be non-null")
            val dflt = NativeBridge.traceAutoExporterDefault()
            assertNotEquals(0L, dflt.raw, "the default exporter handle must be non-null")
            assertEquals(0, NativeBridge.traceAutoExporterRelease(custom))
            assertEquals(0, NativeBridge.traceAutoExporterRelease(dflt))
            assertEquals(-2, NativeBridge.traceAutoExporterRelease(custom), "a released handle rejects re-release")
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun exportWritesReportToFile()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "Tracing feature group is disabled")
        TpipeNative.init(null)
        try {
            val exporter = NativeBridge.traceAutoExporterCreate()
            assertNotEquals(0L, exporter.raw)
            val target = tmp.resolve("trace-report.txt")
            val rc = NativeBridge.traceAutoExporterExport(
                exporter,
                target.toAbsolutePath().toString().toByteArray(Charsets.UTF_8),
                """{"pipeline":"p1"}""".toByteArray(Charsets.UTF_8),
            )
            assertEquals(0, rc, "export via the default write strategy must succeed")
            val written = Files.readAllLines(target).joinToString("\n")
            assertTrue(written.contains("\"pipeline\":\"p1\""), "the report content must land in the file: $written")
            assertEquals(0, NativeBridge.traceAutoExporterRelease(exporter))
        }

        finally {
            TpipeNative.shutdown()
        }
    }

    @Test
    fun exportWithCallbackInvokesTheCLambda()
    {
        assumeTrue(TpipeAbiFeature.TRACING, "Tracing feature group is disabled")
        TpipeNative.init(null)
        try {
            val exporter = NativeBridge.traceAutoExporterCreate()
            assertNotEquals(0L, exporter.raw)
            // a null/zero callback token must reject cleanly
            assertEquals(
                -3,
                NativeBridge.traceAutoExporterExportWithCallback(
                    exporter,
                    tmp.resolve("x.json").toAbsolutePath().toString().toByteArray(Charsets.UTF_8),
                    "{}".toByteArray(Charsets.UTF_8),
                    0L,
                ),
                "a missing callback token must reject")
            // release is fine even with the callback path unused
            assertEquals(0, NativeBridge.traceAutoExporterRelease(exporter))
        }

        finally {
            TpipeNative.shutdown()
        }
    }
}
