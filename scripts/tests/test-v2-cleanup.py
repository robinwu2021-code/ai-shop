"""v2 release surface and schema references."""
import json
import unittest
import runpy
from unittest.mock import patch
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class CleanupTest(unittest.TestCase):
    def test_clients(self):
        pkg = json.loads((ROOT / 'package.json').read_text())
        web = ['ops-web', 'checkout-h5', 'site']
        self.assertCountEqual(pkg['workspaces'], web + ['packages/core', 'packages/shared'])
        for app in web:
            self.assertTrue((ROOT / app / 'package.json').is_file())
        lock = json.loads((ROOT / 'package-lock.json').read_text())['packages']
        for app in ('b-app', 'c-app', 'packages/ui'):
            self.assertFalse((ROOT / app / 'package.json').exists())
            self.assertNotIn(app, lock)
        for name in lock:
            self.assertNotIn('node_modules/@capacitor/', name)
            self.assertNotIn('node_modules/@dcloudio/', name)
        self.assertNotIn('build:mp', pkg['scripts'])

    def test_distribution(self):
        nginx = (ROOT / 'deploy/tencent/nginx/www.hxmall.top.conf').read_text()
        for route in ('/ops-web/', '/c/'):
            self.assertIn('location ^~ ' + route + ' {', nginx)
        for route in ('/b/', '/dl/'):
            self.assertNotIn('location ^~ ' + route, nginx)
        self.assertNotIn('android.package-archive', nginx)
        for file in ('scripts/deploy-frontend.sh', 'brand/build.py', 'brand/gen-index.py'):
            source = (ROOT / file).read_text()
            for name in ('b-app', 'c-app'):
                self.assertNotIn(name, source)

    def test_deployment_sql(self):
        load = runpy.run_path(str(ROOT / 'scripts/check-ddl-vs-flyway.py'))['deployment_sql']
        rules = json.loads((ROOT / 'docs/technical/design/schema/ddl/flyway-map.json').read_text())
        sql = '\n'.join(load(f) for f in rules['libs']['n_industry']['deployment_sql'])
        for token in ('print_fact', 'notice_rule', 'notice_delivery', 'open_prepay_table_no'):
            self.assertIn(token, sql)
        with self.assertRaises(ValueError):
            load('deploy/../outside.sql')
        for bad in ('USE other;', 'SELECT 1; DROP DATABASE other;', 'CREATE SCHEMA other;'):
            with patch.object(Path, 'read_text', return_value=bad), self.assertRaises(ValueError):
                load('deploy/example.sql')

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
