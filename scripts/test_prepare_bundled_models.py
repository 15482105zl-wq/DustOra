"""Tests for scripts/prepare-bundled-models.py mirror fallback.

Run: python3 scripts/test_prepare_bundled_models.py
No network access: urlopen is stubbed; catalog parsing reads the real catalogs.
"""
import hashlib
import importlib.util
import io
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

spec = importlib.util.spec_from_file_location(
    'prepare_bundled_models', Path(__file__).with_name('prepare-bundled-models.py'))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

GOOD = b'model-bytes'
SHA = hashlib.sha256(GOOD).hexdigest()


class CatalogMirrorsTest(unittest.TestCase):
    def test_included_models_carry_catalog_mirrors(self):
        by_id = {model['id']: model for model in m.catalog()}
        self.assertEqual(set(by_id), m.INCLUDED)
        for model_id in ('ochwpro', 'translate-zh-en', 'translate-en-zh',
                         'paraformer-zh-en-int8', 'sensevoice-multilingual-int8'):
            for info in by_id[model_id]['files']:
                self.assertTrue(info['mirrors'], f"{model_id}/{info['name']} lost its mirrors")
                self.assertTrue(all(u.startswith('https://') for u in info['mirrors']))
        # The speaker model intentionally has no mirror (catalog comment: the
        # modelscope copy is the old export and would fail the pinned hash).
        self.assertEqual(by_id['speaker-campplus-zh']['files'][0]['mirrors'], [])

    def test_candidates_order_and_hf_mirror(self):
        self.assertEqual(
            m.candidates('https://huggingface.co/a/b.onnx', ['https://gh.example/b.onnx']),
            ['https://huggingface.co/a/b.onnx', 'https://gh.example/b.onnx',
             'https://hf-mirror.com/a/b.onnx'])
        self.assertEqual(m.candidates('https://x.example/f', ['https://x.example/f']),
                         ['https://x.example/f'])


class DownloadFallbackTest(unittest.TestCase):
    def download_with(self, routes):
        """routes: url -> bytes to serve, or an exception to raise."""
        def fake_urlopen(url, timeout=None):
            outcome = routes[url]
            if isinstance(outcome, Exception):
                raise outcome
            return io.BytesIO(outcome)
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        target = Path(tmp.name) / 'model.onnx'
        with mock.patch.object(m.urllib.request, 'urlopen', fake_urlopen):
            m.download('https://primary.example/model.onnx', target, SHA,
                       ['https://mirror.example/model.onnx'])
        return target

    def test_primary_failure_falls_back_to_mirror(self):
        target = self.download_with({
            'https://primary.example/model.onnx': urllib.error.URLError('down'),
            'https://mirror.example/model.onnx': GOOD,
        })
        self.assertEqual(target.read_bytes(), GOOD)

    def test_checksum_mismatch_falls_back_to_mirror(self):
        target = self.download_with({
            'https://primary.example/model.onnx': b'wrong bytes',
            'https://mirror.example/model.onnx': GOOD,
        })
        self.assertEqual(target.read_bytes(), GOOD)

    def test_all_routes_failing_raises_and_leaves_no_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / 'model.onnx'
            def fake_urlopen(url, timeout=None):
                raise urllib.error.URLError('down')
            with mock.patch.object(m.urllib.request, 'urlopen', fake_urlopen):
                with self.assertRaises(RuntimeError):
                    m.download('https://primary.example/model.onnx', target, SHA,
                               ['https://mirror.example/model.onnx'])
            self.assertFalse(target.exists())
            self.assertFalse(target.with_suffix('.onnx.part').exists())

    def test_cached_file_with_matching_hash_skips_network(self):
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / 'model.onnx'
            target.write_bytes(GOOD)
            with mock.patch.object(m.urllib.request, 'urlopen',
                                   side_effect=AssertionError('must not download')):
                m.download('https://primary.example/model.onnx', target, SHA)


if __name__ == '__main__':
    unittest.main()
