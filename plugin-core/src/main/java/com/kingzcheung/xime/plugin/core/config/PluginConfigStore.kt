package com.kingzcheung.xime.plugin.core.config

interface PluginConfigStore {
    fun get(key: String): String?
    /** 插件自己写配置（Lua configSet 走这里）：不产生「用户亲手填」的来源标记，不豁免联网授权。 */
    fun set(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>

    /**
     * 用户在配置界面亲手填的值（只有宿主配置界面能调，Lua 够不着）：记下来源标记，
     * 填的接口地址才算用户同意、才可能豁免联网授权。默认实现不记标记（不豁免，宁严勿松）。
     */
    fun setByUser(key: String, value: String) = set(key, value)

    /**
     * 用户在下拉/多选/开关里选的值（预设地址不是亲手填的）：不记「用户亲手填」标记、不豁免，
     * 只记「用户选过」，走正常逐个授权。默认实现按插件自写处理（不豁免也不可授权，宁严勿松）。
     */
    fun setBySelection(key: String, value: String) = set(key, value)

    /** 这个键现在的值是不是用户在下拉里选的那个（标记与当前值的域名对得上才算）。 */
    fun isUserSelected(key: String): Boolean = false

    /**
     * 这个键现在的值是不是用户亲手填的那个（标记与当前值的域名对得上才算）。
     * 存量配置没有标记，一律不算（不祖父放行）；插件把值改成别的域名后也不算。
     */
    fun isUserFilled(key: String): Boolean = false

    /**
     * 这个键存着值，但这会儿读不出（[get] 给的是 null）：系统钥匙一时取不到，过一会儿还能读。
     * 插件见 null 会当成「没填」写默认值，盖掉用户填的，所以这时不许插件改它（见 LuaHostApiImpl.configSet）。
     */
    fun isUnreadable(key: String): Boolean = false
}

object NoopPluginConfigStore : PluginConfigStore {
    override fun get(key: String): String? = null
    override fun set(key: String, value: String) {}
    override fun remove(key: String) {}
    override fun keys(): Set<String> = emptySet()
}
