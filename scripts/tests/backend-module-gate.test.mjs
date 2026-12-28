import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

test('后端缓存拒绝矩阵上线前的记录、跳过的专项和已经改动的检查脚本', t => {
  const dir = mkdtempSync(join(tmpdir(), 'module-gate-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', ['-C', dir, '-c', 'user.name=test',
    '-c', 'user.email=test@example.invalid', '-c', 'commit.gpgsign=false', ...args], { encoding: 'utf8', input: '' }).trim();
  git('init', '-q');
  git('commit', '-qm', 'base', '--allow-empty');
  const sha = git('rev-parse', 'HEAD');
  const receipt = join(dir, '.git/gate-verified-sha');
  const gate = new URL('../backend-gate-cache.sh', import.meta.url).pathname;
  const reuse = () => spawnSync('bash', [gate, dir], { encoding: 'utf8' });
  const record = summary => writeFileSync(receipt, sha + '\n编译 + 全量 1000 跑 / 0 红 · 餐饮 900 跑 / 0 红 · 美业 ' + summary + '\n');
  record('100 跑 / 只含已知失败');
  assert.equal(reuse().status, 1);
  record('跳过 · 业务模块矩阵通过');
  assert.equal(reuse().status, 1);
  record('100 跑 / 只含已知失败 · 业务模块矩阵通过');
  assert.equal(reuse().stdout.trim(), sha);
  git('update-index', '--add', '--cacheinfo', '100644', git('hash-object', '-w', '--stdin'), 'scripts/lib/module_mysql.py');
  git('commit', '-qm', 'change matrix');
  assert.equal(reuse().status, 1);
});
