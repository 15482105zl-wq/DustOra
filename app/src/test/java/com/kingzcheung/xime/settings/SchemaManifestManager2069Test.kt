package com.kingzcheung.xime.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 2.0.69 第 4 条：registry 与 manifest 一律原子写（临时文件 + 原子改名，不 writeText 直写），
 * 写整段进 deploymentLock（含回滚的 save），部署编译读文件时这边不换清单。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SchemaManifestManager2069Test {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val registryFile get() = File(app.filesDir, ".registry.json")
    private val manifestFile get() = File(app.filesDir, ".manifests/builtin.json")

    @Before fun clean() {
        registryFile.delete()
        File(app.filesDir, ".manifests").deleteRecursively()
        File(app.filesDir, "market").deleteRecursively()
    }

    private fun seedBuiltin(rel: String) {
        registryFile.parentFile?.mkdirs()
        registryFile.writeText(JSONObject().put("version", 1).put("files", JSONObject().put(rel,
            JSONObject().put("claimedBy", org.json.JSONArray(listOf("builtin")))
                .put("sha256", "old").put("size", 1))).toString())
        manifestFile.parentFile?.mkdirs()
        manifestFile.writeText(JSONObject().put("schemeId", "builtin").put("files", JSONObject().put(rel,
            JSONObject().put("sha256", "old").put("size", 1))).toString())
    }

    /** 源码里不许再有 writeText 直写 registry/manifest。 */
    @Test fun noDirectWriteTextForRegistryOrManifest() {
        val source = File("src/main/java/com/kingzcheung/xime/settings/SchemaManifestManager.kt").readText()
        assertFalse(source.contains(".writeText("))
    }

    /** recordBuiltinReplacement 在 deploymentLock 被占时必须等锁；写完内容对、无临时文件残留。 */
    @Test fun builtinReplacementWaitsForDeploymentLockAndWritesAtomically() {
        seedBuiltin("a.schema.yaml")
        val dest = File(app.filesDir, "a.schema.yaml").apply { writeText("new-content") }
        val lockHeld = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            synchronized(com.kingzcheung.xime.rime.RimeConfigHelper.deploymentLock) {
                lockHeld.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
        }
        assertTrue(lockHeld.await(5, TimeUnit.SECONDS))
        val done = CountDownLatch(1)
        val worker = thread {
            SchemaManifestManager.recordBuiltinReplacement(app, "a.schema.yaml", dest)
            done.countDown()
        }
        assertFalse("deploymentLock 被占时不该写完", done.await(400, TimeUnit.MILLISECONDS))
        release.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        holder.join(5_000); worker.join(5_000)
        val hash = SchemaManifestManager.fileSha256(dest)
        assertEquals(hash, JSONObject(registryFile.readText())
            .getJSONObject("files").getJSONObject("a.schema.yaml").getString("sha256"))
        assertEquals(hash, JSONObject(manifestFile.readText())
            .getJSONObject("files").getJSONObject("a.schema.yaml").getString("sha256"))
        val leftovers = listOf(app.filesDir, File(app.filesDir, ".manifests"))
            .flatMap { dir -> dir.listFiles().orEmpty().toList() }
            .filter { it.name.contains(".tmp") }
        assertEquals(emptyList<File>(), leftovers)
    }
}
