package com.TTT.Debug

import com.TTT.Config.TPipeConfig

/**
 * Defines configuration settings for TPipe's tracing system.
 * @param enabled Whether tracing is enabled or not.
 * @param maxHistory The maximum number of traces to store in the history.
 * @param outputFormat The format in which traces should be outputted.
 * @param detailLevel The level of detail to include in the trace output.
 * @param autoExport Whether to automatically export traces to a file.
 * @param exportPath The path where traces should be exported. The default is the active
 * instance's [TPipeConfig.getTraceDir].
 * @param includeContext Whether to include context information in the trace output.
 * @param includeMetadata Whether to include metadata information in the trace output.
 * @param mergeSplitterTraces Whether pipelines managed by a Splitter broadcast events to the Splitter trace stream.
 * @param includeBinaryInTrace Whether raw binary payloads are copied verbatim into trace events.
 * @param snapshotContextOnBoundariesOnly Whether container trace emitters attach context snapshots only on lifecycle boundary events.
 */
data class TraceConfig(
    val enabled: Boolean = false,
    val maxHistory: Int = 1000,
    val outputFormat: TraceFormat = TraceFormat.CONSOLE,
    val detailLevel: TraceDetailLevel = TraceDetailLevel.NORMAL,
    val autoExport: Boolean = false,
    val exportPath: String = TPipeConfig.getTraceDir(),

    val includeContext: Boolean = true,
    val includeMetadata: Boolean = true,
    
    /**
     * If true, pipelines managed by a Splitter will also broadcast their events to the Splitter's trace stream.
     * If false, they will only trace to their own individual streams.
     * Default is true to preserve legacy behavior.
     */
    val mergeSplitterTraces: Boolean = true,

    /**
     * If true, raw binary payloads ([com.TTT.Pipe.BinaryContent.Bytes] and
     * [com.TTT.Pipe.BinaryContent.Base64String]) are copied verbatim into trace events.
     * If false, trace copies replace those payloads with lightweight metadata-only
     * [com.TTT.Pipe.BinaryContent.TextDocument] placeholders so `binaryContent.size`,
     * MIME type, filename, and payload size remain visible without inflating trace JSON.
     * Default is true to preserve legacy behavior.
     */
    val includeBinaryInTrace: Boolean = true,

    /**
     * If true, container trace emitters such as [com.TTT.Pipeline.PumpStation] attach
     * `TraceEvent.contextSnapshot` only on lifecycle boundary events (start, completion,
     * failure, compaction, and context blowout) rather than cloning full history on every event.
     * Default is false to preserve legacy behavior.
     */
    val snapshotContextOnBoundariesOnly: Boolean = false
)
