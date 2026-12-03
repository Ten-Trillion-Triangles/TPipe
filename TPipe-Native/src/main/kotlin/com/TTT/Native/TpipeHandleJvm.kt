@file:JvmName("TpipeHandleJvm")

package com.TTT.Native

/**
 * Java-visible factory for [TpipeHandle]. Lives in its own file with
 * `@file:JvmName` so the generated class is `TpipeHandleJvm` (not
 * `TpipeHandleJvmKt` or some other default). Java callers do
 * `TpipeHandleJvm.fromRaw(long)`.
 *
 * The Kotlin value class's public primary constructor is not visible to Java
 * callers due to value-class interop rules, so the @CEntryPoint declarations
 * in `TPipeBootstrap` go through this static factory instead.
 */
fun fromRaw(raw: Long): TpipeHandle = TpipeHandle(raw)

/** Java-visible access to the raw bits of a [TpipeHandle]. */
@JvmName("toRaw")
fun toRaw(handle: TpipeHandle): Long = handle.raw
