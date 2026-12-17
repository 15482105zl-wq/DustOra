package com.kingzcheung.xime.util

import java.io.File

/**
 * 日志只留 24 小时：超过 24 小时没再写过的日志文件自动删。
 *
 * 按文件最后修改时间算（写满轮转出去的、按天滚动的、反馈录制的 .old 轮转文件都一样）；
 * 正在写的文件最后修改时间就是刚才，不会被删。调用方还要把「正打开着、但可能久没写」
 * 的文件用 [expired] 的 keep 排除，删掉打开中的文件会让后面的日志写进已删除的文件里丢掉。
 */
object LogRetention {
    const val RETENTION_MS = 24L * 60 * 60 * 1000

    /** [files] 里超过保留时长、且不在 keep 里的文件。刚好 24 小时不删，超过才删；时间在未来的不删。 */
    fun expired(files: List<File>, now: Long, keep: (File) -> Boolean = { false }): List<File> =
        files.filter { it.isFile && !keep(it) && now - it.lastModified() > RETENTION_MS }

    /** 删掉 [dir] 里符合 [include] 且已过期的文件，返回删掉的个数。 */
    fun deleteExpired(
        dir: File,
        now: Long,
        include: (File) -> Boolean,
        keep: (File) -> Boolean = { false },
    ): Int {
        val files = dir.listFiles()?.filter(include).orEmpty()
        return expired(files, now, keep).count { it.delete() }
    }
}
