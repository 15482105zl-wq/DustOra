"""Tests for scripts/build-plugin-market.py version merging.

Run: python scripts/test_build_plugin_market.py
No network access; packaging runs against a throwaway copy of one plugin.
"""
import importlib.util
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location(
    'build_plugin_market', Path(__file__).with_name('build-plugin-market.py'))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)


def entry(version, sha='a' * 64):
    return {'version': version, 'downloadUrl': [
        {'url': f'https://example.invalid/x-{version}.xipk', 'sha256': sha}]}


class MergeVersionsTest(unittest.TestCase):
    def test_keeps_old_versions_after_current(self):
        merged = m.merge_versions(entry('0.8.4'),
                                  [entry('0.8.3'), entry('0.8.2'), entry('0.7.0')])
        self.assertEqual(['0.8.4', '0.8.3', '0.8.2', '0.7.0'],
                         [e['version'] for e in merged])

    def test_same_version_replaced_by_fresh_package(self):
        merged = m.merge_versions(entry('0.8.4', 'b' * 64),
                                  [entry('0.8.4', 'a' * 64), entry('0.8.3')])
        self.assertEqual(['0.8.4', '0.8.3'], [e['version'] for e in merged])
        self.assertEqual('b' * 64, merged[0]['downloadUrl'][0]['sha256'])

    def test_no_old_index(self):
        self.assertEqual(['0.8.4'],
                         [e['version'] for e in m.merge_versions(entry('0.8.4'), None)])
        self.assertEqual(['0.8.4'],
                         [e['version'] for e in m.merge_versions(entry('0.8.4'), [])])

    def test_package_keeps_old_entries_and_xipk(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source = root / 'plugins' / 'demo'
            source.mkdir(parents=True)
            (source / 'manifest.yaml').write_text(
                'id: demo.plugin\nname: Demo\ndescription: d\ntype: tool\n'
                'version: 0.8.4\nminHostVersion: 1.16.12\n', encoding='utf-8')
            (source / 'main.lua').write_text('return {}\n', encoding='utf-8')
            store = root / 'store' / 'plugins'
            (store / 'packages').mkdir(parents=True)
            old_xipk = store / 'packages' / 'demo-0.8.3.xipk'
            old_xipk.write_bytes(b'old')
            old_root, old_store = m.ROOT, m.STORE
            m.ROOT, m.STORE = root, store
            try:
                result = m.package('demo', [entry('0.8.3')])
            finally:
                m.ROOT, m.STORE = old_root, old_store
            self.assertEqual(['0.8.4', '0.8.3'],
                             [e['version'] for e in result['versions']])
            self.assertTrue((store / 'packages' / 'demo-0.8.4.xipk').is_file())
            self.assertEqual(b'old', old_xipk.read_bytes())


if __name__ == '__main__':
    unittest.main()
