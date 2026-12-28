import assert from 'node:assert/strict';
import { test } from 'node:test';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { scanSqlPortability } from '../check-sql-portability.mjs';
import { frozenMigrationSql } from '../lib/frozen-migrations.mjs';

const root = fileURLToPath(new URL('../..', import.meta.url));
const { fresh } = scanSqlPortability(root);

test('原始扫描完整报告冻结迁移，不允许缺失、重复或新增命中', () => {
  assert.equal(fresh.length, 5);
  assert.equal(new Set(fresh.map(hit => hit.file)).size, 3);
  assert.doesNotThrow(() => frozenMigrationSql(root, fresh));
  for (const altered of [
    fresh.slice(1), [...fresh, fresh[0]], [...fresh, { ...fresh[0], file: 'backend/new.sql' }],
    fresh.map(hit => ({ ...hit, line: hit.line + 1 })),
    fresh.map(hit => ({ ...hit, id: 'different-rule' })),
  ]) assert.throws(() => frozenMigrationSql(root, altered), /命中/);
});

test('原文任何一个字节改变都不能通过，包括不会影响 SQL 扫描的换行', () => {
  const copy = mkdtempSync(join(tmpdir(), 'frozen-sql-'));
  try {
    const files = [...new Set(fresh.map(hit => hit.file))];
    for (const file of files) {
      mkdirSync(dirname(join(copy, file)), { recursive: true });
      writeFileSync(join(copy, file), readFileSync(join(root, file)));
    }
    for (const file of files) {
      const original = readFileSync(join(root, file));
      writeFileSync(join(copy, file), Buffer.concat([original, Buffer.from('\n')]));
      assert.throws(() => frozenMigrationSql(copy, fresh), /SHA-256/);
      writeFileSync(join(copy, file), original);
    }
  } finally {
    rmSync(copy, { recursive: true, force: true });
  }
});

test('缺少 MySQL 9 时保留原始扫描报告并阻断检查', () => {
  const result = spawnSync(process.execPath, ['scripts/check-sql-portability.mjs', '--check'], {
    cwd: root, encoding: 'utf8', env: { ...process.env, MYSQL9_HOME: join(root, 'scripts/tests/missing-mysql') },
  });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /MYSQL9_HOME/);
  for (const { file, line } of fresh) assert.ok(result.stdout.includes(file + ':' + line));
});
