package com.kingzcheung.xime.settings

import com.kingzcheung.xime.rime.RimeConfigHelper
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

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

    /**
     * 把已写好的临时文件原子发布成 [target]（导入单个文件用）：临时文件在锁外慢慢写，
     * 发布这一下在部署锁内原子改名，部署不会读到写一半的 custom.yaml。
     * [temp] 必须和 [target] 同目录（原子改名要求）。发布后临时文件不存在。
     */
    fun publishAtomic(temp: File, target: File) {
        try {
            locked {
                target.parentFile?.mkdirs()
                Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        } finally { temp.delete() }
    }
}
