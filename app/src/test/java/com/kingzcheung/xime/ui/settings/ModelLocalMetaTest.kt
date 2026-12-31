package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** 已安装行 meta 与模型商店卡片同一口径：已装 · 在用/未生效 · 版本号 · 大小 · 日期 · 补充。 */
class ModelLocalMetaTest {
    @Test fun inUseShowsVersionAndSize() {
        assertEquals(
            "已装 · 在用 · v2 · 约 7 MB · 2026-12-01",
            modelLocalMeta(true, inUse = true, installedVersion = "v2",
                sizeLabel = "约 7 MB", dateText = "2026-12-01", notes = emptyList()),
        )
    }

    @Test fun notInUseSaysSo() {
        assertEquals(
            "已装 · 未生效 · v11b · 约 132 MB",
            modelLocalMeta(true, inUse = false, installedVersion = "v11b",
                sizeLabel = "约 132 MB", dateText = null, notes = emptyList()),
        )
    }

    /** 在用真值还没查到时只写已装，不猜。 */
    @Test fun unknownInUseOmitsStatus() {
        assertEquals(
            "已装 · v2 · 约 7 MB",
            modelLocalMeta(true, inUse = null, installedVersion = "v2",
                sizeLabel = "约 7 MB", dateText = null, notes = emptyList()),
        )
    }

    /** 只有残留文件没装完整：明说，不报已装、也不带版本号。 */
    @Test fun incompleteInstallSaysSo() {
        assertEquals(
            "未装完整 · 约 3 MB",
            modelLocalMeta(false, inUse = null, installedVersion = "v2",
                sizeLabel = "约 3 MB", dateText = null, notes = emptyList()),
        )
    }

    @Test fun notesAppendAfterDate() {
        assertEquals(
            "已装 · 在用 · v1 · 约 7 MB · 2026-11-01 · 必须留一档，可下载别的档替换",
            modelLocalMeta(true, inUse = true, installedVersion = "v1",
                sizeLabel = "约 7 MB", dateText = "2026-11-01",
                notes = listOf("必须留一档，可下载别的档替换")),
        )
    }
}
