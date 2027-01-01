package com.kingzcheung.xime.rime

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 2.0.69 第 2 条：回退先在暂存目录备齐再整体换入，写一半失败不破坏现有配置集合；
 * 回退失败不清失败计数；计数落盘用 commit。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeploymentFallback2069Test {
    @get:Rule val temporary = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = SettingsPreferences.getPrefsPublic(app)
    private val rime get() = File(app.filesDir, "rime")
    private val snapshot get() = File(app.filesDir, "config-fallback")

    @Before fun clean() {
        rime.deleteRecursively(); snapshot.deleteRecursively()
        prefs.edit().remove("deployment_consecutive_failures").commit()
    }

    private fun failures() = prefs.getInt("deployment_consecutive_failures", 0)

    /** 换入中途失败（目标位置被同名目录占着）：现有集合原样保留，不多不少。 */
    @Test fun restoreFailureLeavesCurrentSetIntact() {
        val rimeDir = temporary.newFolder("rime")
        val snapDir = temporary.newFolder("snapshot")
        File(rimeDir, "keep.custom.yaml").writeText("old-keep")
        val blocked = File(rimeDir, "blocked.custom.yaml").apply { mkdirs() }
        File(blocked, "inner.txt").writeText("inner")
        File(snapDir, "aaa.custom.yaml").writeText("new-a")
        File(snapDir, "blocked.custom.yaml").writeText("new-blocked")
        try {
            DeploymentFallback.restoreSnapshot(rimeDir, snapDir)
            fail("should throw")
        } catch (e: Exception) {
            // 预期失败；下面核对集合没被写一半破坏。
        }
        assertEquals("old-keep", File(rimeDir, "keep.custom.yaml").readText())
        assertFalse(File(rimeDir, "aaa.custom.yaml").exists())
        assertEquals("inner", File(blocked, "inner.txt").readText())
    }

    /** 没副本回退不成：计数不清，下一轮失败接着累计、继续尝试回退。 */
    @Test fun failedRestoreKeepsFailureCount() {
        rime.mkdirs()
        File(rime, "a.custom.yaml").writeText("broken")
        assertFalse(DeploymentFallback.recordFailure(app))
        assertEquals(1, failures())
        assertFalse(DeploymentFallback.recordFailure(app))
        assertEquals(2, failures())
        assertFalse(DeploymentFallback.recordFailure(app))
        assertEquals(3, failures())
    }

    /** 回退换入失败同样不清计数，现有配置不动。 */
    @Test fun restoreThrowingKeepsFailureCountAndConfig() {
        rime.mkdirs(); snapshot.mkdirs()
        File(rime, "keep.custom.yaml").writeText("old-keep")
        val blocked = File(rime, "blocked.custom.yaml").apply { mkdirs() }
        File(blocked, "inner.txt").writeText("inner")
        File(snapshot, "aaa.custom.yaml").writeText("new-a")
        File(snapshot, "blocked.custom.yaml").writeText("new-blocked")
        prefs.edit().putInt("deployment_consecutive_failures", 1).commit()
        assertFalse(DeploymentFallback.recordFailure(app))
        assertEquals(2, failures())
        assertEquals("old-keep", File(rime, "keep.custom.yaml").readText())
        assertFalse(File(rime, "aaa.custom.yaml").exists())
    }

    /** 回退成功才清计数。 */
    @Test fun successfulRestoreClearsFailureCount() {
        rime.mkdirs(); snapshot.mkdirs()
        File(rime, "a.custom.yaml").writeText("broken")
        File(snapshot, "a.custom.yaml").writeText("good")
        prefs.edit().putInt("deployment_consecutive_failures", 1).commit()
        assertTrue(DeploymentFallback.recordFailure(app))
        assertEquals(0, failures())
        assertEquals("good", File(rime, "a.custom.yaml").readText())
    }

    /** 计数落盘用 commit 不用 apply（进程紧接着被杀也不能丢计数）。 */
    @Test fun failureCountUsesCommitNotApply() {
        val source = File("src/main/java/com/kingzcheung/xime/rime/DeploymentFallback.kt").readText()
        assertTrue(source.contains(".commit()"))
        assertFalse(source.contains(".apply()"))
    }
}
