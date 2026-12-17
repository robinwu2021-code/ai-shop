import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { readSchema } from '../lib/ddl.mjs';

test('DDL replay reads shorthand column ALTER and does not invent columns inside CHECK', () => {
  const root = mkdtempSync(join(tmpdir(), 'ddl-replay-'));
  try {
    writeFileSync(join(root, 'V1__fixture.sql'), `CREATE TABLE fixture (
  id BIGINT NOT NULL, -- historical note, with commas
  /* historical comment, still not a column */
  status VARCHAR(32) COMMENT 'ACTIVE / ENDED',
  CONSTRAINT ck_fixture CHECK (id > 0
    AND JSON_VALID('{}') AND status IN ('ACTIVE', 'ENDED'))
);
ALTER TABLE fixture MODIFY status VARCHAR(64) NULL;
ALTER TABLE fixture ADD customer_no VARCHAR(64) NULL, ADD UNIQUE KEY uk_customer (customer_no);
`);
    const table = readSchema(root, ['.']).get('fixture');
    assert.deepEqual(table.cols.map(c => c.name), ['id', 'status', 'customer_no']);
    assert.equal(table.cols.find(c => c.name === 'status').comment, 'ACTIVE / ENDED');
  } finally { rmSync(root, { recursive: true, force: true }); }
});

test('a table dropped and recreated later keeps its new shape; one dropped last is gone', () => {
  const root = mkdtempSync(join(tmpdir(), 'ddl-replay-'));
  try {
    writeFileSync(join(root, 'V1__old.sql'), 'CREATE TABLE a (\n  old_col INT\n);\nCREATE TABLE b (\n  id INT\n);\n');
    writeFileSync(join(root, 'V2__drop.sql'), 'DROP TABLE IF EXISTS a;\nDROP TABLE IF EXISTS b;\n');
    writeFileSync(join(root, 'V3__rebuild.sql'), 'CREATE TABLE a (\n  new_col INT\n);\n');
    const tables = readSchema(root, ['.']);
    assert.deepEqual([...tables.keys()], ['a']);
    assert.deepEqual(tables.get('a').cols.map(c => c.name), ['new_col']);
  } finally { rmSync(root, { recursive: true, force: true }); }
});
