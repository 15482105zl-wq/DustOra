package com.kingzcheung.xime.settings

import com.kingzcheung.xime.rime.RimeConfigHelper
import java.io.File

/**
 * 所有写 custom.yaml（和 default.yaml 方案列表）的地方走同一把部署锁（5.4）：
 * 读、改、写整段在锁内，先写临时文件再原子改名（[CellDictionaryStore.writeAtomic]）。
 * 部署编译读文件时这边改配置，会编出不一致的方案甚至原生崩溃，所以和部署同一把锁。
 */
internal object CustomYamlLock {
    fun <T> locked(block: () -> T): T = synchronized(RimeConfigHelper.deploymentLock, block)

    /** 锁内读-改-写一个 custom.yaml：[transform] 返回 null 表示不写。返回是否写了。 */
    fun update(file: File, transform: (String) -> String?): Boolean = locked {
        val original = if (file.isFile) file.readText(Charsets.UTF_8) else ""
        val updated = transform(original) ?: return@locked false
        if (updated == original) return@locked false
        CellDictionaryStore.writeAtomic(file, updated)
        true
    }
}
