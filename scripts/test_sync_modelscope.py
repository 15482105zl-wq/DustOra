"""Tests for the catalog-mirror parser in scripts/store/sync_modelscope.py.

Run: python scripts/test_sync_modelscope.py
No network access: parsing only, against synthetic Kotlin catalog text.
"""
import importlib.util
from pathlib import Path
from types import SimpleNamespace
import unittest

spec = importlib.util.spec_from_file_location(
    'sync_modelscope', Path(__file__).with_name('store') / 'sync_modelscope.py')
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

SHA_A = 'a' * 64
SHA_B = 'b' * 64
SHA_C = 'c' * 64
CONSTS = {'DownloadMirrors.CYIME_MODELSCOPE': 'https://ms.example/'}

CATALOG = '''
private const val RELEASE = "https://gh.example/models/"
val all = listOf(
    // 退役版不查，第一版只查非退役的那个
    ModelInfo("demo", "演示", "说明", ModelCategory.OTHER,
        versions = listOf(
            ModelVersion(version = "v0", size = "1 MB", retired = true,
                files = listOf(ModelFile("a.onnx", RELEASE + "a0.onnx", "%s", 1L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "a0.onnx")))),
            ModelVersion(version = "v1", size = "1 MB",
                files = listOf(ModelFile("a.onnx", RELEASE + "a1.onnx", "%s", 1L,
                    mirrors = listOf(RELEASE + "a1.onnx",
                        DownloadMirrors.CYIME_MODELSCOPE + "a1.onnx")))),
            ModelVersion(version = "v2", size = "1 MB",
                files = listOf(ModelFile("a.onnx", RELEASE + "a2.onnx", "%s", 1L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "a2.onnx")))),
        )),
    // when 分支都是第一版的 ABI 变体，全查；archiveMirrors 按版本 sha256 核
    ModelInfo("engine", "引擎", "说明", ModelCategory.OTHER,
        versions = listOf(when (NativeAbi.current) {
            NativeAbi.ARM64 -> ModelVersion(version = "e1", size = "1 MB",
                archiveUrl = RELEASE + "e-arm64.tar.bz2", sha256 = "%s",
                archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "e-arm64.tar.bz2"),
                files = listOf(ModelFile("lib.so", "", "%s", 1L)))
            else -> ModelVersion(version = "e1", size = "1 MB",
                archiveUrl = RELEASE + "e-x86.tar.bz2", sha256 = "%s",
                archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "e-x86.tar.bz2"),
                files = listOf(ModelFile("lib.so", "", "%s", 1L)))
        })),
    // 没有镜像的模型不产生条目
    ModelInfo("plain", "无镜像", "说明", ModelCategory.OTHER,
        versions = listOf(ModelVersion(version = "v1", size = "1 MB",
            files = listOf(ModelFile("p.onnx", RELEASE + "p.onnx", "%s", 1L))))),
)
''' % (SHA_A, SHA_B, SHA_C, SHA_A, SHA_B, SHA_C, SHA_A, SHA_B)


class ParseCatalogMirrorsTest(unittest.TestCase):
    def test_first_non_retired_version_only_and_when_branches(self):
        found = m.parse_catalog_mirrors(CATALOG, CONSTS)
        got = [(x['model'], x['version'], x['url'], x['sha256']) for x in found]
        self.assertEqual([
            ('demo', 'v1', 'https://gh.example/models/a1.onnx', SHA_B),
            ('demo', 'v1', 'https://ms.example/a1.onnx', SHA_B),
            # 补漏口径：非退役第二版的魔搭地址也核（退役版 v0 的不核）；
            # 第二版的 GitHub 镜像不在补漏范围，不收。
            ('demo', 'v2', 'https://ms.example/a2.onnx', SHA_C),
            ('engine', 'e1', 'https://ms.example/e-arm64.tar.bz2', SHA_A),
            ('engine', 'e1', 'https://ms.example/e-x86.tar.bz2', SHA_C),
        ], got)

    def test_unknown_expression_fails_loud(self):
        bad = CATALOG.replace('DownloadMirrors.CYIME_MODELSCOPE + "a1.onnx"',
                              'Somewhere.ELSE + "a1.onnx"')
        with self.assertRaises(ValueError):
            m.parse_catalog_mirrors(bad, CONSTS)

    def test_split_top_escaped_quote_in_description(self):
        # 描述字段里有转义引号和逗号：\" 不是字符串结束，不在引号里误切。
        parts = m._split_top(r'"demo", "他说\"你好,世界\"", "x"')
        self.assertEqual([r'"demo"', r' "他说\"你好,世界\""', ' "x"'], parts)
        # 整份目录解析也照常：描述带转义引号，镜像一条不少。
        catalog = CATALOG.replace('"说明"', r'"他说\"你好,世界\""', 1)
        found = m.parse_catalog_mirrors(catalog, CONSTS)
        self.assertEqual(5, len(found))

    def test_split_top_escaped_backslash_before_quote(self):
        # \\ 是转义反斜杠，后面的 " 才是字符串结束，逗号照常切。
        parts = m._split_top(r'"a\\", "b,c"')
        self.assertEqual([r'"a\\"', r' "b,c"'], parts)
        # 转义对原样保留不反转义，_eval_expr 拿到的还是原文。
        self.assertEqual(r'a\"b', m._eval_expr(r'"a\"b"', {}))

    def test_real_catalogs_parse(self):
        mirrors = m.catalog_mirrors()
        self.assertGreaterEqual(len(mirrors), 60)
        # CAM++ 声纹魔搭已撤：目录里不该再有它的镜像（哈希对不上，待魔搭更新再加回）
        self.assertFalse([x for x in mirrors
                          if 'speaker' in x['model'] or 'campplus' in x['url']])
        # 魔搭地址全走 models/<分类>/ 新路径，旧根路径已全 404
        ms = [x['url'] for x in mirrors if 'cyime-model/resolve/master/' in x['url']]
        self.assertTrue(ms)
        for url in ms:
            self.assertRegex(url, r'cyime-model/resolve/master/models/(sentence|speech|handwriting|ocr|translate|words)/')
        # 停用整句四版上游已删魔搭镜像：目录里不得再挂
        for gone in ('t9_ngram-v3-ls-tri-jue1105-c3', 't9_ngram-v3-ls-tri-c3',
                     't9_ngram-v4-ls-p5e-8-c3', 't9_ngram-v10d-s1'):
            self.assertFalse([x for x in mirrors if gone in x['url']], gone)

    def test_model_subpath_categories(self):
        cases = {
            't9_ngram-v10d.c3.lm': 'models/sentence/t9_ngram-v10d.c3.lm',
            'sherpa-onnx-qwen3.tar.bz2': 'models/speech/sherpa-onnx-qwen3.tar.bz2',
            'ochwpro-v1.3-ochwpro.onnx': 'models/handwriting/ochwpro-v1.3-ochwpro.onnx',
            'ocr-ppocr-v5-det-mobile.onnx': 'models/ocr/ocr-ppocr-v5-det-mobile.onnx',
            'translate-zh-en-v1.bin': 'models/translate/translate-zh-en-v1.bin',
            'cyime-words-es-v1.txt': 'models/words/cyime-words-es-v1.txt',
            'models/words/cyime-words-de-v1.txt': 'models/words/cyime-words-de-v1.txt',
        }
        for name, want in cases.items():
            self.assertEqual(want, m.model_subpath(name))
        with self.assertRaises(SystemExit):
            m.model_subpath('mystery.bin')

    def test_store_sync_disabled_and_own_plugins_not_mirrored(self):
        with self.assertRaises(SystemExit):
            m.cmd_store(None)
        # 自有插件包走本仓库 jsDelivr/raw，不算魔搭转存（check 假坏口径）
        self.assertFalse([u for u, _ in m.external_files() if '15482105zl-wq/DustOra' in u])

    def test_check_covers_the_four_modelscope_urls_it_used_to_miss(self):
        urls = {x['url'] for x in m.catalog_mirrors()}
        base = 'https://www.modelscope.cn/models/Cyletix/cyime-model/resolve/master/'
        for path in ('models/handwriting/ochwpro-v1.2-ochwpro.onnx',   # 主地址是魔搭，mirrors 只有 GitHub
                     'models/handwriting/ochwpro-v1.1-ochwpro.onnx',   # 第二版
                     'models/sentence/t9_rerank-v1.vocab',             # rerankVocab() 辅助函数里定义
                     'models/sentence/t9_rerank-r6-pro.onnx'):         # 第二版
            self.assertIn(base + path, urls)

    def test_catalog_hash_speaker_is_not_the_gloss_hash(self):
        # 声纹文件名出现在 gloss 条目后的注释里：以前取到 gloss 的哈希。
        self.assertEqual('e6af4d4c444f3dab01d991bb9b7d5af98eb979e329f6c8880a19d5553561ed25',
                         m.catalog_hash('3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx'))
        self.assertEqual('46ad175c5ea63cf1d9de5999aa615dbaf09a5689e71dc7d20c17e177fd22e761',
                         m.catalog_hash('cyime_gloss-v12.tsv'))

    def test_model_subpath_rejects_store_tree_and_traversal(self):
        for bad in ('store/index.yaml', 'models/../store/index.yaml', '../store/index.yaml',
                    'models/store/index.yaml', 'models/words/sub/x.txt', 'models/words/',
                    'models/words/..', 'words/cyime-words-de-v1.txt', 'models\\words\\x.txt',
                    '/models/words/x.txt'):
            with self.assertRaises(SystemExit, msg=bad):
                m.model_subpath(bad)

    def test_upstream_writes_need_strong_confirmation(self):
        # 没确认/确认写错：三条写上游的命令都在联网、读文件之前停下。
        for confirm in (None, 'Cyletix/cyime', 'yes'):
            args = SimpleNamespace(dry_run=False, confirm_upstream_write=confirm,
                                   files=['nope.bin=models/../store/index.yaml'],
                                   version='2.0.59', force=False)
            for cmd in (m.cmd_mirror, m.cmd_models, m.cmd_app):
                with self.assertRaises(SystemExit, msg=f'{cmd.__name__} {confirm}'):
                    cmd(args)
        # 原样写全仓库名才放行（这里只验确认闸本身，不真上传）。
        m.require_upstream_write_confirmation(
            SimpleNamespace(dry_run=False, confirm_upstream_write='Cyletix/cyime-model'))
        # --dry-run 只列文件，不用确认；upload 的最后一道闸同样拦没确认的真上传。
        m.require_upstream_write_confirmation(
            SimpleNamespace(dry_run=True, confirm_upstream_write=None))
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            staging = Path(tmp)
            (staging / 'x.bin').write_bytes(b'x')
            with self.assertRaises(SystemExit):
                m.upload(staging, 'msg', dry_run=False)
            m.upload(staging, 'msg', dry_run=True)  # dry-run 不上传、不报错


if __name__ == '__main__':
    unittest.main()
