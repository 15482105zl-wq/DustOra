package com.kingzcheung.xime.plugin

import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 11-03：填完密钥直接点「测试接口」被拦成「联网被拒绝」还跳页。市场装的和内置的插件，填的接口地址直接放行。 */
class PluginNetworkAuthHelperTest {

    private fun info(source: PluginSource, trust: TrustLevel, allowCustom: Boolean = true) = PluginInfo(
        id = "p", name = "p", iconResId = 0, versionCode = 1, versionName = "1",
        path = "", description = "", type = "tool",
        source = source, trustLevel = trust, allowCustomHosts = allowCustom,
        declaredHosts = listOf("api.example.com"),
    )

    @Test
    fun `市场装的和内置的插件，填的地址直接放行`() {
        assertTrue(PluginNetworkAuthHelper.trustsConfiguredHosts(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY)))
        assertTrue(PluginNetworkAuthHelper.trustsConfiguredHosts(info(PluginSource.ASSET, TrustLevel.TRUSTED)))
        assertTrue(PluginNetworkAuthHelper.trustsConfiguredHosts(info(PluginSource.SYSTEM, TrustLevel.TRUSTED)))
    }

    @Test
    fun `文件导入的非官方插件、不收自定义地址的插件仍要授权`() {
        assertFalse(PluginNetworkAuthHelper.trustsConfiguredHosts(info(PluginSource.FILE, TrustLevel.THIRD_PARTY)))
        assertFalse(PluginNetworkAuthHelper.trustsConfiguredHosts(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false)))
        assertFalse(PluginNetworkAuthHelper.trustsConfiguredHosts(null))
    }

    /** 87/92：只有官方插件声明域名免授权；市场第三方和文件导入的都要逐个授权。 */
    @Test
    fun `只有官方插件声明域名免授权`() {
        // 官方：内置和市场里已知官方 id 的。
        assertTrue(PluginNetworkAuthHelper.trustsDeclaredHosts(info(PluginSource.ASSET, TrustLevel.TRUSTED)))
        assertTrue(PluginNetworkAuthHelper.trustsDeclaredHosts(info(PluginSource.SYSTEM, TrustLevel.TRUSTED)))
        assertTrue(PluginNetworkAuthHelper.trustsDeclaredHosts(info(PluginSource.REMOTE, TrustLevel.TRUSTED)))
        // 市场第三方：标着「第三方」，声明域名不能免授权直接联网。
        assertFalse(PluginNetworkAuthHelper.trustsDeclaredHosts(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY)))
        // 文件导入：哪怕来源之外都一样，要授权。
        assertFalse(PluginNetworkAuthHelper.trustsDeclaredHosts(info(PluginSource.FILE, TrustLevel.THIRD_PARTY)))
        assertFalse(PluginNetworkAuthHelper.trustsDeclaredHosts(info(PluginSource.REMOTE, TrustLevel.UNKNOWN)))
        assertFalse(PluginNetworkAuthHelper.trustsDeclaredHosts(null))
    }

    /** 87/92：官方插件不标待授权红标；市场第三方和文件导入的声明域名未授权就标，授权完不标。 */
    @Test
    fun `官方插件不标待授权红标，市场第三方和文件导入的标`() {
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = false), emptySet(), emptySet()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.TRUSTED, allowCustom = false), emptySet(), emptySet()))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false), setOf("old.example.com"), emptySet()))
        // 收自定义地址的市场第三方：用户填的地址放行，但声明域名未授权照样标红标。
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true), emptySet(), emptySet()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false), emptySet(), setOf("api.example.com")))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.FILE, TrustLevel.THIRD_PARTY), emptySet(), emptySet()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.FILE, TrustLevel.THIRD_PARTY), emptySet(), setOf("api.example.com")))
    }

    /** 未声明域名：官方、市场第三方、文件导入一律算未声明（直接阻止、不记待授权、无法授权）。 */
    @Test
    fun `未声明域名三类来源都算未声明`() {
        for (info in listOf(
            info(PluginSource.ASSET, TrustLevel.TRUSTED),
            info(PluginSource.REMOTE, TrustLevel.TRUSTED),
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY),
            info(PluginSource.FILE, TrustLevel.THIRD_PARTY),
        )) {
            assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(info, "evil.example.com", emptyList()))
            // 声明过的、用户填的都不算未声明。
            assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(info, "api.example.com", emptyList()))
            assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(info, "mine.example.com", listOf("mine.example.com")))
        }
        assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(null, "evil.example.com", emptyList()))
    }

    /** 能授权的只有声明 + 用户填的；以前记下的未声明待授权不再列、不标红标。 */
    @Test
    fun `未声明旧待授权不列不标红标`() {
        val market = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false)
        assertEquals(listOf("api.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(market, emptyList(), setOf("evil.example.com")))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            market, setOf("evil.example.com"), setOf("api.example.com")))
        // 已声明未授权照常标、照常列（授权流程不变）。
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(market, emptySet(), emptySet()))
        // 文件导入用户填的地址要逐个授权：列出来、标红标，授权完不标。
        val file = info(PluginSource.FILE, TrustLevel.THIRD_PARTY)
        assertEquals(listOf("api.example.com", "mine.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(file, listOf("mine.example.com"), setOf("evil.example.com")))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            file, setOf("evil.example.com"), setOf("api.example.com"), listOf("mine.example.com")))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            file, setOf("evil.example.com"), setOf("api.example.com", "mine.example.com"), listOf("mine.example.com")))
        // 市场第三方填的地址直接放行：不列、不标（声明的授权完）。
        val trusted = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true)
        assertEquals(listOf("api.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(trusted, listOf("mine.example.com"), setOf("evil.example.com")))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            trusted, setOf("evil.example.com"), setOf("api.example.com"), listOf("mine.example.com")))
        // 官方声明域名直接放行：不列。
        assertEquals(emptyList<String>(), PluginNetworkAuthHelper.authorizableHosts(
            info(PluginSource.ASSET, TrustLevel.TRUSTED), listOf("mine.example.com"), setOf("evil.example.com")))
    }
}
