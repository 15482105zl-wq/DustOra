package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupManagerTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    /** 恢复期间收到的 prefs 恢复调用（prefsName -> json 文本）。 */
    private val restoredPrefs = mutableMapOf<String, String>()
    private val restoredReplaceKeys = mutableMapOf<String, Boolean>()

    private fun zipOf(entries: Map<String, ByteArray>): ByteArray {
        val bos = java.io.ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun zipOfText(entries: Map<String, String>): ByteArray =
        zipOf(entries.mapValues { it.value.toByteArray() })

    private fun restore(filesDir: File, bytes: ByteArray) =
        BackupRestoreTransaction.restore(filesDir, object : BackupPreferenceStore {
            override fun validate(json: ByteArray) { BackupManager.parsePrefs(json) }
            override fun snapshot(name: String) = (restoredPrefs[name] ?: "{}").toByteArray()
            override fun restore(name: String, json: ByteArray, replace: Boolean, replaceKeyPrefs: Boolean) {
                restoredPrefs[name] = json.toString(Charsets.UTF_8)
                restoredReplaceKeys[name] = replaceKeyPrefs
            }
        }, bytes)

    // ---- rime 条目（包根，兼容旧格式） ----

    @Test
    fun `restore unpacks rime entries into rime dir`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf(
                "default.yaml" to "config:",
                "opencc/ts.txt" to "opencc data"
            )
        )

        val result = restore(filesDir, bytes)

        assertTrue(result.isSuccess)
        assertEquals("config:", File(filesDir, "rime/default.yaml").readText())
        assertEquals("opencc data", File(filesDir, "rime/opencc/ts.txt").readText())
    }

    @Test
    fun `restore overwrites existing rime files`() {
        val filesDir = tempDir.newFolder("files")
        File(filesDir, "rime").mkdirs()
        File(filesDir, "rime/default.yaml").writeText("old:")
        val bytes = zipOfText(mapOf("default.yaml" to "new:"))

        val result = restore(filesDir, bytes)

        assertTrue(result.isSuccess)
        assertEquals("new:", File(filesDir, "rime/default.yaml").readText())
    }

    /** 11-04 平板：备份之后学的词写在新的 .log 里，恢复只覆盖备份里的文件，leveldb 打开时把它重放回来。 */
    @Test
    fun `restore replaces a whole userdb dir so later logs are not replayed`() {
        val filesDir = tempDir.newFolder("files")
        val db = File(filesDir, "rime/rime_ice.userdb").apply { mkdirs() }
        File(db, "CURRENT").writeText("MANIFEST-000525\n")
        File(db, "MANIFEST-000525").writeText("after")
        File(db, "000526.log").writeText("learned after backup")
        File(db, "000509.ldb").writeText("old table")
        File(db, "LOCK").writeText("")
        val other = File(filesDir, "rime/t9_digit.userdb").apply { mkdirs() }
        File(other, "000100.log").writeText("not in backup")

        val result = restore(filesDir, zipOfText(linkedMapOf(
            "rime_ice.userdb/CURRENT" to "MANIFEST-000517\n",
            "rime_ice.userdb/MANIFEST-000517" to "before",
            "rime_ice.userdb/000518.log" to "",
            "rime_ice.userdb/000509.ldb" to "table",
        )))

        assertTrue(result.isSuccess)
        assertEquals(setOf("CURRENT", "MANIFEST-000517", "000518.log", "000509.ldb", "LOCK"), db.list()!!.toSet())
        assertEquals("table", File(db, "000509.ldb").readText())
        // 备份里没带的词库目录不动。
        assertEquals("not in backup", File(other, "000100.log").readText())
    }

    @Test
    fun `restore rejects path traversal entries`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(mapOf("../evil.txt" to "boom"))

        val result = restore(filesDir, bytes)

        assertTrue(result.isFailure)
        assertTrue(!File(filesDir.parentFile, "evil.txt").exists())
    }

    @Test
    fun `restore rejects absolute path entries`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(mapOf("/etc/evil.txt" to "boom"))

        val result = restore(filesDir, bytes)

        assertTrue(result.isFailure)
    }

    // ---- META 元数据条目 ----

    @Test
    fun `restore routes settings json to prefs restorer`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf("${BackupManager.META_PREFIX}settings.json" to """{"ascii_mode":{"t":"b","v":true}}""")
        )

        val result = restore(filesDir, bytes)

        assertTrue(result.isSuccess)
        assertEquals("kime_settings", restoredPrefs.keys.single())
        assertTrue(restoredPrefs["kime_settings"]!!.contains("ascii_mode"))
    }

    @Test
    fun `restore routes plugin config json to prefs restorer`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf(
                "${BackupManager.META_PREFIX}plugin_configs/com.example.plugin.json" to """{"url":{"t":"s","v":"secret"}}"""
            )
        )

        val result = restore(filesDir, bytes)

        assertTrue(result.isSuccess)
        assertEquals("plugin_cfg_com.example.plugin", restoredPrefs.keys.single())
    }

    @Test
    fun `restore rejects plugin config id with path separators`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf("${BackupManager.META_PREFIX}plugin_configs/../evil.json" to "{}")
        )

        val result = restore(filesDir, bytes)

        // Malformed metadata aborts the entire staged archive.
        assertTrue(result.isFailure)
        assertTrue(restoredPrefs.isEmpty())
        assertTrue(!File(filesDir, "evil.json").exists())
    }

    @Test
    fun `restore writes plugins xml and plugin packages`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf(
                "${BackupManager.META_PREFIX}plugins.xml" to "<plugins/>",
                "${BackupManager.META_PREFIX}plugins/com.example.plugin/main.lua" to "return {}",
                "${BackupManager.META_PREFIX}unknown.json" to "{}"
            )
        )

        val result = restore(filesDir, bytes)

        assertTrue(result.isSuccess)
        assertEquals("<plugins/>", File(filesDir, "plugins.xml").readText())
        assertEquals("return {}", File(filesDir, "plugins/com.example.plugin/main.lua").readText())
        // 未知元数据条目被跳过（向前兼容），且不落入 rime 目录
        assertTrue(!File(filesDir, "rime/unknown.json").exists())
    }

    @Test
    fun `restore rejects plugin package traversal`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf("${BackupManager.META_PREFIX}plugins/../evil.lua" to "boom")
        )

        val result = restore(filesDir, bytes)

        assertTrue(result.isFailure)
        assertTrue(!File(filesDir, "evil.lua").exists())
    }

    @Test
    fun `restore fails on empty archive`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(emptyMap())

        val result = restore(filesDir, bytes)

        assertTrue(result.isFailure)
    }

    @Test
    fun `late invalid path or settings never change an earlier existing file`() {
        for (tail in listOf("../escape" to "bad", BackupManager.META_PREFIX + "settings.json" to "{broken")) {
            val files = tempDir.newFolder()
            val original = File(files, "rime/default.yaml").apply { parentFile.mkdirs(); writeText("original") }
            val result = restore(files, zipOfText(linkedMapOf("default.yaml" to "replacement", tail)))
            assertTrue(result.isFailure)
            assertEquals("original", original.readText())
            assertTrue(restoredPrefs.isEmpty())
        }
    }

    @Test
    fun `failed preference commit rolls back earlier files and settings`() {
        val files = tempDir.newFolder()
        val original = File(files, "rime/default.yaml").apply { parentFile.mkdirs(); writeText("original") }
        val settings = mutableMapOf("kime_settings" to "old", "plugin_cfg_demo" to "secret")
        val store = object : BackupPreferenceStore {
            override fun validate(json: ByteArray) { BackupManager.parsePrefs(json) }
            override fun snapshot(name: String) = settings.getValue(name).toByteArray()
            override fun restore(name: String, json: ByteArray, replace: Boolean, replaceKeyPrefs: Boolean) {
                settings[name] = json.decodeToString()
                if (!replace && name == "plugin_cfg_demo") error("disk full")
            }
        }
        val result = BackupRestoreTransaction.restore(files, store, zipOfText(linkedMapOf(
            "default.yaml" to "replacement", "new.yaml" to "new",
            BackupManager.META_PREFIX + "settings.json" to "{}",
            BackupManager.META_PREFIX + "plugin_configs/demo.json" to "{}",
        )))
        assertTrue(result.isFailure)
        assertEquals("original", original.readText())
        assertTrue(!File(files, "rime/new.yaml").exists())
        assertEquals(mapOf("kime_settings" to "old", "plugin_cfg_demo" to "secret"), settings)
    }

    @Test
    fun `failed destination write rolls back preceding files`() {
        val files = tempDir.newFolder()
        val original = File(files, "rime/default.yaml").apply { parentFile.mkdirs(); writeText("original") }
        File(files, "rime/blocked").writeText("parent is a file")
        val result = restore(files, zipOfText(linkedMapOf("default.yaml" to "replacement", "blocked/child" to "new")))
        assertTrue(result.isFailure)
        assertEquals("original", original.readText())
        assertEquals("parent is a file", File(files, "rime/blocked").readText())
    }

    // ---- 本地备份（v2） ----

    private fun write(base: File, relative: String, text: String = relative) =
        File(base, relative).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test
    fun `local backup keeps settings files and leaves personal data out by default`() {
        val files = tempDir.newFolder("files")
        listOf(
            "rime/default.custom.yaml", "rime/rime_ice.custom.yaml", "rime/custom_pinyin_1.schema.yaml",
            "rime/themes/bg.png", "rime/rime_ice.schema.yaml", "rime/rime_ice.dict.yaml",
            "rime/build/rime_ice.prism.bin", "rime/installation.yaml",
            "rime/rime_ice.userdb/CURRENT", "rime/rime_ice.userdb/LOCK", "rime/rime_ice.userdb/LOG",
            "rime/t9_digit.userdb/000001.log", "rime/rime_ice.userdb.txt",
            "rime/custom_phrase.txt", "rime/cyime_pins.txt", "rime/cyime_sentence_block.txt", "rime/user_rime_ice.dict.yaml", "rime/user_cyime_cells_0123456789abcdef.dict.yaml",
            "rime/azookey/memory/memory.louds", "rime/azookey/dictionary/mm.binary",
            "custom-keyboard-layouts.json", "user_ngram_cache.json", "learning-profiles/abc.json",
            "plugins.xml", "models/x.bin", "logs/a.log",
            "handwriting_templates/latin.json", "handwriting_templates/kana_och.json",
            "handwriting_templates/kana_default_och_v2.json", "handwriting_training/samples.jsonl"
        ).forEach { write(files, it) }

        val plain = BackupManager.localBackupFiles(files, includePersonal = false).map { it.first }
        assertEquals(
            listOf(
                "${BackupManager.META_PREFIX}files/custom-keyboard-layouts.json",
                "custom_pinyin_1.schema.yaml", "default.custom.yaml", "rime_ice.custom.yaml", "themes/bg.png"
            ),
            plain
        )

        val personal = BackupManager.localBackupFiles(files, includePersonal = true).map { it.first }
        assertEquals(
            (plain + listOf(
                "${BackupManager.META_PREFIX}files/handwriting_templates/kana_och.json",
                "${BackupManager.META_PREFIX}files/handwriting_templates/latin.json",
                "${BackupManager.META_PREFIX}files/handwriting_training/samples.jsonl",
                "${BackupManager.META_PREFIX}files/learning-profiles/abc.json",
                "${BackupManager.META_PREFIX}files/user_ngram_cache.json",
                "azookey/memory/memory.louds",
                "custom_phrase.txt", "cyime_pins.txt", "cyime_sentence_block.txt", "rime_ice.userdb.txt", "rime_ice.userdb/CURRENT",
                "t9_digit.userdb/000001.log", "user_rime_ice.dict.yaml"
            )).sorted(),
            personal
        )
    }

    private fun userDb(files: File) = File(files, "rime/rime_ice.userdb").also {
        listOf("000004.log", "000003.ldb", "CURRENT", "MANIFEST-000002", "LOCK", "LOG").forEach { name ->
            write(files, "rime/rime_ice.userdb/$name")
        }
    }

    private fun contents(entries: List<Pair<String, File>>) = entries.associate { it.first to it.second.readText() }

    /** 备份拷到一半，leveldb 整理了文件：旧的删掉、新的写出来、清单换了。包里必须是整理完的那一套。 */
    @Test
    fun `a user dictionary tidied up while being copied is copied again`() {
        val files = tempDir.newFolder("files")
        val db = userDb(files)
        write(files, "rime/default.custom.yaml")
        var copies = 0
        val result = BackupManager.copyUserDbs(BackupManager.localBackupFiles(files, includePersonal = true), tempDir.newFolder("temp")) { from, to ->
            if (++copies == 2) {
                File(db, "000003.ldb").delete(); File(db, "MANIFEST-000002").delete()
                write(files, "rime/rime_ice.userdb/000005.ldb"); write(files, "rime/rime_ice.userdb/MANIFEST-000006")
                File(db, "CURRENT").writeText("MANIFEST-000006")
            }
            from.copyTo(to, overwrite = true)
        }
        assertEquals(listOf("default.custom.yaml", "rime_ice.userdb/000004.log", "rime_ice.userdb/000005.ldb",
            "rime_ice.userdb/CURRENT", "rime_ice.userdb/MANIFEST-000006"), result.map { it.first })
        assertEquals("MANIFEST-000006", contents(result)["rime_ice.userdb/CURRENT"])
    }

    @Test
    fun `typing during a backup only grows the log and does not restart the copy`() {
        val files = tempDir.newFolder("files")
        val db = userDb(files)
        var copies = 0
        val result = BackupManager.copyUserDbs(BackupManager.localBackupFiles(files, includePersonal = true), tempDir.newFolder("temp")) { from, to ->
            copies++
            File(db, "000004.log").appendText("+")
            from.copyTo(to, overwrite = true)
        }
        assertEquals(4, copies)
        assertEquals(4, result.size)
    }

    @Test
    fun `a dictionary that never settles fails the backup instead of writing a broken one`() {
        val files = tempDir.newFolder("files")
        val db = userDb(files)
        var n = 10
        val failed = runCatching {
            BackupManager.copyUserDbs(BackupManager.localBackupFiles(files, includePersonal = true), tempDir.newFolder("temp")) { from, to ->
                File(db, "0000${n++}.ldb").writeText("x")
                from.copyTo(to, overwrite = true)
            }
        }
        assertTrue(failed.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun `restore routes extra prefs and files back to their places`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(
            mapOf(
                "${BackupManager.META_PREFIX}manifest.json" to """{"format":2}""",
                "${BackupManager.META_PREFIX}settings.json" to """{"dark_mode":{"t":"b","v":true}}""",
                "${BackupManager.META_PREFIX}prefs/caption_mode.json" to """{"font":{"t":"i","v":2}}""",
                "${BackupManager.META_PREFIX}files/custom-keyboard-layouts.json" to "[]",
                "${BackupManager.META_PREFIX}files/learning-profiles/abc.json" to "{}",
                "rime.userdb/CURRENT" to "MANIFEST-1"
            )
        )

        val result = restore(filesDir, bytes)

        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        assertEquals(setOf("kime_settings", "caption_mode"), restoredPrefs.keys)
        assertEquals("[]", File(filesDir, "custom-keyboard-layouts.json").readText())
        assertEquals("{}", File(filesDir, "learning-profiles/abc.json").readText())
        assertEquals("MANIFEST-1", File(filesDir, "rime/rime.userdb/CURRENT").readText())
    }

    @Test
    fun `old backup without learning entry keeps local learning, new one restores it`() {
        val filesDir = tempDir.newFolder("files")
        write(filesDir, "user_ngram_cache.json", "local-learning")
        val oldBackup = zipOfText(mapOf(
            "${BackupManager.META_PREFIX}settings.json" to """{"dark_mode":{"t":"b","v":true}}"""))
        assertFalse(BackupManager.hasLearningEntry(oldBackup))
        assertTrue(restore(filesDir, oldBackup).isSuccess)
        assertEquals("local-learning", File(filesDir, "user_ngram_cache.json").readText())

        val newBackup = zipOfText(mapOf(
            "${BackupManager.META_PREFIX}settings.json" to """{"dark_mode":{"t":"b","v":true}}""",
            "${BackupManager.META_PREFIX}files/user_ngram_cache.json" to "restored-learning",
            "${BackupManager.META_PREFIX}files/learning-profiles/abc.json" to "{}"))
        assertTrue(BackupManager.hasLearningEntry(newBackup))
        assertTrue(restore(filesDir, newBackup).isSuccess)
        assertEquals("restored-learning", File(filesDir, "user_ngram_cache.json").readText())
    }

    @Test
    fun `clipboard card lines travel alone, the fixed records never do`() {
        val json = """{"card_max_lines":{"t":"i","v":8},"pins":{"t":"ss","v":["secret"]}}"""
        val kept = org.json.JSONObject(BackupManager.keepKeys(json, BackupManager.PARTIAL_PREFS.getValue("clipboard_board")))
        assertEquals(setOf("card_max_lines"), kept.keys().asSequence().toSet())
        assertEquals(8, kept.getJSONObject("card_max_lines").getInt("v"))
        // 卡片文字大小也跟着备份走；旧「1 行」留着，恢复后照样换成列表（12-07）。
        assertTrue("card_text_percent" in BackupManager.PARTIAL_PREFS.getValue("clipboard_board"))

        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(mapOf("${BackupManager.META_PREFIX}prefs/clipboard_board.json" to json))
        assertTrue(restore(filesDir, bytes).isSuccess)
        assertEquals(setOf("clipboard_board"), restoredPrefs.keys)
    }

    @Test
    fun `voice output way and manual combination travel, other asr keys do not`() {
        // 出字方式/手动组合在 asr_model：choice_* 与 selected_model* 带走，其余键不带。
        assertTrue(BackupManager.isVoiceChoiceKey("choice_dictation_zh"))
        assertTrue(BackupManager.isVoiceChoiceKey("choice_caption"))
        assertTrue(BackupManager.isVoiceChoiceKey("selected_model"))
        assertTrue(BackupManager.isVoiceChoiceKey("selected_model_ja"))
        assertFalse(BackupManager.isVoiceChoiceKey("device_tier"))
        assertTrue(BackupManager.isPartialPrefs(BackupManager.VOICE_PREFS_NAME))
        val json = """{"choice_dictation_zh":{"t":"s","v":"paraformer:xasr"},"selected_model_zh":{"t":"s","v":"two_pass"},"device_tier":{"t":"s","v":"high"}}"""
        val kept = org.json.JSONObject(BackupManager.partialPrefsData(BackupManager.VOICE_PREFS_NAME, json))
        assertEquals(setOf("choice_dictation_zh", "selected_model_zh"), kept.keys().asSequence().toSet())
        assertEquals("paraformer:xasr", kept.getJSONObject("choice_dictation_zh").getString("v"))
        // 「推荐」是空条目：照样认、照样恢复（恢复侧据此清本机旧手动组合）。
        assertEquals("{}", BackupManager.partialPrefsData(BackupManager.VOICE_PREFS_NAME, "{}"))
        val filesDir = tempDir.newFolder("voice-files")
        val bytes = zipOfText(mapOf(
            "${BackupManager.META_PREFIX}prefs/${BackupManager.VOICE_PREFS_NAME}.json" to json))
        assertTrue(restore(filesDir, bytes).isSuccess)
        assertEquals(setOf(BackupManager.VOICE_PREFS_NAME), restoredPrefs.keys)
    }

    @Test
    fun `restore ignores unknown prefs and rejects unknown files entries`() {
        val filesDir = tempDir.newFolder("files")
        val unknownPrefs = zipOfText(
            mapOf("${BackupManager.META_PREFIX}prefs/windows_device_pairing.json" to """{"k":{"t":"s","v":"x"}}""")
        )
        assertTrue(restore(filesDir, unknownPrefs).isSuccess)
        assertTrue(restoredPrefs.isEmpty())

        val unknownFile = zipOfText(mapOf("${BackupManager.META_PREFIX}files/plugins.xml" to "<x/>"))
        assertTrue(restore(filesDir, unknownFile).isFailure)
        assertTrue(!File(filesDir, "plugins.xml").exists())
    }

    @Test
    fun `device state keys are stripped and only cyime archives are accepted`() {
        val stripped = org.json.JSONObject(
            BackupManager.stripDeviceState("""{"deployment_done":{"t":"b","v":true},"device_initial_cores":{"t":"i","v":8},"dark_mode":{"t":"b","v":true}}""")
        )
        assertEquals(setOf("dark_mode"), stripped.keys().asSequence().toSet())

        assertTrue(BackupManager.isCyimeBackup(zipOfText(mapOf("${BackupManager.META_PREFIX}settings.json" to "{}"))))
        assertTrue(!BackupManager.isCyimeBackup(zipOfText(mapOf("default.yaml" to "config:"))))
        assertTrue(!BackupManager.isCyimeBackup("not a zip".toByteArray()))
    }

    @Test
    fun `bottom calibration stays on the device it was measured on`() {
        val stripped = org.json.JSONObject(BackupManager.stripDeviceState("""{
            "keyboard_bottom_padding_dp":{"t":"i","v":4},
            "keyboard_bottom_padding_dp@landscape":{"t":"i","v":11},
            "keyboard_bottom_edge_lowering_dp@portrait":{"t":"i","v":3},
            "keyboard_bottom_lowering_dp":{"t":"i","v":2},
            "keyboard_bottom_lowering_limit_dp":{"t":"i","v":0},
            "keyboard_bottom_diagnostic":{"t":"s","v":"x"},
            "keyboard_bottom_position":{"t":"s","v":"FLUSH"},
            "edge_to_edge_keyboard":{"t":"b","v":false},
            "keyboard_bottom_row":{"t":"b","v":true},
            "keyboard_height_dp_landscape":{"t":"i","v":376}
        }"""))
        assertEquals(setOf("keyboard_bottom_row", "keyboard_height_dp_landscape"), stripped.keys().asSequence().toSet())
    }

    @Test
    fun `local backup always carries imported dictionaries but not built-in ones`() {
        val files = tempDir.newFolder("files")
        val cells = File(files, BackupManager.CELLS_DIR).apply { mkdirs() }
        listOf("state.json", "cell_local_abc.dict.yaml", "cell_local_abc.en.txt", "cell_sogou_1.dict.yaml",
            "word-updates-3.json", "cell_builtin_arknights.dict.yaml", "cell_builtin_arknights.en.txt", ".cell-1.tmp")
            .forEach { File(cells, it).writeText(it) }

        val plain = BackupManager.localBackupFiles(files, includePersonal = false).map { it.first }
        assertEquals(
            listOf("cell_local_abc.dict.yaml", "cell_local_abc.en.txt", "cell_sogou_1.dict.yaml", "state.json",
                "word-updates-3.json").map { "${BackupManager.META_PREFIX}cells/$it" },
            plain
        )
    }

    @Test
    fun `restore puts imported dictionaries back`() {
        val filesDir = tempDir.newFolder("files")
        val result = restore(filesDir, zipOfText(mapOf(
            "${BackupManager.META_PREFIX}settings.json" to "{}",
            "${BackupManager.META_PREFIX}cells/state.json" to "{\"installed\":[]}",
            "${BackupManager.META_PREFIX}cells/cell_local_abc.dict.yaml" to "words",
        )))
        assertTrue(result.isSuccess)
        assertEquals("{\"installed\":[]}", File(filesDir, "cell-dictionaries/state.json").readText())
        assertEquals("words", File(filesDir, "cell-dictionaries/cell_local_abc.dict.yaml").readText())
    }

    @Test
    fun `restore rejects unknown files in the dictionary folder`() {
        val filesDir = tempDir.newFolder("files")
        val result = restore(filesDir, zipOfText(mapOf(
            "${BackupManager.META_PREFIX}settings.json" to "{}",
            "${BackupManager.META_PREFIX}cells/../plugins.xml" to "x",
        )))
        assertTrue(result.isFailure)
        assertTrue(!File(filesDir, "plugins.xml").exists())
    }

    // ---- 剪贴板（用户 11-11 转述：备份不包括剪贴板） ----

    private fun clip(id: Long, pinned: Boolean = false, sensitive: Boolean = false) =
        com.kingzcheung.xime.clipboard.ClipboardItem(id, "记录$id", timestamp = id, isPinned = pinned, sensitive = sensitive)

    @Test
    fun `clipboard backup keeps fixed and grouped records, history only when asked, never passwords`() {
        val items = listOf(clip(1, pinned = true), clip(2), clip(3), clip(4, sensitive = true),
            clip(5, pinned = true, sensitive = true))
        val inGroup: (com.kingzcheung.xime.clipboard.ClipboardItem) -> Boolean = { it.id == 3L || it.id == 4L }
        assertEquals(listOf(1L, 3L), BackupManager.clipboardBackupItems(items, includeHistory = false, inGroup).map { it.id })
        assertEquals(listOf(1L, 3L, 2L), BackupManager.clipboardBackupItems(items, includeHistory = true, inGroup).map { it.id })
    }

    @Test
    fun `clipboard entry is read back and skipped by the file restore`() {
        val json = """{"app":"CyIME","items":[{"text":"固定的","pinned":true}]}"""
        val bytes = zipOfText(linkedMapOf(BackupManager.META_PREFIX + "settings.json" to "{}",
            BackupManager.CLIPBOARD_ENTRY to json))
        assertEquals(json, BackupManager.clipboardEntry(bytes))
        val filesDir = tempDir.newFolder("files-clipboard")
        assertTrue(restore(filesDir, bytes).isSuccess)
        assertTrue(File(filesDir, "rime").listFiles().isNullOrEmpty())
        // An old backup has none.
        assertEquals(null, BackupManager.clipboardEntry(zipOfText(mapOf(BackupManager.META_PREFIX + "settings.json" to "{}"))))
    }

    @Test
    fun `typing stats entry is read back and skipped by the file restore`() {
        val stats = "v=1\ntotal=1000,0,0\nid=abc\n"
        val bytes = zipOfText(linkedMapOf(BackupManager.META_PREFIX + "settings.json" to "{}",
            BackupManager.TYPING_STATS_ENTRY to stats))
        assertEquals(stats, BackupManager.typingStatsEntry(bytes))
        // 文件恢复不认它也不报错（旧版恢复新备份同样跳过）；统计由 importBackup 合并进内存里的那份。
        val filesDir = tempDir.newFolder("files-typing-stats")
        assertTrue(restore(filesDir, bytes).isSuccess)
        assertTrue(!File(filesDir, "typing_stats.txt").exists())
        assertTrue(File(filesDir, "rime").listFiles().isNullOrEmpty())
        // 旧备份没有这一项。
        assertEquals(null, BackupManager.typingStatsEntry(zipOfText(mapOf(BackupManager.META_PREFIX + "settings.json" to "{}"))))
        // 以后的版本用新前缀写的也认。
        assertEquals(stats, BackupManager.typingStatsEntry(zipOfText(linkedMapOf(
            NewerBackupNames.META_PREFIX + "settings.json" to "{}", NewerBackupNames.META_PREFIX + "typing_stats.txt" to stats))))
    }

    // ---- 以后的版本做的备份（换了前缀和几个名字，见 NewerBackupNames） ----

    private val newer = NewerBackupNames.META_PREFIX

    @Test
    fun `the newer names are exactly the ones the newer version writes`() {
        // 照新版本实际写的名字一个字一个字地写在这里：常量写错了，下面那些测试照样过，只有这一项会报。
        assertEquals("_cyime_backup/", NewerBackupNames.META_PREFIX)
        assertEquals("cyime.custom.yaml", NewerBackupNames.KEYBOARD_CUSTOM_FILE)
        assertEquals("store_index", NewerBackupNames.STORE_INDEX_KEY)
        assertEquals("__cyime_english", NewerBackupNames.ENGLISH_MODE_ID)
    }

    @Test
    fun `a backup made by a newer version is recognised and its clipboard records are read`() {
        val json = """{"app":"CyIME","items":[{"text":"固定的","pinned":true}]}"""
        val bytes = zipOfText(linkedMapOf(newer + "settings.json" to "{}", newer + "clipboard.json" to json))
        assertTrue(BackupManager.isCyimeBackup(bytes))
        assertEquals(json, BackupManager.clipboardEntry(bytes))
    }

    @Test
    fun `restoring a newer backup puts everything where this version keeps it`() {
        val filesDir = tempDir.newFolder("files")
        val bytes = zipOfText(linkedMapOf(
            newer + "manifest.json" to """{"format":2}""",
            newer + "settings.json" to """{"input_mode_order":{"t":"s","v":"rime_ice\n${NewerBackupNames.ENGLISH_MODE_ID}"}}""",
            newer + "prefs/caption_mode.json" to """{"font":{"t":"i","v":2}}""",
            newer + "files/custom-keyboard-layouts.json" to "[]",
            newer + "cells/state.json" to """{"installed":[]}""",
            NewerBackupNames.KEYBOARD_CUSTOM_FILE to "patch: {}",
            "rime_ice.custom.yaml" to "patch: {a: 1}",
        ))

        val result = restore(filesDir, bytes)

        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        assertEquals(setOf("kime_settings", "caption_mode"), restoredPrefs.keys)
        assertEquals("rime_ice\n${InputModes.ENGLISH}",
            org.json.JSONObject(restoredPrefs.getValue("kime_settings")).getJSONObject("input_mode_order").getString("v"))
        assertEquals("[]", File(filesDir, "custom-keyboard-layouts.json").readText())
        assertEquals("""{"installed":[]}""", File(filesDir, "${BackupManager.CELLS_DIR}/state.json").readText())
        assertEquals("patch: {}", File(filesDir, "rime/${KeysConfigHelper.XIME_CUSTOM_CONFIG_FILE}").readText())
        assertEquals("patch: {a: 1}", File(filesDir, "rime/rime_ice.custom.yaml").readText())
        assertTrue(!File(filesDir, "rime/${NewerBackupNames.KEYBOARD_CUSTOM_FILE}").exists())
        assertTrue(!File(filesDir, "rime/$newer").exists())
    }

    @Test
    fun `when a backup has both keyboard config names this version's own file wins in either order`() {
        val mine = KeysConfigHelper.XIME_CUSTOM_CONFIG_FILE
        val theirs = NewerBackupNames.KEYBOARD_CUSTOM_FILE
        for ((i, order) in listOf(listOf(mine, theirs), listOf(theirs, mine)).withIndex()) {
            val filesDir = tempDir.newFolder("files-$i")
            val entries = linkedMapOf(BackupManager.META_PREFIX + "settings.json" to "{}")
            order.forEach { entries[it] = if (it == mine) "mine" else "newer" }
            val result = restore(filesDir, zipOfText(entries))
            assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
            assertEquals("mine", File(filesDir, "rime/$mine").readText())
            assertTrue(!File(filesDir, "rime/$theirs").exists())
        }
    }

    @Test
    fun `the same entry under both prefixes is refused and nothing is written`() {
        val filesDir = tempDir.newFolder("files")
        val files = zipOfText(linkedMapOf(
            BackupManager.META_PREFIX + "files/custom-keyboard-layouts.json" to "[1]",
            newer + "files/custom-keyboard-layouts.json" to "[2]",
        ))
        assertTrue(restore(filesDir, files).isFailure)
        assertTrue(!File(filesDir, "custom-keyboard-layouts.json").exists())
        val settings = zipOfText(linkedMapOf(BackupManager.META_PREFIX + "settings.json" to "{}", newer + "settings.json" to "{}"))
        assertTrue(restore(filesDir, settings).isFailure)
        assertTrue(restoredPrefs.isEmpty())
    }

    @Test
    fun `a newer english mode id in setting values becomes this version's, keys and other values stay`() {
        val id = NewerBackupNames.ENGLISH_MODE_ID
        val json = """{"input_mode_order":{"t":"s","v":"rime_ice\n$id\njapanese"},""" +
            """"modes":{"t":"ss","v":["$id","x$id","${id}_2"]},"$id":{"t":"s","v":"x"},"dark_mode":{"t":"b","v":true}}"""
        val out = org.json.JSONObject(NewerBackupNames.incomingSettings(json.toByteArray()).toString(Charsets.UTF_8))
        assertEquals("rime_ice\n${InputModes.ENGLISH}\njapanese", out.getJSONObject("input_mode_order").getString("v"))
        val modes = out.getJSONObject("modes").getJSONArray("v")
        assertEquals(setOf(InputModes.ENGLISH, "x$id", "${id}_2"), (0 until modes.length()).map { modes.getString(it) }.toSet())
        assertEquals("x", out.getJSONObject(id).getString("v"))
        assertEquals(true, out.getJSONObject("dark_mode").getBoolean("v"))
        // Nothing to change: the very same bytes come back.
        val plain = """{"dark_mode":{"t":"b","v":true}}""".toByteArray()
        assertTrue(NewerBackupNames.incomingSettings(plain) === plain)
    }

    @Test
    fun `a keyboard config that names the store index only the newer way still gives its mirrors`() {
        val yaml = com.charleskorn.kaml.Yaml(configuration = com.charleskorn.kaml.YamlConfiguration(strictMode = false))
        fun mirrors(text: String) = yaml.decodeFromString(XimeConfig.serializer(), text).storeIndex?.baseUrls
        val newerKey = NewerBackupNames.STORE_INDEX_KEY
        assertEquals(listOf("https://a/"), mirrors("$newerKey:\n  base_urls: [\"https://a/\"]\n"))
        // Both written: this version's key wins.
        assertEquals(listOf("https://b/"), mirrors("xime_index:\n  base_urls: [\"https://b/\"]\n$newerKey:\n  base_urls: [\"https://a/\"]\n"))
        assertEquals(null, mirrors("unrelated: 1\n"))
    }

    @Test
    fun `manifest keySettingsSnapshot triggers replaceKeyPrefs only for main settings and legacy zip keeps merge`() {
        val canonicalSettings = """{
            "qwerty_symbols_zh_up.q":{"t":"s","v":"★"},
            "qwerty_symbol_versions_legacy_saved":{"t":"b","v":true},
            "qwerty_symbol_fixed_preset_adopted":{"t":"b","v":true},
            "qwerty_symbol_variants_adopted":{"t":"b","v":true}
        }""".trimIndent()
        val filesNew = tempDir.newFolder("files-new-snap")
        val newZip = zipOfText(linkedMapOf(
            BackupManager.META_PREFIX + "manifest.json" to """{"format":2,"keySettingsSnapshot":1}""",
            BackupManager.META_PREFIX + "settings.json" to canonicalSettings,
            BackupManager.META_PREFIX + "prefs/caption_mode.json" to """{"font":{"t":"i","v":2}}""",
        ))
        assertTrue(restore(filesNew, newZip).isSuccess)
        assertEquals(true, restoredReplaceKeys["kime_settings"])
        assertEquals(false, restoredReplaceKeys["caption_mode"])

        restoredPrefs.clear()
        restoredReplaceKeys.clear()
        val filesOld = tempDir.newFolder("files-old-merge")
        val oldZip = zipOfText(linkedMapOf(
            BackupManager.META_PREFIX + "manifest.json" to """{"format":2}""",
            BackupManager.META_PREFIX + "settings.json" to """{"qwerty_symbols_zh_up.q":{"t":"s","v":"★"}}""",
        ))
        assertTrue(restore(filesOld, oldZip).isSuccess)
        assertEquals(false, restoredReplaceKeys["kime_settings"])
    }

    @Test
    fun `corrupt layout json or snapshot without migration state aborts before overwriting files`() {
        val filesDir = tempDir.newFolder("files-corrupt-layout")
        val original = File(filesDir, "rime/default.yaml").apply { parentFile.mkdirs(); writeText("original") }
        val corruptLayoutZip = zipOfText(linkedMapOf(
            "default.yaml" to "replacement",
            BackupManager.META_PREFIX + "files/custom-keyboard-layouts.json" to """[{"id":"bad","name":"","rows":"a"}]""",
        ))
        assertTrue(restore(filesDir, corruptLayoutZip).isFailure)
        assertEquals("original", original.readText())

        val corruptDoublePinyinZip = zipOfText(linkedMapOf(
            "default.yaml" to "replacement",
            BackupManager.META_PREFIX + "files/${DoublePinyinSchemes.FILE}" to """[{"id":"bad","name":"坏","initials":{},"finals":{},"zero":{}}]""",
        ))
        assertTrue(restore(filesDir, corruptDoublePinyinZip).isFailure)
        assertEquals("original", original.readText())

        val nonCanonicalSnapshotZip = zipOfText(linkedMapOf(
            "default.yaml" to "replacement",
            BackupManager.META_PREFIX + "manifest.json" to """{"format":2,"keySettingsSnapshot":1}""",
            BackupManager.META_PREFIX + "settings.json" to """{"qwerty_symbols_zh_up.q":{"t":"s","v":"★"}}""",
        ))
        assertTrue(restore(filesDir, nonCanonicalSnapshotZip).isFailure)
        assertEquals("original", original.readText())
        assertTrue(restoredPrefs.isEmpty())
    }

    // ---- 常用语恢复的空保护（备份空、本机已有时不覆盖） ----

    private fun phrasesPrefJson(phrases: String?, migrated: Boolean = true): ByteArray {
        val root = org.json.JSONObject()
        if (phrases != null) root.put("phrases", org.json.JSONObject().put("t", "s").put("v", phrases))
        root.put("migrated_from_clipboard_groups", org.json.JSONObject().put("t", "b").put("v", migrated))
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    private fun encodedPhrase(id: String, text: String) =
        com.kingzcheung.xime.clipboard.CommonPhraseCodec.encode(
            listOf(com.kingzcheung.xime.clipboard.CommonPhrase(id, text)))

    @Test
    fun `empty common phrases in backup keep the local ones, other keys still restore`() {
        val local = encodedPhrase("p1", "马上接人")
        for (empty in listOf("", "broken line", null)) {
            val data = BackupManager.commonPhrasesRestoreData(phrasesPrefJson(empty), local)
            val values = BackupManager.parsePrefs(data)
            // phrases 键被摘掉：合并写不会碰本机那份；迁移标记照旧恢复。
            assertTrue("empty=$empty", "phrases" !in values)
            assertEquals(true, values["migrated_from_clipboard_groups"])
        }
    }

    @Test
    fun `non-empty common phrases in backup restore as before`() {
        val local = encodedPhrase("p1", "马上接人")
        val incoming = phrasesPrefJson(encodedPhrase("p2", "接人了"))
        assertTrue(BackupManager.commonPhrasesRestoreData(incoming, local) === incoming)
        // 本机本来就没有：备份是空的也照旧写，不做保护。
        val emptyIncoming = phrasesPrefJson("")
        assertTrue(BackupManager.commonPhrasesRestoreData(emptyIncoming, null) === emptyIncoming)
        assertTrue(BackupManager.commonPhrasesRestoreData(emptyIncoming, "") === emptyIncoming)
    }

    @Test
    fun `old backup without a common phrases entry never touches local phrases`() {
        val filesDir = tempDir.newFolder("files-no-common-phrases")
        val bytes = zipOfText(mapOf("${BackupManager.META_PREFIX}settings.json" to "{}"))
        assertTrue(restore(filesDir, bytes).isSuccess)
        // 事务没有 common_phrases 条目就不调它的恢复，本机常用语原样不动。
        assertTrue("common_phrases" !in restoredPrefs)
    }

    @Test
    fun `json key backup and portable backup selected in zip restore report clear guidance`() {
        val keyJson = """{"format":"cyime-key-settings","version":1,"layouts":{},"settings":{}}""".toByteArray(Charsets.UTF_8)
        assertTrue(BackupManager.isKeySettingsBackupJson(keyJson))
        assertTrue(!BackupManager.isPortableBackupJson(keyJson))
        assertTrue(BackupManager.unrecognizedBackupMessage(keyJson).contains("自定义按键备份"))

        val portableJson = """{"schema":1,"phrases":[]}""".toByteArray(Charsets.UTF_8)
        assertTrue(BackupManager.isPortableBackupJson(portableJson))
        assertTrue(!BackupManager.isKeySettingsBackupJson(portableJson))
        assertTrue(BackupManager.unrecognizedBackupMessage(portableJson).contains("跨端备份"))

        val randomBytes = "plain text".toByteArray(Charsets.UTF_8)
        assertEquals("所选文件不是 DustOra 备份", BackupManager.unrecognizedBackupMessage(randomBytes))
    }

    // ---- 导出最后拷贝不毁旧备份（openOutputStream "wt" 一打开就截断） ----

    /** 模拟所选文件：openOutput 一打开就截断，写到 [failAfter] 字节后抛错（-1 不失败）。 */
    private class FakeDocument(initial: ByteArray, var failAfter: Int = -1) {
        var content: ByteArray = initial
        fun openOutput(): java.io.OutputStream {
            content = ByteArray(0) // "wt" 截断
            return object : java.io.ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (failAfter >= 0 && size() + len > failAfter) {
                        super.write(b, off, (failAfter - size()).coerceAtLeast(0))
                        content = toByteArray()
                        throw java.io.IOException("存储已满")
                    }
                    super.write(b, off, len)
                }
                override fun close() { content = toByteArray(); super.close() }
            }
        }
        fun openInput(): java.io.InputStream = content.inputStream()
    }

    @Test
    fun `export copy failure restores the previous backup`() {
        val dir = tempDir.newFolder("export-restore")
        val source = File(dir, "new.zip").apply { writeBytes(ByteArray(1000) { 7 }) }
        val snapshot = File(dir, "old.bak").apply { writeBytes("旧备份".toByteArray()) }
        val doc = FakeDocument("旧备份".toByteArray(), failAfter = 10)
        val error = org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            BackupManager.replaceExportedFile(source, snapshot, doc::openOutput, doc::openInput, File(dir, "exports"))
        }
        // 截断后写一半失败：旧内容写回去了，报错明说。
        assertEquals("旧备份", doc.content.toString(Charsets.UTF_8))
        assertTrue(error.message!!.contains("已恢复为导出前的内容"))
    }

    @Test
    fun `export success replaces and verifies content`() {
        val dir = tempDir.newFolder("export-ok")
        val source = File(dir, "new.zip").apply { writeBytes(ByteArray(1000) { 7 }) }
        val snapshot = File(dir, "old.bak").apply { writeBytes("旧备份".toByteArray()) }
        val doc = FakeDocument("旧备份".toByteArray())
        BackupManager.replaceExportedFile(source, snapshot, doc::openOutput, doc::openInput, File(dir, "exports"))
        assertTrue(doc.content.contentEquals(source.readBytes()))
    }

    @Test
    fun `export restore failure keeps old content in the app and says so`() {
        val dir = tempDir.newFolder("export-restore-fails")
        val source = File(dir, "new.zip").apply { writeBytes(ByteArray(1000) { 7 }) }
        val snapshot = File(dir, "old.bak").apply { writeBytes("旧备份".toByteArray()) }
        val doc = FakeDocument("旧备份".toByteArray(), failAfter = 0) // 新的、旧的都写不进去
        val keepDir = File(dir, "exports")
        val error = org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            BackupManager.replaceExportedFile(source, snapshot, doc::openOutput, doc::openInput, keepDir)
        }
        assertTrue(error.message!!.contains("恢复成导出前的内容也失败"))
        val kept = keepDir.listFiles().orEmpty().single()
        assertEquals("旧备份", kept.readText())
        assertTrue(error.message!!.contains(kept.name))
    }

    @Test
    fun `residual export snapshots are listed and local replace keeps old file on failure`() {
        val dir = tempDir.newFolder("export-residual")
        val keep = File(dir, "exports").apply { mkdirs() }
        File(keep, BackupManager.RESIDUAL_PREFIX + "1.bak").writeText("旧")
        File(keep, BackupManager.KEPT_PREFIX + "1.bak").writeText("旧")
        File(keep, "无关文件.bak").writeText("旧")
        // 两种留底都要在清单里看得见、删得掉（恢复失败另存的以前不在清单里）。
        assertEquals(
            setOf(BackupManager.RESIDUAL_PREFIX + "1.bak", BackupManager.KEPT_PREFIX + "1.bak"),
            BackupManager.residualSnapshotsIn(keep).map { it.name }.toSet())
        assertTrue(BackupManager.residualSnapshotsIn(File(dir, "missing")).isEmpty())

        // 本机安全替换：成功换新，来源读不了时旧文件原样不动、不留临时文件。
        val dest = File(dir, "dest.txt").apply { writeText("旧内容") }
        BackupManager.writeLocalBytesSafely(dest, "新内容".toByteArray())
        assertEquals("新内容", dest.readText())
        org.junit.Assert.assertThrows(Exception::class.java) {
            BackupManager.copyLocalFileSafely(File(dir, "no-such-source"), dest)
        }
        assertEquals("新内容", dest.readText())
        assertTrue(dir.listFiles().orEmpty().none { ".tmp-" in it.name })
    }

    @Test
    fun `export settled callback fires on success and on restore`() {
        val dir = tempDir.newFolder("export-settled")
        val source = File(dir, "new.zip").apply { writeBytes(ByteArray(100) { 7 }) }
        val snapshot = File(dir, "old.bak").apply { writeBytes("旧备份".toByteArray()) }
        var settled = 0
        val ok = FakeDocument("旧备份".toByteArray())
        BackupManager.replaceExportedFile(source, snapshot, ok::openOutput, ok::openInput,
            File(dir, "exports"), onSettled = { settled++ })
        assertEquals(1, settled)
        val failing = FakeDocument("旧备份".toByteArray(), failAfter = 10)
        org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            BackupManager.replaceExportedFile(source, snapshot, failing::openOutput, failing::openInput,
                File(dir, "exports"), onSettled = { settled++ })
        }
        // 恢复成功也算落定，留底可以删；进程被杀没走到这里的留底下次启动提示。
        assertEquals(2, settled)
    }
    @Test
    fun `same target keeps only the newest residual and kept file`() {
        val dir = tempDir.newFolder("export-same-target")
        val keep = File(dir, "exports").apply { mkdirs() }
        val keyA = BackupManager.exportTargetKey("content://downloads/字幕.txt")
        val keyB = BackupManager.exportTargetKey("content://downloads/别的.txt")
        assertTrue(keyA != keyB)
        assertEquals(keyA, BackupManager.exportTargetKey("content://downloads/字幕.txt"))
        // 同目标旧留底两份、别的目标一份、没嵌目标键的旧版一份。
        val old1 = File(keep, BackupManager.residualSnapshotName(keyA, 1)).apply { writeText("旧1") }
        val old2 = File(keep, BackupManager.residualSnapshotName(keyA, 2)).apply { writeText("旧2") }
        val other = File(keep, BackupManager.residualSnapshotName(keyB, 1)).apply { writeText("别的") }
        val legacy = File(keep, BackupManager.RESIDUAL_PREFIX + "123.bak").apply { writeText("旧版") }
        val newest = File(keep, BackupManager.residualSnapshotName(keyA, 3)).apply { writeText("新") }
        // 先有新再删旧：只删同目标同类的旧份，别的目标和旧版文件不动。
        BackupManager.pruneStaleSameTarget(keep, BackupManager.RESIDUAL_PREFIX, keyA, keepName = newest.name)
        assertFalse(old1.exists()); assertFalse(old2.exists())
        assertTrue(newest.exists()); assertTrue(other.exists()); assertTrue(legacy.exists())
        // 残留清单仍认得新命名。
        assertEquals(setOf(newest.name, other.name, legacy.name),
            BackupManager.residualSnapshotsIn(keep).map { it.name }.toSet())
    }

    @Test
    fun `repeated restore failure keeps only the newest kept file per target`() {
        val dir = tempDir.newFolder("export-kept-prune")
        val keepDir = File(dir, "exports").apply { mkdirs() }
        val key = BackupManager.exportTargetKey("content://downloads/字幕.txt")
        // 上一轮失败保留的旧文件。
        val previousKept = File(keepDir, BackupManager.keptExportName(key, 1)).apply { writeText("更旧") }
        val source = File(dir, "new.txt").apply { writeBytes(ByteArray(100) { 7 }) }
        val snapshot = File(dir, "old.bak").apply { writeText("旧内容") }
        val doc = FakeDocument("旧内容".toByteArray(), failAfter = 0)
        org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            BackupManager.replaceExportedFile(source, snapshot, doc::openOutput, doc::openInput,
                keepDir, targetKey = key)
        }
        // 新保留文件落盘后，同一目标的旧保留文件被删，只留最新一份。
        assertFalse(previousKept.exists())
        val kept = BackupManager.residualSnapshotsIn(keepDir).single()
        assertEquals("旧内容", kept.readText())
        assertTrue(kept.name.startsWith(BackupManager.KEPT_PREFIX + key + "-"))
    }

    @Test
    fun `failed kept copy deletes the partial file`() {
        val dir = tempDir.newFolder("export-kept-partial")
        val snapshot = File(dir, "old.bak").apply { writeText("旧内容") }
        val kept = File(dir, BackupManager.keptExportName("tkey", 1))
        // 拷贝写到一半失败（存储满）：半截保留文件必须删掉，持续失败不积压。
        val ok = BackupManager.copyKeptExport(snapshot, kept) { _, to ->
            to.writeText("旧"); throw java.io.IOException("存储满")
        }
        assertFalse(ok)
        assertFalse(kept.exists())
        // 拷贝成功时保留文件完整留下。
        assertTrue(BackupManager.copyKeptExport(snapshot, kept))
        assertEquals("旧内容", kept.readText())
    }

}
