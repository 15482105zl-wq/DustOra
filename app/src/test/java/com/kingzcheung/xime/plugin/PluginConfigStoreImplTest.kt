package com.kingzcheung.xime.plugin

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.plugin.core.config.PluginConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.mockito.kotlin.verify

class PluginConfigStoreImplTest {

    /** 可逆 fake：`enc:` 前缀模拟加密值，无前缀视为历史明文。 */
    private class FakeCipher : ValueCipher {
        override fun encrypt(plain: String): String = "enc:" + plain
        override fun decrypt(stored: String): String? =
            if (stored.startsWith("enc:")) stored.removePrefix("enc:") else stored
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private val stored = HashMap<String, String>()
    private val cipher = FakeCipher()
    private lateinit var app: Application
    private lateinit var store: PluginConfigStore
    /** 每个设置文件一份 backing：配置、来源标记、共用配置互不串（和真机上分文件存一样）。 */
    private val files = HashMap<String, HashMap<String, String>>()

    private fun fakePrefs(backing: HashMap<String, String>): Pair<SharedPreferences, SharedPreferences.Editor> {
        val p = mock(SharedPreferences::class.java)
        val e = mock(SharedPreferences.Editor::class.java)
        `when`(p.edit()).thenReturn(e)
        `when`(e.putString(org.mockito.kotlin.any(), org.mockito.kotlin.any())).thenAnswer {
            backing[it.getArgument(0)] = it.getArgument(1)
            e
        }
        `when`(e.remove(org.mockito.kotlin.any())).thenAnswer {
            backing.remove(it.getArgument(0))
            e
        }
        `when`(e.apply()).then {}
        `when`(e.commit()).thenReturn(true)
        `when`(p.getString(org.mockito.kotlin.any(), org.mockito.kotlin.anyOrNull())).thenAnswer {
            backing[it.getArgument(0)]
        }
        `when`(p.contains(org.mockito.kotlin.any())).thenAnswer { it.getArgument<String>(0) in backing }
        `when`(p.all).thenAnswer { HashMap(backing) }
        return p to e
    }

    @Before
    fun setUp() {
        files.clear()
        stored.clear()
        val own = fakePrefs(stored)
        prefs = own.first
        editor = own.second
        files["plugin_cfg_com.test.plugin"] = stored
        val mocks = HashMap<String, SharedPreferences>()
        mocks["plugin_cfg_com.test.plugin"] = prefs
        app = mock(Application::class.java)
        `when`(app.getSharedPreferences(org.mockito.kotlin.any(), org.mockito.kotlin.any())).thenAnswer {
            val name = it.getArgument<String>(0)
            mocks.getOrPut(name) { fakePrefs(files.getOrPut(name) { HashMap() }).first }
        }
        store = PluginConfigStoreImpl(app, "com.test.plugin", cipher)
    }

    @Test
    fun `set stores encrypted value`() {
        store.set("apiKey", "secret-123")

        assertEquals("enc:secret-123", stored["apiKey"])
    }

    @Test
    fun `get decrypts encrypted value`() {
        stored["apiKey"] = "enc:secret-123"

        assertEquals("secret-123", store.get("apiKey"))
    }

    @Test
    fun `get returns legacy plaintext as-is`() {
        stored["apiKey"] = "secret-123"

        assertEquals("secret-123", store.get("apiKey"))
    }

    @Test
    fun `get returns null when key missing`() {
        assertNull(store.get("missing"))
    }

    @Test
    fun `remove deletes key`() {
        stored["apiKey"] = "enc:secret-123"

        store.remove("apiKey")

        verify(editor).remove("apiKey")
        assertNull(stored["apiKey"])
    }

    @Test
    fun `keys delegates to prefs`() {
        stored["a"] = "enc:1"
        stored["b"] = "enc:2"

        assertEquals(setOf("a", "b"), store.keys())
    }

    // ---- 12-01 更新后翻译的接口地址和模型被默认值盖掉：读不出 ≠ 没填 ----

    /** `enc:` 值：[down] 里的键这会儿解不开（系统钥匙取不到），`bad:` 是别的手机的钥匙加密的。 */
    private class FlakyCipher(val down: MutableSet<String>) : ValueCipher {
        override fun encrypt(plain: String): String = "enc:" + plain
        override fun decrypt(stored: String): String? = (read(stored) as? ValueCipher.Read.Value)?.text
        override fun read(stored: String): ValueCipher.Read = when {
            stored.startsWith("bad:") -> ValueCipher.Read.Broken
            stored.removePrefix("enc:") in down -> ValueCipher.Read.Unavailable(IllegalStateException("busy"))
            else -> ValueCipher.Read.Value(stored.removePrefix("enc:"))
        }
    }

    private fun flakyStore(down: MutableSet<String>): PluginConfigStore {
        val app = mock(Application::class.java)
        `when`(app.getSharedPreferences(org.mockito.kotlin.any(), org.mockito.kotlin.any())).thenReturn(prefs)
        return PluginConfigStoreImpl(app, "com.test.plugin", FlakyCipher(down))
    }

    @Test
    fun `value that cannot be read right now is reported unreadable and kept`() {
        stored["baseUrl"] = "enc:https://api.deepseek.com/v1"
        val down = mutableSetOf("https://api.deepseek.com/v1")
        val flaky = flakyStore(down)

        assertNull(flaky.get("baseUrl"))
        assertTrue(flaky.isUnreadable("baseUrl"))
        assertEquals("enc:https://api.deepseek.com/v1", stored["baseUrl"])

        down.clear()
        assertFalse(flaky.isUnreadable("baseUrl"))
        assertEquals("https://api.deepseek.com/v1", flaky.get("baseUrl"))
    }

    @Test
    fun `value from another device's key is not unreadable, so it can be replaced`() {
        stored["model"] = "bad:xxxx"
        val flaky = flakyStore(mutableSetOf())

        assertNull(flaky.get("model"))
        assertFalse(flaky.isUnreadable("model"))
    }

    @Test
    fun `missing or readable keys are not unreadable`() {
        stored["model"] = "enc:deepseek-chat"
        assertFalse(store.isUnreadable("model"))
        assertFalse(store.isUnreadable("missing"))
    }

    // ---- 用户亲手填来源标记：插件自写/存量无标记不豁免，用户在配置界面填的才算 ----

    @Test
    fun `plugin written url has no user filled marker`() {
        // Lua configSet 走 set：写进去的接口地址不算用户填的。
        store.set("baseUrl", "https://evil.example.com/v1")
        assertFalse(store.isUserFilled("baseUrl"))
        // 插件写什么键都伪造不了标记（标记在另一个文件里，configKeys 也看不见）。
        store.set("plugin_cfg_user_filled_com.test.plugin", "evil.example.com")
        assertFalse(store.isUserFilled("baseUrl"))
        assertEquals(setOf("baseUrl", "plugin_cfg_user_filled_com.test.plugin"), store.keys())
    }

    @Test
    fun `legacy stored url without marker is not user filled`() {
        // 存量配置（升级前就存着的）没有标记，不祖父放行。
        stored["baseUrl"] = "enc:https://mine.example.com/v1"
        assertFalse(store.isUserFilled("baseUrl"))
    }

    @Test
    fun `user filled url is marked and plugin rewriting host loses it`() {
        store.setByUser("baseUrl", "https://mine.example.com/v1")
        assertTrue(store.isUserFilled("baseUrl"))
        // 标记不进配置键列表，插件看不见也改不了。
        assertEquals(setOf("baseUrl"), store.keys())

        // 插件把地址改成别的域名：标记对不上，不再算用户填的。
        store.set("baseUrl", "https://evil.example.com/v1")
        assertFalse(store.isUserFilled("baseUrl"))

        // 同域名改路径仍是用户填的那个接口；用户重新填别的域名，标记跟着换。
        store.set("baseUrl", "https://mine.example.com/v2")
        assertTrue(store.isUserFilled("baseUrl"))
        store.setByUser("baseUrl", "https://other.example.com/v1")
        assertTrue(store.isUserFilled("baseUrl"))
        store.set("baseUrl", "https://mine.example.com/v1")
        assertFalse(store.isUserFilled("baseUrl"))
    }

    @Test
    fun `clearing or removing user filled url drops marker`() {
        store.setByUser("baseUrl", "https://mine.example.com/v1")
        assertTrue(store.isUserFilled("baseUrl"))
        // 用户在配置界面清空：标记清掉，插件再写回同域名也不算用户填的。
        store.setByUser("baseUrl", "")
        assertFalse(store.isUserFilled("baseUrl"))
        store.set("baseUrl", "https://mine.example.com/v1")
        assertFalse(store.isUserFilled("baseUrl"))

        store.setByUser("baseUrl", "https://mine.example.com/v1")
        store.remove("baseUrl")
        store.set("baseUrl", "https://mine.example.com/v1")
        assertFalse(store.isUserFilled("baseUrl"))
    }

    @Test
    fun `non url user values leave no marker`() {
        store.setByUser("apiKey", "secret-123")
        store.setByUser("model", "deepseek-chat")
        assertFalse(store.isUserFilled("apiKey"))
        assertFalse(store.isUserFilled("model"))
    }

    @Test
    fun `shared ai connection marker is shared across its plugins`() {
        // 翻译、AI 改写、AI 回复共用一份接口设置：在哪个插件页填的，另两个都认标记。
        val translate = PluginConfigStoreImpl(app, "com.kingzcheung.xime.plugin.translate", cipher)
        val rewrite = PluginConfigStoreImpl(app, "com.kingzcheung.xime.plugin.ai_rewrite", cipher)
        translate.setByUser("baseUrl", "https://mine.example.com/v1")
        assertTrue(translate.isUserFilled("baseUrl"))
        assertTrue(rewrite.isUserFilled("baseUrl"))
        // 插件自写改掉共用地址，三个插件的标记一起失效。
        rewrite.set("baseUrl", "https://evil.example.com/v1")
        assertFalse(translate.isUserFilled("baseUrl"))
        assertFalse(rewrite.isUserFilled("baseUrl"))
    }

    @Test
    fun `selected preset url is not user filled but is user selected`() {
        // 下拉选的预设地址：清亲手填标记，只记选过，走正常授权不豁免。
        store.setByUser("baseUrl", "https://mine.example.com/v1")
        assertTrue(store.isUserFilled("baseUrl"))
        store.setBySelection("baseUrl", "https://preset.example.com/v1")
        assertFalse(store.isUserFilled("baseUrl"))
        assertTrue(store.isUserSelected("baseUrl"))
        // 插件把地址改成别的域名：选过标记对不上，也不算。
        store.set("baseUrl", "https://evil.example.com/v1")
        assertFalse(store.isUserSelected("baseUrl"))
        // 亲手填盖掉选过。
        store.setBySelection("baseUrl", "https://preset.example.com/v1")
        store.setByUser("baseUrl", "https://mine.example.com/v1")
        assertTrue(store.isUserFilled("baseUrl"))
        assertFalse(store.isUserSelected("baseUrl"))
        // 删值两个标记一起删。
        store.setBySelection("baseUrl", "https://preset.example.com/v1")
        store.remove("baseUrl")
        store.set("baseUrl", "https://preset.example.com/v1")
        assertFalse(store.isUserSelected("baseUrl"))
        assertFalse(store.isUserFilled("baseUrl"))
    }

    @Test
    fun `migration replacing shared url clears old source marker`() {
        // 共用那份现在是用户亲手填的 mine 并带标记；插件文件里恢复出一份填了密钥的 other，
        // 迁移把共用值换成 other，旧标记必须清掉。
        files[SharedAiConnection.PREFS] = hashMapOf(
            "apiKey" to "enc:key-a", "baseUrl" to "enc:https://mine.example.com/v1")
        files[SharedAiConnection.USER_FILLED_PREFS] = hashMapOf("baseUrl" to "mine.example.com")
        files[SharedAiConnection.ownPrefsName("com.kingzcheung.xime.plugin.ai_rewrite")] = hashMapOf(
            "apiKey" to "enc:key-b", "baseUrl" to "enc:https://other.example.com/v1")
        val rewrite = PluginConfigStoreImpl(app, "com.kingzcheung.xime.plugin.ai_rewrite", cipher)
        assertEquals("https://other.example.com/v1", rewrite.get("baseUrl"))
        assertFalse(rewrite.isUserFilled("baseUrl"))
        // 日后同域名被写回来，也不能凭旧标记生效。
        rewrite.set("baseUrl", "https://mine.example.com/v1")
        assertFalse(rewrite.isUserFilled("baseUrl"))
    }
}
