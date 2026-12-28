// 三份已发布的迁移必须逐字节一致。原始扫描仍报告全部命中，校验不使用文件级豁免。
import assert from 'node:assert/strict';
import { execFileSync, spawn, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { once } from 'node:events';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as delay } from 'node:timers/promises';

const inventory = 'backend/inventory/inventory-domain/src/main/resources';
const app = 'backend/shop-app/src/main/resources/db/migration';
const contracts = [
  [inventory + '/db/inventory/V17__execution_stock_retention.sql',
    '3725630fc006ad0b15afa55c44054522e16c84cdfba629108e1affb59ecb7ab0', 'uca1400-collation', [77, 122, 167]],
  ['backend/invoice/invoice-domain/src/main/resources/db/invoice/V18__invoice_mail_delivery.sql',
    '194f0eac38d7b690823172b131fcec29527b21d3033ce15858a20758ca123829', 'mysql-0900-collation', [34]],
  [app + '/V701__ops_staff_api_key.sql',
    'f670d7944b6d09e5a57657dfd4a53402ab7b22424c0645ffe89d260a8118ce7e', 'mysql-0900-collation', [14]],
];

function original(root, file, digest) {
  const bytes = readFileSync(join(root, file));
  assert.equal(createHash('sha256').update(bytes).digest('hex'), digest, file + ' SHA-256 不匹配');
  return bytes.toString('utf8');
}

export function frozenMigrationSql(root, fresh) {
  const expected = contracts.flatMap(([file, , id, lines]) => lines.map(line => [file, id, line]));
  assert.deepEqual(fresh.map(({ file, id, line }) => [file, id, line]).sort(), expected.sort(),
    '原始扫描命中与冻结迁移不一致，禁止增减或替换');
  const [stock, invoice, ops] = contracts.map(([file, digest]) => original(root, file, digest));
  const permissions = original(root, app + '/V62__perm_config.sql',
    '1fa932fcaaa30e4fb6cc914a52b03f0df883c02dd4c87e4408f3501a50ca1cbf');
  // V701 需要 V62 的权限表和超级管理员，后续人员回填属于另一条迁移链。
  const roleSchema = permissions.slice(0, permissions.indexOf('INSERT INTO sys_function '));
  const superAdmin = permissions.split('\n').find(line => line.startsWith('INSERT INTO sys_role (') && line.includes("VALUES ('SUPER_ADMIN',"));
  assert.ok(superAdmin);
  const descriptor = JSON.parse(readFileSync(join(root, inventory, 'META-INF/shop/inventory-execution-retention-schema.json')));
  assert.equal(descriptor.migrationSha256, contracts[0][1]);
  assert.equal(descriptor.ownerCollation, 'utf8mb4_uca1400_ai_ci');
  assert.equal(descriptor.mysqlOwnerCollation, 'utf8mb4_unicode_520_ci');
  // 与库存 Flyway 适配器共用身份契约。冻结原文中只有两个表选项和一个列选项。
  return [stock.replaceAll(descriptor.ownerCollation, descriptor.mysqlOwnerCollation), invoice, roleSchema, superAdmin, ops].join('\n');
}

function mysqlBin() {
  const home = process.env.MYSQL9_HOME;
  const dirs = home ? [join(home, 'bin')] : ['/opt/homebrew/opt/mysql@9.7/bin', '/usr/local/opt/mysql@9.7/bin', ''];
  for (const dir of dirs) {
    try {
      if (/Ver 9\./.test(execFileSync(join(dir, 'mysqld'), ['--no-defaults', '--version'], { encoding: 'utf8' }))) return dir;
    } catch { /* 尝试下一处安装路径 */ }
  }
  throw new Error('冻结迁移必须在 MySQL 9 执行，请设置 MYSQL9_HOME 指向本机 MySQL 9 安装目录');
}

// 只创建本次检查专用的无网络实例，不读取应用连接、用户配置或已有数据库。
export async function verifyFrozenMigrations(root, fresh) {
  const ddl = frozenMigrationSql(root, fresh);
  const bin = mysqlBin();
  const dir = mkdtempSync(join(tmpdir(), 'shop-sql-'));
  const socket = '--socket=' + join(dir, 'db.sock');
  const server = join(bin, 'mysqld');
  const options = ['--no-defaults', '--datadir=' + join(dir, 'data'), '--skip-networking', '--mysqlx=OFF',
    '--secure-file-priv=NULL', '--log-error=' + join(dir, 'mysql.log'), '--pid-file=' + join(dir, 'db.pid'), socket];
  const client = join(bin, 'mysql');
  const args = ['--no-defaults', '--no-login-paths', '--protocol=SOCKET', socket, '-uroot',
    '--batch', '--skip-column-names', '--default-character-set=utf8mb4'];
  const env = { ...process.env };
  delete env.MYSQL_PWD;
  const query = input => execFileSync(client, args, { input, env, encoding: 'utf8', timeout: 30000 }).trim();
  let child;
  try {
    execFileSync(server, [...options, '--initialize-insecure'], { timeout: 60000 });
    child = spawn(server, options, { stdio: 'ignore' });
    await once(child, 'spawn');
    for (let i = 0; i < 200 && child.exitCode === null; i++) {
      if (existsSync(join(dir, 'db.sock')) &&
          spawnSync(client, [...args, '-e', 'SELECT 1'], { env, timeout: 1000 }).status === 0) break;
      await delay(100);
    }
    assert.match(query('SELECT VERSION()'), /^9\./);
    query('CREATE DATABASE frozen CHARACTER SET utf8mb4; USE frozen;\n' + ddl);
    const result = query(`USE frozen;
      SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
        AND table_name IN ('inv_execution_retention','inv_execution_retention_claim') AND table_collation='utf8mb4_unicode_520_ci';
      SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='inv_execution_retention' AND column_name='owner_id';
      SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema=DATABASE() AND event_object_table IN ('inv_execution_retention','inv_execution_retention_claim');
      SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
        AND table_name IN ('ivc_invoice_delivery','sys_ops_api_key') AND table_collation='utf8mb4_0900_ai_ci';
      SELECT COUNT(*) FROM sys_role_point WHERE point_code='ACT__IAM_STAFF_API_KEY_MANAGE' AND end_code='OPS' AND role_code='SUPER_ADMIN';`);
    assert.equal(result, '2\nutf8mb4_unicode_520_ci\n4\n2\n1', '冻结迁移的表、列、触发器或授权结果不符');
  } catch (error) {
    if (existsSync(join(dir, 'mysql.log'))) console.error(readFileSync(join(dir, 'mysql.log'), 'utf8').slice(-1500));
    throw error;
  } finally {
    if (child?.pid && child.exitCode === null && child.signalCode === null) {
      const stopped = once(child, 'exit');
      child.kill('SIGTERM');
      await stopped;
    }
    rmSync(dir, { recursive: true, force: true });
  }
}
