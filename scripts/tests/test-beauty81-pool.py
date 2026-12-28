"""Exercise only the beauty81 datasource arguments, without reading the service environment."""
from pathlib import Path
import subprocess
import unittest


class BeautyPoolTest(unittest.TestCase):
    def test_industry_options_do_not_change_member_connections(self):
        script = Path(__file__).resolve().parents[2] / 'deploy/ume/v2-166-release/beauty81/run.sh'
        lines = script.read_text().splitlines()
        # Supply synthetic credentials. Never execute the service launcher.
        ds = next(line for line in lines if line.startswith('ds()'))
        calls = next(line.strip().rstrip('\\') for line in lines if '$(ds industry81 ' in line)
        start = next(i for i, line in enumerate(lines) if line.startswith('case "${BEAUTY_INDUSTRY_SERVER_PREPARED'))
        end = lines.index('esac', start)
        guard = '\n'.join(lines[start:end + 1])
        invalid = subprocess.run(['/bin/sh', '-ec', guard], capture_output=True,
                                 env={'BEAUTY_INDUSTRY_SERVER_PREPARED': 'true&allowMultiQueries=true'})
        self.assertEqual(invalid.returncode, 2)
        for override, expected, server in [('', 4, ''), ('4', 4, 'false'), ('8', 8, 'true'), ('4', 4, 'true')]:
            args = subprocess.check_output(
                ['/bin/sh', '-ec', f'{guard}\n{ds}\necho "{calls}"'], text=True,
                env={'DB': 'jdbc:mysql://127.0.0.1', 'Q': '?serverTimezone=UTC',
                     'BEAUTY_INDUSTRY_MAX_POOL_SIZE': override,
                     'BEAUTY_INDUSTRY_SERVER_PREPARED': server}).split()
            for source, size in [('industry81', expected), ('member81', 4)]:
                prefix = f'--shop.datasources.{source}.'
                self.assertIn(f'{prefix}max-pool-size={size}', args)
                self.assertIn(f'{prefix}min-idle=0', args)
                url = next(arg for arg in args if arg.startswith(prefix + 'url='))
                self.assertIn('?serverTimezone=UTC', url)
                if source == 'industry81':
                    self.assertIn('&useServerPrepStmts=' + (server or 'true'), url)
                else:
                    self.assertNotIn('useServerPrepStmts', url)
                for option in ('useLocalSessionState=true', 'cachePrepStmts=true', 'prepStmtCacheSqlLimit=2048'):
                    self.assertEqual('&' + option in url, source == 'industry81')


if __name__ == '__main__':
    unittest.main()
