package com.TTT.Pipeline

@kotlinx.serialization.Serializable
/** Value-only attribution for one PumpStation session update. */
data class PumpStationSessionSource(
    val runId: String,
    val depth: Int,
    val pathChain: List<String>
)

/** Common metadata carried by every session update. */
@kotlinx.serialization.Serializable
sealed interface PumpStationSessionUpdate
{
    val sequence: Long
    val sessionId: String
    val source: PumpStationSessionSource
}

/** A PumpStation lifecycle event observed by a session. */
@kotlinx.serialization.Serializable
data class PumpStationSessionEventUpdate(
    override val sequence: Long,
    override val sessionId: String,
    override val source: PumpStationSessionSource,
    val event: PumpStationEvent
) : PumpStationSessionUpdate

/** A streamed text chunk observed by a session. */
@kotlinx.serialization.Serializable
data class PumpStationSessionStreamUpdate(
    override val sequence: Long,
    override val sessionId: String,
    override val source: PumpStationSessionSource,
    val chunk: String
) : PumpStationSessionUpdate
