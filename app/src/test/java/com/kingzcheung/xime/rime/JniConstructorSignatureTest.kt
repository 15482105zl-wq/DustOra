package com.kingzcheung.xime.rime

import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * 原生 ensureJniCache 按固定签名找这三个类的构造器（2.0.67 崩溃根源）：
 * RimeCandidate 少了 expandedOnly 字段时签名对不上，GetMethodID 抛
 * NoSuchMethodError 挂着，下一次 FindClass 被 ART 以 SIGABRT 杀进程。
 * 改这三个 data class 的字段时，这条测试先红。
 */
class JniConstructorSignatureTest {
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
