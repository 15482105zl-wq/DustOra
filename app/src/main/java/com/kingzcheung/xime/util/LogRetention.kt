package com.kingzcheung.xime.util

import java.io.File

/**
 * 日志保留期限：普通日志只留 24 小时，崩溃日志和没提交的反馈片段留 7 天。
 *
 * 按文件最后修改时间算（写满轮转出去的、按天滚动的、反馈录制的 .old 轮转文件都一样）；
 * 正在写的文件最后修改时间就是刚才，不会被删。调用方还要把「正打开着、但可能久没写」
 * 的文件用 [expired] 的 keep 排除，删掉打开中的文件会让后面的日志写进已删除的文件里丢掉。
 * 崩溃日志靠单独标记认（FileLogger 的 crash- 标记文件、反馈段的崩溃模式），
 * 清理时给它们传 [CRASH_RETENTION_MS]，其余传默认的 [RETENTION_MS]。
 */
object LogRetention {
    const val RETENTION_MS = 24L * 60 * 60 * 1000
    /** 崩溃日志、没提交的反馈片段：留 7 天，给用户留出发现问题再来反馈的时间。 */
    const val CRASH_RETENTION_MS = 7L * 24 * 60 * 60 * 1000

    /** [files] 里超过保留时长、且不在 keep 里的文件。刚好到期限不删，超过才删；时间在未来的不删。 */
    fun expired(
        files: List<File>,
        now: Long,
        keep: (File) -> Boolean = { false },
        retentionMs: Long = RETENTION_MS,
    ): List<File> =
        files.filter { it.isFile && !keep(it) && now - it.lastModified() > retentionMs }

    /** 删掉 [dir] 里符合 [include] 且已过期的文件，返回删掉的个数。 */
    fun deleteExpired(
        dir: File,
        now: Long,
        include: (File) -> Boolean,
        keep: (File) -> Boolean = { false },
        retentionMs: Long = RETENTION_MS,
    ): Int {
        val files = dir.listFiles()?.filter(include).orEmpty()
        return expired(files, now, keep, retentionMs).count { it.delete() }
    }
}
