package com.kingzcheung.xime.plugin.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionUtilTest {

    @Test
    fun `compare should order versions correctly`() {
        assertTrue(VersionUtil.compare("2.5.0", "2.6.0") < 0)
        assertTrue(VersionUtil.compare("2.6.0", "2.5.0") > 0)
        assertEquals(0, VersionUtil.compare("2.6.0", "2.6.0"))
    }

    @Test
    fun `compare should order prerelease before formal`() {
        assertTrue(VersionUtil.compare("2.6.0-alpha", "2.6.0-beta") < 0)
        assertTrue(VersionUtil.compare("2.6.0-beta3", "2.6.0-rc1") < 0)
        assertTrue(VersionUtil.compare("2.6.0-rc1", "2.6.0") < 0)
        assertTrue(VersionUtil.compare("2.6.0-alpha2", "2.6.0-alpha10") < 0)
        assertTrue(VersionUtil.compare("2.6.0", "2.7.0-alpha") < 0)
        // 构建后缀不参与比较；贴着数字写的后缀也认。
        assertEquals(0, VersionUtil.compare("2.6.0+build9", "2.6.0"))
        assertTrue(VersionUtil.compare("2.6.0alpha", "2.6.0") < 0)
    }

    @Test
    fun `compare strips v and has no segment cap`() {
        assertEquals(0, VersionUtil.compare("v2.6.0", "2.6.0"))
        assertTrue(VersionUtil.compare("v2.0", "1.9.9") > 0)
        assertTrue(VersionUtil.compare("1.0.0.0.1", "1.0.0.0.0") > 0)
        assertTrue(VersionUtil.compare("1.0.0.0.0.0.2", "1.0.0.0.0.0.10") < 0)
        assertTrue(VersionUtil.compare("1.99999999999999999999", "1.2") > 0)
    }

    @Test
    fun `compare should handle fewer segments`() {
        assertTrue(VersionUtil.compare("2", "2.6") < 0)
        assertTrue(VersionUtil.compare("2.6.1", "2.6") > 0)
    }

    @Test
    fun `no range should always be supported`() {
        assertTrue(VersionUtil.isHostSupported("2.6.0", null, null))
        assertTrue(VersionUtil.isHostSupported("2.6.0", "", ""))
    }

    @Test
    fun `min range should reject older host`() {
        assertFalse(VersionUtil.isHostSupported("2.5.0", "2.6.0", null))
        assertTrue(VersionUtil.isHostSupported("2.6.0", "2.6.0", null))
        assertTrue(VersionUtil.isHostSupported("2.7.0", "2.6.0", null))
    }

    @Test
    fun `max range should reject newer host`() {
        assertFalse(VersionUtil.isHostSupported("3.0.0", null, "2.9.0"))
        assertTrue(VersionUtil.isHostSupported("2.9.0", null, "2.9.0"))
        assertTrue(VersionUtil.isHostSupported("2.8.0", null, "2.9.0"))
    }

    @Test
    fun `upstream base version gates plugin host range`() {
        // 插件 min/maxHostVersion 是上游版本体系，用代码基线比，不用 DustOra 的 2.x。
        val base = VersionUtil.UPSTREAM_BASE_VERSION
        assertFalse(VersionUtil.isHostSupported(base, "1.17.0", null))
        assertTrue(VersionUtil.isHostSupported(base, "1.16.0", null))
        assertTrue(VersionUtil.isHostSupported(base, null, base))
        assertFalse(VersionUtil.isHostSupported("2.0.0", null, base))
    }

    @Test
    fun `dual scheme picks baseline by constraint major`() {
        // DustOra 2.0.44、上游基线 1.16.12：>=2 约束比 DustOra 自身，1.x 约束比基线。
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", "2.0.44", null))
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", "2.0.45", null))
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", "1.16.12", null))
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", "1.16.0", null))
        // 要求上游 >=1.17.0 不能因为 DustOra 是 2.0.44 就误判兼容
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", "1.17.0", null))
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", null, null))
        assertTrue(VersionUtil.isHostSupportedDual(null, "1.16.12", null))
        // DustOra 版本读不到时 >=2 约束 fail-open，1.x 约束照常按基线判
        assertTrue(VersionUtil.isHostSupportedDual(null, "2.0.44", null))
        assertFalse(VersionUtil.isHostSupportedDual(null, "1.17.0", null))
    }

    @Test
    fun `dual scheme max bound picks its own baseline`() {
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", null, "2.0.43"))
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", null, "2.0.44"))
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", null, "1.16.12"))
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", null, "1.16.11"))
    }

    @Test
    fun `dual scheme mixed min max each pick own baseline`() {
        // min 是上游体系、max 是 DustOra 体系（及反过来），各自选基准
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", "1.16.12", "2.0.44"))
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", "1.17.0", "2.0.44"))
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", "1.16.12", "2.0.43"))
        assertTrue(VersionUtil.isHostSupportedDual("2.0.44", "2.0.44", "1.16.12"))
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", "2.0.45", "1.16.12"))
        assertFalse(VersionUtil.isHostSupportedDual("2.0.44", "2.0.44", "1.16.11"))
    }

    @Test
    fun `both bounds should reject outside and accept inside`() {
        assertFalse(VersionUtil.isHostSupported("2.5.0", "2.6.0", "2.9.0"))
        assertTrue(VersionUtil.isHostSupported("2.7.0", "2.6.0", "2.9.0"))
        assertFalse(VersionUtil.isHostSupported("3.0.0", "2.6.0", "2.9.0"))
    }
}
