package com.TTT.Native

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class AbiHeaderFixedWidthTest
{
    private fun nativeCFile(relativePath: String): File
    {
        val direct = File(relativePath)
        return if(direct.exists()) direct else File("..", relativePath)
    }

    @Test
    fun entryPointDeclarationsDoNotUsePlatformSizedCLong()
    {
        val header = nativeCFile("test/native/c/graalvm_abi.h")
        assertTrue(header.isFile, "Expected checked-in C ABI header at ${header.absolutePath}")

        val platformSizedDeclarations = header.readLines().filter { line ->
            val declaration = line.trimStart()
            !declaration.startsWith("*") &&
                declaration.contains("TPipe_") &&
                declaration.contains("graal_isolatethread_t") &&
                Regex("\\blong\\b").containsMatchIn(declaration)
        }

        assertTrue(
            platformSizedDeclarations.isEmpty(),
            "C ABI entrypoints must use fixed-width int64_t for Java Long values; found:\n" +
                platformSizedDeclarations.joinToString("\n"),
        )
    }

    @Test
    fun nativeCTestSourcesDoNotUsePlatformSizedCLong()
    {
        val sourceRoot = nativeCFile("test/native/c")
        assertTrue(sourceRoot.isDirectory, "Expected native C test sources at ${sourceRoot.absolutePath}")

        val commentsAndLiterals = Regex("""/\*[\s\S]*?\*/|//[^\r\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""")
        val longLongTypes = Regex("""\b(?:unsigned\s+)?long\s+long\b""")
        val platformSizedLong = Regex("""\blong\b""")
        val violations = sourceRoot.walkTopDown()
            .filter { it.isFile && it.extension == "c" }
            .flatMap { file ->
                val code = commentsAndLiterals.replace(file.readText()) { match ->
                    match.value.map { character -> if(character == '\n') '\n' else ' ' }.joinToString("")
                }

                longLongTypes.replace(code, " ").let { codeWithoutPortableLongLong ->
                    platformSizedLong.findAll(codeWithoutPortableLongLong).map { match ->
                        val line = codeWithoutPortableLongLong.take(match.range.first).count { it == '\n' } + 1
                        "${file.relativeTo(sourceRoot)}:$line"
                    }
                }
            }
            .toList()

        assertTrue(
            violations.isEmpty(),
            "C ABI callers and callback fixtures must use fixed-width types for Java Long values; found:\n" +
                violations.joinToString("\n"),
        )
    }
}
