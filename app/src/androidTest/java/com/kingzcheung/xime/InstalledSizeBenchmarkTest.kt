package com.kingzcheung.xime

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * C12 dex 压缩 A/B 的安装占用读数（手动基准）：benchmark.yml 装好某一版后跑这一项，
 * 把系统统计的 app/data/cache 字节写到 externalFiles/installed-size.json。
 */
@RunWith(AndroidJUnit4::class)
class InstalledSizeBenchmarkTest {
    @Test fun writeInstalledSize() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val statsManager = context.getSystemService(StorageStatsManager::class.java)
        val stats = statsManager.queryStatsForPackage(
            StorageManager.UUID_DEFAULT, context.packageName, Process.myUserHandle(),
        )
        val apk = File(context.applicationInfo.sourceDir)
        val result = JSONObject()
            .put("package", context.packageName)
            .put("version_name", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("apk_path", apk.absolutePath)
            .put("apk_bytes", apk.length())
            .put("app_bytes", stats.appBytes)
            .put("data_bytes", stats.dataBytes)
            .put("cache_bytes", stats.cacheBytes)
            .put("total_bytes", stats.appBytes + stats.dataBytes + stats.cacheBytes)
        val out = File(context.getExternalFilesDir(null), "installed-size.json")
        out.writeText(result.toString(2))
        Log.i("DustOraBenchmark", result.toString())
        assertTrue("APK 大小读不到", apk.length() > 0)
        assertTrue("系统安装占用读不到", stats.appBytes > 0)
    }
}
