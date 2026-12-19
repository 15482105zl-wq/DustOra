package com.kingzcheung.xime.service

/** A6：剪贴板/常用语面板开着时，用户点宿主输入框应收起面板回键盘。纯判断，可单测。 */
internal object PanelReturn {
    fun shouldCloseOnSelection(
        panelOpen: Boolean,
        internalFocus: Boolean,
        oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int,
        selfCommitEcho: Boolean,
    ): Boolean {
        if (!panelOpen || internalFocus || selfCommitEcho) return false
        if (newStart < 0 || newEnd < 0) return false
        return oldStart != newStart || oldEnd != newEnd
    }

    fun shouldCloseOnViewClicked(panelOpen: Boolean, internalFocus: Boolean): Boolean =
        panelOpen && !internalFocus
}
