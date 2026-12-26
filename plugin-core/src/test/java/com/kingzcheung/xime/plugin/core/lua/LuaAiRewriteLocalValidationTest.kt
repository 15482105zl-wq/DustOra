package com.kingzcheung.xime.plugin.core.lua

import com.kingzcheung.xime.plugin.core.config.PluginConfigStore
import com.kingzcheung.xime.plugin.core.config.UiNodeType
import com.kingzcheung.xime.plugin.core.lua.http.HttpHostApi
import com.kingzcheung.xime.plugin.core.lua.http.HttpResponse
import com.kingzcheung.xime.plugin.core.model.PluginContext
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.luaj.vm2.LuaValue
import java.io.File

/**
 * AI 改写 0.8.2 本地输出校验与面板下载确认：
 * 缩短不能比原文长、翻译不能同原文、完全一样提示「这次没有明显变化」、
 * 剥模板残留；移动数据下载本地模型先确认、Wi-Fi 一键；
 * 原文超 800 字的明确原因直接显示、不转去问接口。
 */
class LuaAiRewriteLocalValidationTest {

    private class Store : PluginConfigStore {
        val map = HashMap<String, String>()
        override fun get(key: String): String? = map[key]
        override fun set(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private class FakeLlm(
        var state: String = LocalLlmHostApi.STATE_READY,
        var metered: Boolean = false,
    ) : LocalLlmHostApi {
        var downloads = 0
        var output: String? = "我明天早上八点到公司，你们先开会吧。"
        var error: String? = null
        override fun status() = LocalLlmStatus(state,
            if (state == LocalLlmHostApi.STATE_DOWNLOADING) 40 else -1, 379, metered)
        override fun download(): String? { downloads++; state = LocalLlmHostApi.STATE_DOWNLOADING; return null }
        override fun rewrite(instruction: String, text: String, timeoutMs: Long): Pair<String?, String?> =
            output to error
    }

    private class CountingHttp : HttpHostApi {
        var calls = 0
        override fun request(method: String, url: String, headers: Map<String, String>,
            body: ByteArray?, timeoutMillis: Int?): HttpResponse {
            calls++
            return HttpResponse(status = 200,
                body = """{"choices":[{"message":{"content":"接口的结果不该出现。"}}]}""".toByteArray())
        }
        override fun lastError(): String? = null
    }

    private fun setup(key: String?, llm: FakeLlm): Triple<LuaToolPluginAdapter, CountingHttp, LuaScriptRuntime> {
        val dir = File("../plugins/ai-rewrite")
        val store = Store()
        key?.let { store.set("apiKey", it) }
        val http = CountingHttp()
        val runtime = LuaScriptRuntime("com.kingzcheung.xime.plugin.ai_rewrite", dir, "main.lua", store,
            httpHostApi = http, localLlmHostApi = llm)
        assertTrue("main.lua 应能加载", runtime.load())
        val adapter = LuaToolPluginAdapter(runtime, PluginContext(
            application = android.app.Application(),
            pluginInfo = PluginInfo(id = "com.kingzcheung.xime.plugin.ai_rewrite", name = "AI 改写",
                description = "测试", iconResId = 0, versionCode = 1, versionName = "0.8.2",
                path = File(dir, "main.lua").absolutePath, type = "tool"),
            configStore = store,
        ))
        return Triple(adapter, http, runtime)
    }

    private fun texts(state: com.kingzcheung.xime.plugin.core.api.ToolPanelState) =
        state.ui.orEmpty().filter { it.type == UiNodeType.TEXT }.map { it.value.orEmpty() }

    private fun validate(runtime: LuaScriptRuntime, mode: String, src: String, raw: String): String? {
        val cleaned = runtime.call("_cleanOutput", LuaValue.valueOf(raw), LuaValue.valueOf(src))
        val reason = runtime.call("_validate", LuaValue.valueOf(mode), LuaValue.valueOf(src), cleaned)
        return if (reason.isnil()) null else reason.tojstring()
    }

    private fun clean(runtime: LuaScriptRuntime, src: String, raw: String): String =
        runtime.call("_cleanOutput", LuaValue.valueOf(raw), LuaValue.valueOf(src)).tojstring()

    @Test
    fun `缩短不能比原文长，长一字也不行`() {
        val (_, _, runtime) = setup(key = null, llm = FakeLlm())
        val src = "这个方案我觉得还行吧，不过预算那块可能得再看看，别超了。"
        // 只长一点（旧的 5% 余量内）也拦
        val reason = validate(runtime, "shorten", src, src + "嗯。")
        assertTrue(reason!!.contains("比原文还长"))
        assertNull(validate(runtime, "shorten", src, "方案还行，预算再看看，别超。"))
    }

    @Test
    fun `翻译同原文和完全一样都提示这次没有明显变化`() {
        val (_, _, runtime) = setup(key = null, llm = FakeLlm())
        assertEquals("这次没有明显变化",
            validate(runtime, "translate", "你好，明天见。", "你好，明天见。"))
        assertEquals("这次没有明显变化",
            validate(runtime, "polish", "我明天去公司开会。", "我明天去公司开会。"))
        assertEquals("这次没有明显变化",
            validate(runtime, "shorten", "我明天去公司开会。", "我明天去公司开会。"))
        // 改错字没错原样输出是正常结果，不拦
        assertNull(validate(runtime, "fix", "我明天去公司开会。", "我明天去公司开会。"))
    }

    @Test
    fun `剥模板残留：特殊标记、角色行、没闭合的思考块`() {
        val (_, _, runtime) = setup(key = null, llm = FakeLlm())
        val src = "我明天早上八点到公司，你门先开会把。"
        assertEquals("我明天早上八点到公司，你们先开会吧。",
            clean(runtime, src, "<|im_start|>assistant\n我明天早上八点到公司，你们先开会吧。<|im_end|>"))
        assertEquals("我明天早上八点到公司，你们先开会吧。",
            clean(runtime, src, "assistant：我明天早上八点到公司，你们先开会吧。<|endoftext|>"))
        assertEquals("我明天早上八点到公司，你们先开会吧。",
            clean(runtime, src, "我明天早上八点到公司，你们先开会吧。<think>还没想完"))
        // 畸形残留剥不干净就拦下
        assertEquals("结果里有模板残留",
            validate(runtime, "polish", src, "我明天早上八点到公司，你们先开会吧。<|im"))
    }

    @Test
    fun `移动数据下载先确认再点一次才下，WiFi 一键下`() {
        val metered = FakeLlm(LocalLlmHostApi.STATE_MISSING, metered = true)
        val (adapter, _, _) = setup(key = null, llm = metered)
        var state = adapter.getPanelState("我明天早上八点到公司，你们先开会吧")
        assertTrue(texts(state).any { it == "当前使用移动数据，下载约 379 MB，再点一次确认" })
        adapter.onPanelAction("llm:download")
        assertEquals("第一次点只提示，不下载", 0, metered.downloads)
        state = adapter.getPanelState("")
        assertTrue(texts(state).any { it == "当前使用移动数据，下载约 379 MB，再点一次确认" })
        adapter.onPanelAction("llm:download")
        assertEquals("再点一次确认才下载", 1, metered.downloads)

        val wifi = FakeLlm(LocalLlmHostApi.STATE_MISSING, metered = false)
        val (adapter2, _, _) = setup(key = null, llm = wifi)
        adapter2.getPanelState("我明天早上八点到公司，你们先开会吧")
        adapter2.onPanelAction("llm:download")
        assertEquals("Wi-Fi 一键下载", 1, wifi.downloads)
    }

    @Test
    fun `原文超限原因直接显示，填了 API 也不转去问接口`() {
        val llm = FakeLlm().apply {
            output = null
            error = "这段太长，请选短一点，最多约 800 字"
        }
        val (adapter, http, _) = setup(key = "test-key", llm = llm)
        adapter.getPanelState("字".repeat(801))
        adapter.onPanelAction("mode:polish")
        val state = adapter.getPanelState("")
        assertTrue(state.items.isEmpty())
        assertTrue(texts(state).any { it == "这段太长，请选短一点，最多约 800 字" })
        assertEquals(0, http.calls)
    }
}
