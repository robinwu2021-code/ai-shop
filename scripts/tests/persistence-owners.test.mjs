import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { persistenceOwners } from '../lib/persistence-owners.mjs';

test('ownership evidence rejects removed owner, wrong table and fabricated row model', () => {
  const root = mkdtempSync(join(tmpdir(), 'persistence-owners-'));
  try {
    mkdirSync(join(root, 'backend/module/src/main'), { recursive: true });
    const path = 'backend/module/src/main/Adapter.java';
    writeFileSync(join(root, path), 'class Adapter { JdbcTemplate jdbc; Map<String,Object> row; String sql="SELECT * FROM ord_actual"; }');
    const entry = { owner:path, querySource:path, modelSource:path, rowShape:'MAPPED_ROW', modelSymbol:'Map<String,Object>' };
    assert.deepEqual([...persistenceOwners(root, { ord_actual:entry })], ['ord_actual']);
    assert.throws(() => persistenceOwners(root, { ord_wrong:entry }), /missing table reference/);
    assert.throws(() => persistenceOwners(root, { ord_actual:{...entry,modelSymbol:'Invented'} }), /missing mapped row/);
    assert.throws(() => persistenceOwners(root, []), /Malformed/);
    assert.throws(() => persistenceOwners(root, { ord_actual:{...entry,rowShape:'INVENTED'} }), /unknown row shape/);
    assert.throws(() => persistenceOwners(root, { ord_actual:{...entry,dynamic:{prefix:'ord',suffix:'_actual'}} }), /invalid source-bound/);
    writeFileSync(join(root, path), 'class Adapter { JdbcTemplate jdbc; Map<String,Object> row; /* ord_actual */ }');
    assert.throws(() => persistenceOwners(root, { ord_actual:entry }), /missing table reference/);
    rmSync(join(root,path));
    assert.throws(() => persistenceOwners(root, { ord_actual:entry }), /ENOENT/);
  } finally { rmSync(root, { recursive:true, force:true }); }
});

test('direct SQL evidence requires a statement, a wired adapter and every declared column for scalar queries', () => {
  const root = mkdtempSync(join(tmpdir(), 'direct-sql-'));
  try {
    const path = 'backend/module/src/main/Adapter.java';
    mkdirSync(join(root, 'backend/module/src/main'), { recursive: true });
    const check = (body) => {
      writeFileSync(join(root, path), 'class Adapter { JdbcTemplate jdbc; ' + body + ' }');
      return persistenceOwners(root, { ord_actual: { owner:path, querySource:path, rowShape:'SQL_COLUMNS' } },
        new Map([['ord_actual', {cols:[{name:'order_no'},{name:'status'}]}]]));
    };
    assert.deepEqual([...check('jdbc.update("UPDATE ord_actual SET status=? WHERE order_no=?");')], ['ord_actual']);
    for (const bad of [
      '/* jdbc.update("UPDATE ord_actual SET status=? WHERE order_no=?"); */',
      'jdbc.query("SELECT status FROM ord_actual"); String value="order_no";',
      'jdbc.query("SELECT status FROM ord_actual"); jdbc.query("SELECT order_no FROM other");',
      'jdbc.query("SELECT status FROM ord_actual WHERE other=\'order_no\'");',
      'String example="SELECT order_no,status FROM ord_actual";',
    ]) assert.throws(() => check(bad));
  } finally { rmSync(root, {recursive:true, force:true}); }
});

test('an archive needs a verified destination, an intact transfer and no production reads', async () => {
  const { verifyTransfer } = await import('../lib/persistence-history.mjs');
  const sql = 'INSERT INTO dst (user_no) SELECT user_no FROM src;';
  const check = (text, target = true, active = false) =>
    verifyTransfer(text, 'src', 'dst', target, active);
  assert.doesNotThrow(() => check(sql));
  assert.throws(() => check('-- ' + sql));
  assert.throws(() => check('INSERT INTO dst VALUES(1); SELECT user_no FROM src;'));
  assert.throws(() => check(sql, false));
  assert.throws(() => check(sql, true, true));
});

test('a service schema cannot conceal a lost historical column', async () => {
  const { serviceSchema } = await import('../lib/persistence-history.mjs');
  const schema = (...cols) => new Map([['ivc_invoice', {cols:cols.map(name => ({name}))}]]);
  const old = schema('invoice_no');
  assert.throws(() => serviceSchema(old, schema('status')));
  assert.equal(serviceSchema(old, schema('status', 'invoice_no')).get('ivc_invoice').cols.length, 2);
  assert.equal(old.get('ivc_invoice').cols.length, 1);
});

test('historical reads include multiline SQL and mapped classes but not Java comments', async () => {
  const { historicalAccess } = await import('../lib/persistence-history.mjs');
  assert.deepEqual(historicalAccess('// SELECT * FROM pay_setting'), []);
  assert.deepEqual(historicalAccess('jdbc.sql("SELECT * FROM " + "pay_setting")'), ['pay_setting']);
  assert.deepEqual(historicalAccess('jdbc.sql("""\nSELECT * FROM `ivc_channel_route`\n""")'), ['ivc_channel_route']);
  assert.deepEqual(historicalAccess('@TableName(value = "inv_open_credential")'), ['inv_open_credential']);
});

test('query groups reject duplicate tables, comments and disconnected models', async () => {
  const { queryMappings } = await import('../lib/persistence-owners.mjs');
  const path = 'backend/module/src/main/Adapter.java';
  const tables = { ord_actual: 'Row' };
  assert.throws(() => queryMappings({[path]:{tables}, other:{tables}}), /duplicate/);
  const root = mkdtempSync(join(tmpdir(), 'direct-mapper-'));
  try {
    mkdirSync(join(root, 'backend/module/src/main'), { recursive: true });
    const mappings = queryMappings({[path]: {tables}});
    const check = declaration => {
      writeFileSync(join(root, path), 'class Adapter { JdbcTemplate jdbc; ' + declaration
        + ' void load() { jdbc.query("SELECT status FROM ord_actual", mapper); } }');
      return persistenceOwners(root, mappings);
    };
    assert.throws(() => check('/* record Row(String status) {} */'));
    assert.throws(() => check('record RowAlias(String status) {}'));
  } finally { rmSync(root, {recursive:true, force:true}); }
});
