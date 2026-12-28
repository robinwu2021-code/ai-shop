"""Check physical platform schema without changing historical move/rollback scripts."""
from pathlib import Path
import json
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]


class BaseSchemaTest(unittest.TestCase):
    def test_current_platform_code_and_tooling(self):
        obsolete = re.compile(r'\bn_' + r'platform\b')
        files = []
        for root in ('backend', 'backend-plugins'):
            files.extend(p for p in (ROOT / root).glob('**/src/**/*')
                         if p.suffix in ('.java', '.kt', '.xml', '.yml', '.yaml', '.properties'))
        self.assertTrue(files)
        files.extend((ROOT / 'backend/scripts').glob('*.py'))
        files.extend((ROOT / 'scripts').glob('*.py'))
        release = ROOT / 'deploy/ume/v2-166-release'
        files.append(release / 'beauty81/run.sh')
        files.extend(release / name for name in ('06-trade-request-receipt.sql', '12-beauty81-grants.sql',
                                                   '13-platform-beauty-operation.sql'))
        files.append(ROOT / 'docs/technical/design/legacy-db/new-db-tables.json')
        self.assertFalse([str(p.relative_to(ROOT)) for p in files if obsolete.search(p.read_text())])

    def test_platform_migration_resources_resolve(self):
        ddl = ROOT / 'docs/technical/design/schema/ddl'
        mapping = json.loads((ddl / 'flyway-map.json').read_text())
        schemas = mapping['libs']
        base = schemas['n_base']
        self.assertIn('USE `n_base`;', (ddl / base['ddl']).read_text())
        resources = [ROOT / seq for seq in base['sequences']]
        resources.append(ROOT / 'backend/shop-app/src/test/resources/db/n_base')
        versions = [p.name.split('__')[0] for d in resources for p in d.glob('V*__*.sql')]
        for d in resources:
            self.assertFalse(d.with_name('n_' + 'platform').exists())
            for migration in d.glob('V*__*.sql'):
                sql = re.sub(r'--[^\n]*', '', migration.read_text())
                self.assertNotIn('n_' + 'platform', sql)
        self.assertCountEqual(versions, ['V' + str(i) for i in range(1, 14)])


if __name__ == '__main__':
    unittest.main()
