package com.kingzcheung.xime.association

import android.util.Log
import com.kingzcheung.xime.model.BuiltinModelCatalog
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * 智能联想增强包（[BuiltinModelCatalog.ASSOCIATION_LARGE]）：LCCC-large 统计派生的联想表，
 * 比内置表大一圈，还多一张前两词表（前两词后面常接什么）。文件在模型目录里，模型中心下载、
 * 开着智能联想时 Wi-Fi 下自动下载（model/DefaultModelInstaller.kt）。
 *
 * 整套替换、整套回退：四个文件齐全且都解析得出来才用增强包（底表和它的词尾补全标记必须配对，
 * 整词表、前两词表同批），缺一个、坏一个就整套不用，照旧用内置表，不混搭。
 */
object AssociationPack {
    private const val TAG = "AssociationPack"

    class Tables(
        val base: BaseAssociationModel,
        val nextWord: WordContinuationTable,
        val twoWords: WordContinuationTable,
    )

    /** 四个文件名，顺序与模型目录登记一致。 */
    val fileNames = listOf(
        BuiltinModelCatalog.ASSOCIATION_BASE_FILE,
        BuiltinModelCatalog.ASSOCIATION_COMPLETIONS_FILE,
        BuiltinModelCatalog.ASSOCIATION_WORDS_FILE,
        BuiltinModelCatalog.ASSOCIATION_TWO_WORDS_FILE,
    )

    /** [dir] 是模型目录（filesDir/models/association-large）；没下载或不完整时返回 null。 */
    fun load(dir: File): Tables? {
        val files = fileNames.map { File(dir, it) }
        if (files.any { !it.isFile || it.length() <= 0L }) return null
        return try {
            val completions = gzipReader(files[1]).use(BaseAssociationModel::readWordCompletions)
            val base = gzipReader(files[0]).use { BaseAssociationModel.readWithWordCompletions(it, completions) }
            val nextWord = gzipReader(files[2]).use(WordContinuationTable::read)
            val twoWords = gzipReader(files[3]).use(WordContinuationTable::read)
            Tables(base, nextWord, twoWords)
        } catch (error: Exception) {
            // 下载到一半、文件损坏、版本对不上都走这里：整套回退内置表，联想照常能用。
            Log.e(TAG, "Association pack failed to load, falling back to bundled tables", error)
            null
        }
    }

    /** 导入文字切词用的二字上文：增强包在就用它的底表，和联想用的表保持一致；不在返回 null（用内置表）。 */
    fun twoCharacterContexts(dir: File): ((String) -> Boolean)? {
        val base = File(dir, BuiltinModelCatalog.ASSOCIATION_BASE_FILE)
        if (!base.isFile || base.length() <= 0L) return null
        return try {
            gzipReader(base).use(BaseAssociationModel::readTwoCharacterContexts)
        } catch (error: Exception) {
            Log.e(TAG, "Association pack contexts failed to load", error)
            null
        }
    }

    private fun gzipReader(file: File) =
        GZIPInputStream(file.inputStream().buffered()).reader(Charsets.UTF_8)
}
