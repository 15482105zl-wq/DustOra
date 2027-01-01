package com.kingzcheung.xime.rime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * librime_jni 的 JNI 入口和 Kotlin 声明必须一一对应（2026-12-31 移植复查）：
 * 原生有入口、Kotlin 没声明，就是一段写好却永远调不到的功能（这次查出 7 个）；
 * Kotlin 有声明、原生没入口，调到就是 UnsatisfiedLinkError。两个方向都查。
 *
 * 范围是 rime_jni.cc 里的全部符号，对 RimeEngine.kt 和 PortableUserDb.kt 里的
 * external fun（这个 .cc 里只有这两个类的入口）。别的 .so（联想、手写、翻译等）
 * 不在这个文件里，不查。
 */
class JniDeclarationParityTest {

    private fun repoFile(path: String): File =
        File(path).takeIf { it.isFile } ?: File("app/$path")

    @Test fun `JNI声明与原生符号一一对应`() {
        val nativeSource = repoFile("src/main/jni/librime_jni/rime_jni.cc").readText()
        val nativeSymbols = Regex("""Java_(com_kingzcheung_xime_[A-Za-z0-9_]+)\s*\(""")
            .findAll(nativeSource).map { it.groupValues[1] }.toSet()

        val declarations = mutableSetOf<String>()
        for ((path, symbolPrefix) in listOf(
            "src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt" to
                "com_kingzcheung_xime_rime_RimeEngine",
            "src/main/java/com/kingzcheung/xime/settings/PortableUserDb.kt" to
                "com_kingzcheung_xime_settings_PortableUserDbBridge",
        )) {
            val source = repoFile(path).readText()
            Regex("""external fun (\w+)\s*\(""").findAll(source)
                .forEach { declarations += symbolPrefix + "_" + it.groupValues[1] }
        }

        assertEquals(
            "原生有入口但 Kotlin 没声明（写好却调不到）",
            emptySet<String>(), nativeSymbols - declarations)
        assertEquals(
            "Kotlin 有声明但原生没入口（调到就崩）",
            emptySet<String>(), declarations - nativeSymbols)
    }

    @Test fun `每个JNI声明都有调用方`() {
        // 5.16：没有调用方的 JNI 入口要么接上要么删声明，这条测试守住。
        val mainRoot = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val sources = mainRoot.walkTopDown().filter { it.extension == "kt" }
            .associateWith { it.readText() }
        val orphans = mutableListOf<String>()
        for ((file, text) in sources) {
            for (match in Regex("""external fun (\w+)\s*\(""").findAll(text)) {
                val name = match.groupValues[1]
                val callers = sources.count { (other, otherText) ->
                    otherText.lines().any { line ->
                        name in line && "external fun $name" !in line
                    }
                }
                if (callers == 0) orphans += "${file.name}:$name"
            }
        }
        assertEquals("没有调用方的 JNI 声明", emptyList<String>(), orphans)
    }
}
