package com.kingzcheung.xime.plugin.core.util

import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel

/**
 * 插件信任等级判定。
 *
 * Lua 脚本插件无 APK 签名，manifest 和市场目录也没有可信的作者字段（作者可自填），
 * 所以「官方」不能只看来源：内置（ASSET / SYSTEM）是随应用发布的，算官方；
 * 市场（REMOTE）里只有已知官方插件 id 才算官方，市场上的第三方插件显示「第三方」；
 * 用户自己导入的文件（FILE）一律第三方，哪怕 id 和官方插件重名。
 */
object PluginSignatureUtil {

    /** 已知官方插件 id（自家市场目录里的插件，含已下架的 AI 回复和日语）。新官方插件上架时加到这里。 */
    val OFFICIAL_PLUGIN_IDS: Set<String> = setOf(
        "com.kingzcheung.xime.plugin.ai_rewrite",
        "com.kingzcheung.xime.plugin.translate",
        "com.kingzcheung.xime.plugin.caption",
        "com.kingzcheung.xime.plugin.contacts",
        "com.cyletix.cyime.plugin.transcribe",
        "com.cyime.plugin.windows_clipboard",
        "com.kingzcheung.xime.plugin.ai_reply",
        "com.kingzcheung.xime.plugin.japanese",
    )

    fun classifyLuaPlugin(source: PluginSource, pluginId: String = ""): TrustLevel {
        return when (source) {
            PluginSource.SYSTEM, PluginSource.ASSET -> TrustLevel.TRUSTED
            PluginSource.REMOTE ->
                if (pluginId in OFFICIAL_PLUGIN_IDS) TrustLevel.TRUSTED else TrustLevel.THIRD_PARTY
            PluginSource.FILE -> TrustLevel.THIRD_PARTY
        }
    }
}
