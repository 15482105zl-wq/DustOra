package com.kingzcheung.xime.ui

import android.view.View
import android.widget.EditText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick

/**
 * 测试输入框不参与自动填充。设备上装着会给每个输入框都出建议的自动填充服务时（12-15 的模拟器装了 t.fill/t.FakeFill，
 * 每个框给 3 个建议），键盘照规矩把候选栏让给自动填充建议，工具栏按钮就不在了：点「键盘调节」「手写」或菜单的测试
 * 全部报「找不到节点」（Compose 把它写成 "Failed to inject touch input"）。测自动填充建议栏本身的用例不要用这个。
 */
internal fun EditText.withoutAutofill(): EditText = apply {
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
}

/**
 * 等屏幕键盘真的展开。模拟器带虚拟 PC 键盘（或先行实体键盘测试把注入按键记成「打过字」）时，
 * 输入法按实体键盘规则只出紧凑浮条，软件键盘按键不在语义树里，后面的点按全部超时且看不出原因。
 * 这里先等任一输入面出现，是浮条就点它自带的「展开屏幕键盘」，再等语言键出现；
 * 超时把当时看到的输入面写进失败信息，不留裸 ComposeTimeout。
 * 返回 true 表示屏幕键盘已展开；false 表示只剩浮条且无展开入口（调用方决定 Assume 跳过还是断言失败）。
 */
internal fun ComposeTestRule.awaitSoftKeyboard(timeoutMillis: Long = 30_000): Boolean {
    fun has(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    fun softShown() = has("language-key-control") || has("keyboard-underlay")
    runCatching {
        waitUntil(timeoutMillis) { softShown() || has("hardware-keyboard-toolbar") }
    }.onFailure {
        throw AssertionError(
            "等不到任何输入面（${timeoutMillis}ms）：language-key-control=${has("language-key-control")} " +
                "keyboard-underlay=${has("keyboard-underlay")} hardware-keyboard-toolbar=${has("hardware-keyboard-toolbar")}。" +
                "先查模拟器前置：show_ime_with_hard_keyboard 是否为 1、默认输入法是否已切到本应用。", it)
    }
    if (softShown()) return true
    // 紧凑浮条：点展开按钮换回完整屏幕键盘（与用户在浮条上点的同一个入口）。
    if (!has("hardware-toolbar-keyboard")) return false
    onNodeWithTag("hardware-toolbar-keyboard", useUnmergedTree = true).performClick()
    return runCatching { waitUntil(timeoutMillis) { softShown() }; true }.getOrDefault(false)
}
