"""Tests for the catalog-mirror parser in scripts/store/sync_modelscope.py.

Run: python scripts/test_sync_modelscope.py
No network access: parsing only, against synthetic Kotlin catalog text.
"""
import importlib.util
from pathlib import Path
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
        self.assertEqual(4, len(found))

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


if __name__ == '__main__':
    unittest.main()
