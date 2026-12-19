package com.kingzcheung.xime

import android.content.SharedPreferences

/**
 * 偏好快照/还原：测真实偏好文件的用例先拍快照、清掉测、测完原样还原，
 * 不许 clear() 完就走——同进程后面的测试（和真机上的用户设置）会被连带改掉，
 * 失败看起来像别处的 bug（2026-12-19 全量跑：清偏好后当前方案变 japanese 一类）。
 */
internal class PrefsSnapshot(private val prefs: SharedPreferences) {
    private val saved: Map<String, Any?> = prefs.all.mapValues { (_, value) ->
        if (value is Set<*>) value.filterIsInstance<String>().toSet() else value
    }

    fun restore() {
        val edit = prefs.edit().clear()
        for ((key, value) in saved) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
        edit.commit()
    }
}
