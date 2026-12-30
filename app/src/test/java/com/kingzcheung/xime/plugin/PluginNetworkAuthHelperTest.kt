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
        assertTrue(PluginNetworkAuthHelper.trustsUserFilledHosts(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY)))
        assertTrue(PluginNetworkAuthHelper.trustsUserFilledHosts(info(PluginSource.ASSET, TrustLevel.TRUSTED)))
        assertTrue(PluginNetworkAuthHelper.trustsUserFilledHosts(info(PluginSource.SYSTEM, TrustLevel.TRUSTED)))
    }

    @Test
    fun `文件导入的非官方插件、不收自定义地址的插件仍要授权`() {
        assertFalse(PluginNetworkAuthHelper.trustsUserFilledHosts(info(PluginSource.FILE, TrustLevel.THIRD_PARTY)))
        assertFalse(PluginNetworkAuthHelper.trustsUserFilledHosts(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false)))
        assertFalse(PluginNetworkAuthHelper.trustsUserFilledHosts(null))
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
            info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = false), emptySet(), emptySet(), emptyList(), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.TRUSTED, allowCustom = false), emptySet(), emptySet(), emptyList(), emptyList()))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false), setOf("old.example.com"), emptySet(), emptyList(), emptyList()))
        // 收自定义地址的市场第三方：用户填的地址放行，但声明域名未授权照样标红标。
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true), emptySet(), emptySet(), listOf("mine.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false), emptySet(), setOf("api.example.com"), emptyList(), emptyList()))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.FILE, TrustLevel.THIRD_PARTY), emptySet(), emptySet(), emptyList(), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            info(PluginSource.FILE, TrustLevel.THIRD_PARTY), emptySet(), setOf("api.example.com"), emptyList(), emptyList()))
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
            assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(info, "evil.example.com", emptyList(), emptyList()))
            // 声明过的、用户亲手填的都不算未声明。
            assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(info, "api.example.com", emptyList(), emptyList()))
            assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(info, "mine.example.com", listOf("mine.example.com"), emptyList()))
        }
        assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(null, "evil.example.com", emptyList(), emptyList()))
    }

    /**
     * 插件自己 configSet 写进配置的地址、没有来源标记的存量配置，都不在用户填写名单里：
     * 按未声明处理——不豁免、不列授权入口、不标红标（旧待授权记录也不算）。
     */
    @Test
    fun `插件自写和存量无标记的地址不豁免`() {
        for (info in listOf(
            info(PluginSource.ASSET, TrustLevel.TRUSTED),
            info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY),
            info(PluginSource.FILE, TrustLevel.THIRD_PARTY),
        )) {
            // 配置里有 evil.example.com，但用户填写名单是空的（自写/存量无标记）。
            assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(info, "evil.example.com", emptyList(), emptyList()))
            assertFalse("evil.example.com" in PluginNetworkAuthHelper.authorizableHosts(
                info, emptyList(), setOf("evil.example.com"), emptyList()))
        }
        // 市场第三方声明域名授权完后，自写地址不让列表亮红标。
        val market = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY)
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            market, setOf("evil.example.com"), setOf("api.example.com"), emptyList(), emptyList()))
    }

    /** 用户亲手填的地址：受信任的直接放行不列不标；文件导入的列出来逐个授权。 */
    @Test
    fun `用户亲手填的地址豁免或走授权`() {
        val market = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY)
        assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(market, "mine.example.com", listOf("mine.example.com"), emptyList()))
        assertEquals(listOf("api.example.com"), PluginNetworkAuthHelper.authorizableHosts(
            market, listOf("mine.example.com"), setOf("mine.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            market, setOf("mine.example.com"), setOf("api.example.com"), listOf("mine.example.com"), emptyList()))

        val file = info(PluginSource.FILE, TrustLevel.THIRD_PARTY)
        assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(file, "mine.example.com", listOf("mine.example.com"), emptyList()))
        assertEquals(listOf("api.example.com", "mine.example.com"), PluginNetworkAuthHelper.authorizableHosts(
            file, listOf("mine.example.com"), emptySet(), emptyList()))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            file, emptySet(), setOf("api.example.com"), listOf("mine.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            file, emptySet(), setOf("api.example.com", "mine.example.com"), listOf("mine.example.com"), emptyList()))
    }

    /**
     * 官方死循环消除：官方 + 不收自定义地址 + 配置里有地址时，按未声明同一口径——
     * 不列授权入口（详情页/配置页）、不标红标（列表）、运行时算未声明（不记待授权、不跳页）。
     * 官方收自定义地址时用户填的照常放行，同样不列不标。
     */
    @Test
    fun `官方不收自定义地址时配置地址按未声明处理不死循环`() {
        for (official in listOf(
            info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = false),
            info(PluginSource.SYSTEM, TrustLevel.TRUSTED, allowCustom = false),
            info(PluginSource.REMOTE, TrustLevel.TRUSTED, allowCustom = false),
        )) {
            assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(
                official, "mine.example.com", listOf("mine.example.com"), emptyList()))
            assertEquals(emptyList<String>(), PluginNetworkAuthHelper.authorizableHosts(
                official, listOf("mine.example.com"), setOf("mine.example.com"), emptyList()))
            assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
                official, setOf("mine.example.com"), emptySet(), listOf("mine.example.com"), emptyList()))
            // 声明域名照常放行，不受影响。
            assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(official, "api.example.com", emptyList(), emptyList()))
        }
        val officialCustom = info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = true)
        assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(
            officialCustom, "mine.example.com", listOf("mine.example.com"), emptyList()))
        assertEquals(emptyList<String>(), PluginNetworkAuthHelper.authorizableHosts(
            officialCustom, listOf("mine.example.com"), setOf("mine.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            officialCustom, setOf("mine.example.com"), emptySet(), listOf("mine.example.com"), emptyList()))
    }

    /** 能授权的只有声明 + 用户填的；以前记下的未声明待授权不再列、不标红标。 */
    @Test
    fun `未声明旧待授权不列不标红标`() {
        val market = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = false)
        assertEquals(listOf("api.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(market, emptyList(), setOf("evil.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            market, setOf("evil.example.com"), setOf("api.example.com"), emptyList(), emptyList()))
        // 已声明未授权照常标、照常列（授权流程不变）。
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(market, emptySet(), emptySet(), emptyList(), emptyList()))
        // 文件导入用户填的地址要逐个授权：列出来、标红标，授权完不标。
        val file = info(PluginSource.FILE, TrustLevel.THIRD_PARTY)
        assertEquals(listOf("api.example.com", "mine.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(file, listOf("mine.example.com"), setOf("evil.example.com"), emptyList()))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            file, setOf("evil.example.com"), setOf("api.example.com"), listOf("mine.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            file, setOf("evil.example.com"), setOf("api.example.com", "mine.example.com"), listOf("mine.example.com"), emptyList()))
        // 市场第三方填的地址直接放行：不列、不标（声明的授权完）。
        val trusted = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true)
        assertEquals(listOf("api.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(trusted, listOf("mine.example.com"), setOf("evil.example.com"), emptyList()))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            trusted, setOf("evil.example.com"), setOf("api.example.com"), listOf("mine.example.com"), emptyList()))
        // 官方声明域名直接放行：不列。
        assertEquals(emptyList<String>(), PluginNetworkAuthHelper.authorizableHosts(
            info(PluginSource.ASSET, TrustLevel.TRUSTED), listOf("mine.example.com"), setOf("evil.example.com"), emptyList()))
    }

    /**
     * 三入口一致：列表红标（hasPendingNetwork）、详情页与配置页授权名单（authorizableHosts）
     * 用同一份用户填写名单时，红标亮不亮与名单里有没有未授权域名永远对得上，
     * 且名单里的域名运行时都不算未声明（点了授权真能放行，不死循环）。
     */
    @Test
    fun `列表详情配置三入口口径一致`() {
        data class Case(
            val info: PluginInfo,
            val userFilled: List<String>,
            val pending: Set<String>,
            val authorized: Set<String>,
        )
        val cases = listOf(
            // 官方不收自定义 + 配置有地址：三处都不出现。
            Case(info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = false),
                listOf("mine.example.com"), setOf("mine.example.com"), emptySet()),
            // 官方收自定义 + 用户填的：已放行，三处都不出现。
            Case(info(PluginSource.REMOTE, TrustLevel.TRUSTED, allowCustom = true),
                listOf("mine.example.com"), setOf("mine.example.com"), emptySet()),
            // 市场第三方：声明未授权亮红标且在名单里；用户填的放行不在名单里。
            Case(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true),
                listOf("mine.example.com"), setOf("evil.example.com"), emptySet()),
            Case(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true),
                listOf("mine.example.com"), emptySet(), setOf("api.example.com")),
            // 文件导入：用户填的要授权，亮红标且在名单里；授权完都不出现。
            Case(info(PluginSource.FILE, TrustLevel.THIRD_PARTY),
                listOf("mine.example.com"), setOf("evil.example.com"), setOf("api.example.com")),
            Case(info(PluginSource.FILE, TrustLevel.THIRD_PARTY),
                listOf("mine.example.com"), emptySet(), setOf("api.example.com", "mine.example.com")),
            // 插件自写/存量无标记：用户填写名单为空，旧待授权不亮红标、不进名单。
            Case(info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY, allowCustom = true),
                emptyList(), setOf("evil.example.com"), setOf("api.example.com")),
        )
        for (case in cases) {
            val hosts = PluginNetworkAuthHelper.authorizableHosts(case.info, case.userFilled, case.pending, emptyList())
            assertEquals(
                "红标与授权名单不一致：${case.info.source}/${case.info.trustLevel} userFilled=${case.userFilled}",
                hosts.any { it !in case.authorized },
                PluginNetworkAuthHelper.hasPendingNetwork(case.info, case.pending, case.authorized, case.userFilled, emptyList()),
            )
            for (host in hosts) {
                assertFalse(
                    "名单里的 $host 运行时算未声明，授权了也放行不了",
                    PluginNetworkAuthHelper.isUndeclaredHost(case.info, host, case.userFilled, emptyList()),
                )
            }
        }
    }

    /** 下拉选的预设地址：可逐个授权但不豁免；官方选的预设也给入口，不收自定义的官方按未声明。 */
    @Test
    fun `下拉选的预设地址走正常授权不豁免`() {
        val market = info(PluginSource.REMOTE, TrustLevel.THIRD_PARTY)
        val selected = listOf("preset.example.com")
        assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(
            market, "preset.example.com", emptyList(), selected))
        // 受信任插件亲手填的豁免，选的照样列出来要授权、标红标。
        assertEquals(listOf("api.example.com", "preset.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(market, emptyList(), emptySet(), selected))
        assertTrue(PluginNetworkAuthHelper.hasPendingNetwork(
            market, emptySet(), setOf("api.example.com"), emptyList(), selected))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            market, emptySet(), setOf("api.example.com", "preset.example.com"), emptyList(), selected))
        // 文件导入同样列出来授权。
        val file = info(PluginSource.FILE, TrustLevel.THIRD_PARTY)
        assertEquals(listOf("api.example.com", "preset.example.com"),
            PluginNetworkAuthHelper.authorizableHosts(file, emptyList(), emptySet(), selected))
        // 官方收自定义：声明域名放行，选的预设给授权入口。
        val official = info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = true)
        assertEquals(selected,
            PluginNetworkAuthHelper.authorizableHosts(official, emptyList(), emptySet(), selected))
        assertFalse(PluginNetworkAuthHelper.isUndeclaredHost(
            official, "preset.example.com", emptyList(), selected))
        // 官方不收自定义：选的预设按未声明，不列不标。
        val officialNoCustom = info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = false)
        assertTrue(PluginNetworkAuthHelper.isUndeclaredHost(
            officialNoCustom, "preset.example.com", emptyList(), selected))
        assertEquals(emptyList<String>(),
            PluginNetworkAuthHelper.authorizableHosts(officialNoCustom, emptyList(), emptySet(), selected))
        assertFalse(PluginNetworkAuthHelper.hasPendingNetwork(
            officialNoCustom, emptySet(), emptySet(), emptyList(), selected))
    }

    /** 英文界面三条联网提示（使用前、未声明、被拒绝）都要有英文，不能整句留中文。 */
    @Test
    fun `英文界面三条联网提示都有英文`() {
        val english = com.kingzcheung.xime.ui.i18n.UiTranslations.parse(
            java.io.File("src/main/assets/i18n/en.tsv").readText())
        val prompts = listOf(
            "插件「Demo」还不能连 api.example.com\n已打开它的设置页，在「联网」里授权后再试",
            "插件「Demo」想连未声明的域名 evil.example.com，已阻止；未声明的域名无法授权",
            "插件「Demo」联网被拒绝：访问 api.example.com 没授权\n在它设置页的「联网」里授权后再试",
            "插件「Demo」联网被拒绝：插件未声明访问域名 evil.example.com，已阻止联网，未声明的域名无法授权\n在它设置页的「联网」里授权后再试",
        )
        for (prompt in prompts) {
            val translated = english.translate(prompt)
            assertFalse(
                "英文界面仍有中文：$translated",
                com.kingzcheung.xime.ui.i18n.UiTranslations.hasHan(translated),
            )
        }
    }

    /** 官方不收自定义地址：运行时只认声明域名，以前授权过的选填地址也不放行。 */
    @Test
    fun `官方不收自定义地址运行时过滤旧授权`() {
        val officialNoCustom = info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = false)
        assertEquals(setOf("api.example.com"), PluginNetworkAuthHelper.runtimeAuthorizedHosts(
            officialNoCustom, setOf("preset.example.com", "api.example.com"), setOf("mine.example.com")))
        // 收自定义地址的官方：声明域名加亲手填放行，选的预设授权过才放行。
        val officialCustom = info(PluginSource.ASSET, TrustLevel.TRUSTED, allowCustom = true)
        assertEquals(setOf("api.example.com", "mine.example.com", "preset.example.com"),
            PluginNetworkAuthHelper.runtimeAuthorizedHosts(
                officialCustom, setOf("preset.example.com"), setOf("mine.example.com")))
        // 文件导入：亲手填不豁免，授权过才放行。
        val file = info(PluginSource.FILE, TrustLevel.THIRD_PARTY)
        assertEquals(setOf("preset.example.com"), PluginNetworkAuthHelper.runtimeAuthorizedHosts(
            file, setOf("preset.example.com"), setOf("mine.example.com")))
    }
}
