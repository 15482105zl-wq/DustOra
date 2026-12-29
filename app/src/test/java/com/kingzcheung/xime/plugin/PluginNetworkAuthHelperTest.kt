package com.kingzcheung.xime.plugin

import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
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
}
