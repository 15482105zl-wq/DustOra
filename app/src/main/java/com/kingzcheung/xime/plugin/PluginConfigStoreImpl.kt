package com.kingzcheung.xime.plugin

import android.app.Application
import android.content.Context
import com.kingzcheung.xime.plugin.core.config.PluginConfigStore
import com.kingzcheung.xime.plugin.core.lua.ws.NetworkPolicy
import com.kingzcheung.xime.util.FileLogger

class PluginConfigStoreImpl(
    private val app: Application,
    private val pluginId: String,
    private val cipher: ValueCipher = SecureValueCipher
) : PluginConfigStore {

    private val prefs: android.content.SharedPreferences =
        app.getSharedPreferences(SharedAiConnection.ownPrefsName(pluginId), Context.MODE_PRIVATE)

    /** 翻译、AI 改写、AI 回复：接口密钥、地址、模型、请求头存在共用的一份里（见 [SharedAiConnection]）。 */
    private val shared: android.content.SharedPreferences? =
        if (pluginId in SharedAiConnection.PLUGINS) {
            migrateSharedConnection(app, cipher)
            app.getSharedPreferences(SharedAiConnection.PREFS, Context.MODE_PRIVATE)
        } else null

    private fun prefsFor(key: String): android.content.SharedPreferences =
        if (shared != null && key in SharedAiConnection.KEYS) shared else prefs

    /**
     * 「用户亲手填」来源标记（键 → 用户填的域名），单独一个文件存：插件只能经 [set]/[remove]
     * 碰配置文件，够不着标记，写什么键都伪造不了。共用键的标记跟共用配置走同一口径。
     */
    private val userFilled: android.content.SharedPreferences =
        app.getSharedPreferences(SharedAiConnection.ownUserFilledPrefsName(pluginId), Context.MODE_PRIVATE)
    private val sharedUserFilled: android.content.SharedPreferences? =
        if (shared != null) {
            app.getSharedPreferences(SharedAiConnection.USER_FILLED_PREFS, Context.MODE_PRIVATE)
        } else null

    private fun userFilledPrefsFor(key: String): android.content.SharedPreferences =
        if (sharedUserFilled != null && key in SharedAiConnection.KEYS) sharedUserFilled else userFilled

    /** 「用户在下拉里选过」标记（键 → 选的域名）：和亲手填分开，选的预设地址可授权但不豁免。 */
    private val selected: android.content.SharedPreferences =
        app.getSharedPreferences(SharedAiConnection.ownSelectedPrefsName(pluginId), Context.MODE_PRIVATE)
    private val sharedSelected: android.content.SharedPreferences? =
        if (shared != null) {
            app.getSharedPreferences(SharedAiConnection.SELECTED_PREFS, Context.MODE_PRIVATE)
        } else null

    private fun selectedPrefsFor(key: String): android.content.SharedPreferences =
        if (sharedSelected != null && key in SharedAiConnection.KEYS) sharedSelected else selected

    // 标记存全部域名（逗号拼）：多选预设一个值里多个地址，每个都要记，
    // 只记第一个其余会变成未声明且无授权入口。单域名与旧标记格式相同。
    private fun markSelected(key: String, value: String) {
        val hosts = NetworkPolicy.extractHttpHosts(value)
        val editor = selectedPrefsFor(key).edit()
        if (hosts.isEmpty()) editor.remove(key) else editor.putString(key, hosts.joinToString(","))
        editor.apply()
    }

    private fun markUserFilled(key: String, value: String) {
        val hosts = NetworkPolicy.extractHttpHosts(value)
        val editor = userFilledPrefsFor(key).edit()
        // 只记域名：非网址的值（密钥、模型名）不留标记，清空输入框也把标记清掉。
        if (hosts.isEmpty()) editor.remove(key) else editor.putString(key, hosts.joinToString(","))
        editor.apply()
    }

    private fun markedHosts(prefs: android.content.SharedPreferences, key: String): Set<String> =
        prefs.getString(key, null)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()

    override fun get(key: String): String? {
        val stored = prefsFor(key).getString(key, null) ?: return null
        return when (val read = cipher.read(stored)) {
            is ValueCipher.Read.Value -> read.text
            ValueCipher.Read.Broken -> {
                // 日志只记插件和键名，不记值
                FileLogger.w(TAG, "插件配置读不出（不是这台手机的钥匙加密的）：$pluginId/$key")
                null
            }
            is ValueCipher.Read.Unavailable -> {
                FileLogger.w(TAG, "插件配置这会儿读不出，值还在，不许插件覆盖：$pluginId/$key（${read.cause?.javaClass?.simpleName}）")
                null
            }
        }
    }

    override fun isUnreadable(key: String): Boolean {
        val stored = prefsFor(key).getString(key, null) ?: return false
        return cipher.read(stored) is ValueCipher.Read.Unavailable
    }

    /** 插件自己写（Lua configSet）：不记来源标记。改成别的域名后旧标记与现值对不上，自动失效。 */
    override fun set(key: String, value: String) {
        prefsFor(key).edit().putString(key, cipher.encrypt(value)).apply()
    }

    /** 用户在配置界面亲手填：写值并记来源标记（标记只认填的那个域名）；亲手填盖掉旧的「选过」。 */
    override fun setByUser(key: String, value: String) {
        set(key, value)
        markUserFilled(key, value)
        selectedPrefsFor(key).edit().remove(key).apply()
    }

    /** 用户在下拉里选的预设值：清掉亲手填标记（不豁免），只记「选过」（走正常逐个授权）。 */
    override fun setBySelection(key: String, value: String) {
        set(key, value)
        userFilledPrefsFor(key).edit().remove(key).apply()
        markSelected(key, value)
    }

    fun isUserFilledKeys(): List<String> = keys().filter { isUserFilled(it) }

    fun isUserSelectedKeys(): List<String> = keys().filter { isUserSelected(it) }

    override fun isUserSelected(key: String): Boolean {
        val marked = markedHosts(selectedPrefsFor(key), key)
        if (marked.isEmpty()) return false
        return get(key)?.let { NetworkPolicy.extractHttpHosts(it).toSet() } == marked
    }

    override fun isUserFilled(key: String): Boolean {
        val marked = markedHosts(userFilledPrefsFor(key), key)
        if (marked.isEmpty()) return false
        // 存量配置没标记不算；插件把值改成别的域名后标记对不上，也不算。
        return get(key)?.let { NetworkPolicy.extractHttpHosts(it).toSet() } == marked
    }

    override fun remove(key: String) {
        prefsFor(key).edit().remove(key).apply()
        // 值删了标记一起删：之后插件再写回同域名，也不算用户填的/选的。
        userFilledPrefsFor(key).edit().remove(key).apply()
        selectedPrefsFor(key).edit().remove(key).apply()
    }

    override fun keys(): Set<String> =
        if (shared == null) prefs.all.keys
        else prefs.all.keys + shared.all.keys.filter { it in SharedAiConnection.KEYS }

    /** 合成一份时留下的、和现在用的不一样的旧接口设置（[SharedAiConnection.KEPT]）。[apiKey] 只露头尾。 */
    data class KeptConnection(val slot: String, val from: String, val apiKey: String?, val baseUrl: String?,
                              val model: String?, val sparkPassword: Boolean)

    fun keptConnections(): List<KeptConnection> {
        val raw = rawStore(shared ?: return emptyList())
        fun text(slot: String, key: String): String? = raw.raw(SharedAiConnection.keptKey(slot, key))?.let { stored ->
            when (val read = cipher.read(stored)) {
                is ValueCipher.Read.Value -> read.text.trim().ifEmpty { null }
                is ValueCipher.Read.Unavailable -> "（这会儿读不出）"
                ValueCipher.Read.Broken -> null
            }
        }
        return SharedAiConnection.slots(raw).map { slot ->
            KeptConnection(
                slot = slot,
                from = when (SharedAiConnection.origin(slot)) {
                    SharedAiConnection.EARLIER -> "恢复备份前用的"
                    "com.kingzcheung.xime.plugin.ai_rewrite" -> "升级前「AI 改写」里填的"
                    "com.kingzcheung.xime.plugin.translate" -> "升级前「翻译」里填的"
                    "com.kingzcheung.xime.plugin.ai_reply" -> "升级前「AI 回复」里填的"
                    else -> "之前填的"
                },
                apiKey = text(slot, "apiKey")?.let { if (it.startsWith("（")) it else maskKey(it) },
                baseUrl = text(slot, "baseUrl"),
                model = text(slot, "model"),
                sparkPassword = text(slot, "sparkPassword") != null,
            )
        }
    }

    /** 换上留着的那一份，现在用的那份留在它的位置。 */
    fun useKeptConnection(slot: String) {
        val prefs = shared ?: return
        val before = get("baseUrl")?.trim()
        synchronized(SharedAiConnection) { SharedAiConnection.use(rawStore(prefs), slot) }
        val after = get("baseUrl")?.trim()
        // 只在确实换了接口地址时才按亲手填记标记：没换地址组不许把存量地址洗成亲手填；
        // 换上的那份没有地址（地址被删）时旧标记一并清掉，同域名写回来也不生效。
        when {
            after.isNullOrEmpty() -> clearMarks("baseUrl")
            after != before -> {
                markUserFilled("baseUrl", after)
                clearSelectedMark("baseUrl")
            }
        }
        FileLogger.i(TAG, "AI 插件换上了留着的一份接口设置")
    }

    private fun clearMarks(key: String) {
        userFilledPrefsFor(key).edit().remove(key).apply()
        selectedPrefsFor(key).edit().remove(key).apply()
    }

    private fun clearSelectedMark(key: String) {
        selectedPrefsFor(key).edit().remove(key).apply()
    }

    /** 删掉留着的那一份（设置页确认过）。 */
    fun discardKeptConnection(slot: String) {
        val prefs = shared ?: return
        synchronized(SharedAiConnection) { SharedAiConnection.discard(rawStore(prefs), slot) }
    }

    private companion object {
        const val TAG = "PluginConfigStore"

        fun maskKey(key: String): String = if (key.length <= 8) "••••" else key.take(3) + "…" + key.takeLast(4)

        fun rawStore(p: android.content.SharedPreferences) = object : SharedAiConnection.RawStore {
            override fun raw(key: String): String? = p.getString(key, null)
            override fun put(key: String, raw: String) { p.edit().putString(key, raw).commit() }
            override fun remove(key: String) { if (p.contains(key)) p.edit().remove(key).commit() }
            override fun keys(): Set<String> = p.all.keys
        }

        /** 三个插件文件里还留着接口设置（第一次升级、恢复了旧备份）就搬进共用的一份；不一样的旧的几份留着。 */
        fun migrateSharedConnection(app: Application, cipher: ValueCipher) = synchronized(SharedAiConnection) {
            fun store(name: String) = rawStore(app.getSharedPreferences(name, Context.MODE_PRIVATE))
            fun plain(raw: String) = (cipher.read(raw) as? ValueCipher.Read.Value)?.text?.trim()
            val files = SharedAiConnection.PLUGINS.associateWith { store(SharedAiConnection.ownPrefsName(it)) }
            val sharedStore = store(SharedAiConnection.PREFS)
            // 迁移替换掉的共用值，旧来源标记不能留：同域名日后被写回来也不能凭旧标记生效。
            val before = SharedAiConnection.KEYS.associateWith { sharedStore.raw(it) }
            val moved = SharedAiConnection.migrate(files, sharedStore,
                filled = { raw ->
                    when (val read = cipher.read(raw)) {
                        is ValueCipher.Read.Value -> read.text.isNotBlank()
                        is ValueCipher.Read.Unavailable -> true
                        ValueCipher.Read.Broken -> false
                    }
                },
                // 读不出的不算同一个：宁可多留一份
                same = { a, b -> a == b || plain(a)?.let { it == plain(b) } == true },
            )
            // 按解密后的值比：同一明文重新加密密文也不同，比密文会误判变了、清掉来源标记。
            // 读不出的按变了处理（宁可清标记，不凭旧标记放行）。
            fun plainOrNull(raw: String?) = raw?.let { plain(it) }
            val changed = SharedAiConnection.KEYS.filter { key ->
                val a = before[key]; val b = sharedStore.raw(key)
                a != b && !(a != null && b != null && plainOrNull(a) != null && plainOrNull(a) == plainOrNull(b))
            }
            if (changed.isNotEmpty()) {
                val filledPrefs = app.getSharedPreferences(SharedAiConnection.USER_FILLED_PREFS, Context.MODE_PRIVATE)
                val selectedPrefs = app.getSharedPreferences(SharedAiConnection.SELECTED_PREFS, Context.MODE_PRIVATE)
                changed.forEach { key ->
                    filledPrefs.edit().remove(key).apply()
                    selectedPrefs.edit().remove(key).apply()
                }
            }
            // 只记做了这件事，不记值
            if (moved) FileLogger.i(TAG, "AI 插件的接口设置已合成一份（翻译、AI 改写、AI 回复共用）")
        }
    }
}
