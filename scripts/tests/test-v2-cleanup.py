"""v2 release surface and schema references."""
import json
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class CleanupTest(unittest.TestCase):
    def test_clients(self):
        for app in ('b-app', 'c-app'):
            manifest = (ROOT / app / 'src/manifest.json').read_text()
            for key in ('"ios"', '"mp-weixin"', '"h5"'):
                self.assertIn(key, manifest)
            self.assertNotIn('"android"', manifest)
            self.assertNotIn('@capacitor/android', (ROOT / app / 'package.json').read_text())
        for lock in ('package-lock.json', 'c-app/package-lock.json'):
            self.assertNotIn('@capacitor/android', (ROOT / lock).read_text())
        self.assertTrue((ROOT / 'b-app/offline/ios/verify-ipa.py').is_file())
        self.assertFalse(list((ROOT / 'b-app/offline').rglob('*.gradle')))
        self.assertFalse((ROOT / 'scripts/release-bapp-apk.sh').exists())

    def test_migrations(self):
        ddl = ROOT / 'docs/technical/design/schema/ddl'
        libs = json.loads((ddl / 'flyway-map.json').read_text())['libs']
        self.assertIn('n_trade_full', libs)
        self.assertIn('external', libs['n_mall'])
        for name, spec in libs.items():
            for seq in spec.get('sequences', []):
                self.assertTrue(list((ROOT / seq).glob('V*.sql')), (name, seq))
            if spec.get('ddl'):
                self.assertTrue((ddl / spec['ddl']).is_file(), name)


if __name__ == '__main__':
    unittest.main()
