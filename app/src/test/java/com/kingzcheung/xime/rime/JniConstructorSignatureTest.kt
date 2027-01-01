package com.kingzcheung.xime.rime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * 原生里写死的每个类名和构造器签名必须与 Kotlin 类一致（2.0.66 类崩溃防线，
 * 2.0.68 第 2 条）：ensureJniCache 按固定签名找构造器，RimeCandidate 少了
 * expandedOnly 字段时签名对不上，GetMethodID 抛 NoSuchMethodError 挂着，
 * 下一次 FindClass 被 ART 以 SIGABRT 杀进程。
 *
 * 这条测试直接解析原生源码：cacheJniClass(env, "类名", "构造器签名", ...)
 * 的每一对都拿去反射核对 Kotlin 类真有这个构造器；FindClass("...") 的
 * 每个类名都核对类存在。改 Kotlin 字段或改原生签名只改一边，CI 先红。
 * 直接写 GetMethodID(..., "<init>", "签名") 绕过 cacheJniClass 的也不许，
 * 那样这条测试解析不到、等于没核对。
 */
class JniConstructorSignatureTest {

    private fun nativeSources(): List<File> {
        val root = listOf(File("src/main/jni"), File("app/src/main/jni"))
            .firstOrNull { it.isDirectory } ?: throw AssertionError("找不到原生源码目录")
        return root.walkTopDown()
            .filter { it.isFile && it.extension in setOf("cc", "cpp", "h") }
            .filter { file -> file.path.split(File.separator).none { it == "test" } }
            .toList()
    }

    /** JNI 类型描述符 → Class：Z/B/C/S/I/J/F/D、L类名;、[数组。 */
    private fun descriptorClass(descriptor: String, index: IntArray): Class<*> {
        return when (val c = descriptor[index[0]++]) {
            'Z' -> Boolean::class.javaPrimitiveType!!
            'B' -> Byte::class.javaPrimitiveType!!
            'C' -> Char::class.javaPrimitiveType!!
            'S' -> Short::class.javaPrimitiveType!!
            'I' -> Int::class.javaPrimitiveType!!
            'J' -> Long::class.javaPrimitiveType!!
            'F' -> Float::class.javaPrimitiveType!!
            'D' -> Double::class.javaPrimitiveType!!
            'L' -> {
                val end = descriptor.indexOf(';', index[0])
                require(end > index[0]) { "描述符缺分号：$descriptor" }
                val name = descriptor.substring(index[0], end).replace('/', '.')
                index[0] = end + 1
                Class.forName(name)
            }
            '[' -> {
                // 数组类名就是描述符本身（斜杠换成点），如 [Lcom.example.Foo;
                val start = index[0] - 1
                descriptorClass(descriptor, index)
                Class.forName(descriptor.substring(start, index[0]).replace('/', '.'))
            }
            else -> throw IllegalArgumentException("认不出的描述符字符 $c：$descriptor")
        }
    }

    private fun constructorParams(signature: String): Array<Class<*>> {
        require(signature.startsWith("(") && signature.endsWith(")V")) {
            "构造器签名形状不对：$signature"
        }
        val body = signature.substring(1, signature.length - 2)
        val params = mutableListOf<Class<*>>()
        val index = intArrayOf(0)
        while (index[0] < body.length) params += descriptorClass(body, index)
        return params.toTypedArray()
    }

    @Test fun nativeClassNamesAndConstructorSignaturesMatchKotlin() {
        val sources = nativeSources()
        assertTrue("原生源码一份都没找到", sources.isNotEmpty())

        // cacheJniClass(env, "com/.../类", "(签名)V", ...) 每一对核对构造器真存在。
        val cachePattern = Regex(
            """cacheJniClass\(\s*env\s*,\s*"([^"]+)"\s*,\s*"(\([^"]*\)V)"""")
        var checked = 0
        for (file in sources) {
            val text = file.readText()
            for (match in cachePattern.findAll(text)) {
                val (className, signature) = match.destructured
                val clazz = try {
                    Class.forName(className.replace('/', '.'))
                } catch (e: ClassNotFoundException) {
                    fail("${file.name} 里写的类 $className 在 Kotlin 侧不存在")
                    throw e
                }
                try {
                    assertNotNull(clazz.getConstructor(*constructorParams(signature)))
                } catch (e: NoSuchMethodException) {
                    fail("${file.name} 里写的构造器 $className $signature 与 Kotlin 类对不上")
                }
                checked++
            }
            // 绕过 cacheJniClass 直接按字面签名找构造器：这条测试核对不到，不许。
            val direct = Regex("""GetMethodID\([^,]+,\s*"<init>"\s*,\s*"""")
                .findAll(text).count()
            assertEquals("${file.name} 有绕过 cacheJniClass 的构造器查找，签名没人核对",
                0, direct)
        }
        // 解析不到任何一对说明正则或原生写法变了，测试本身失效，必须红。
        assertTrue("原生里一对 cacheJniClass 类名/签名都没解析到", checked >= 3)

        // FindClass("...") 的每个类名（含数组描述符）核对类存在。
        val findPattern = Regex("""FindClass\(\s*"([^"]+)"\s*\)""")
        var findChecked = 0
        for (file in sources) {
            for (match in findPattern.findAll(file.readText())) {
                val name = match.groupValues[1]
                try {
                    Class.forName(name.replace('/', '.'))
                } catch (e: ClassNotFoundException) {
                    fail("${file.name} 里 FindClass 写的类 $name 不存在")
                }
                findChecked++
            }
        }
        assertTrue("原生里一个 FindClass 类名都没解析到", findChecked > 0)
    }

    @Test fun nativeConstructorSignaturesExist() {
        assertNotNull(RimeCandidate::class.java.getConstructor(
            String::class.java, String::class.java, Boolean::class.javaPrimitiveType,
            String::class.java, Boolean::class.javaPrimitiveType))
        assertNotNull(RimeProcessResult::class.java.getConstructor(
            Boolean::class.javaPrimitiveType, String::class.java, String::class.java,
            String::class.java, Array<RimeCandidate>::class.java,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, String::class.java, String::class.java))
        assertNotNull(RimeComposition::class.java.getConstructor(
            String::class.java, String::class.java, String::class.java,
            Array<RimeCandidate>::class.java, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType))
    }
}
