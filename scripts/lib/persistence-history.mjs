import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { MIGRATION_DIR } from './ddl.mjs';
import { withoutJavaComments } from './java-sql.mjs';

// 同名表必须保留旧库全部列。使用服务库完整定义，不能把两套列取并集掩盖缺列。
export function serviceSchema(legacy, service) {
  const schema = new Map(legacy);
  for (const [name, table] of service) {
    const columns = new Set(table.cols.map(c => c.name));
    for (const {name: column} of legacy.get(name)?.cols ?? []) {
      if (!columns.has(column)) throw new Error(`Service schema lost ${name}.${column}`);
    }
    schema.set(name, table);
  }
  return schema;
}

const transfers = [
  ['V706__merge_pay_document_numbers.sql', 'pay_document_sequence', 'sys_sequence'],
  ['V706__merge_pay_document_numbers.sql', 'pay_document_number', 'core_document_number'],
  ['V723__activity_quota_reservation.sql', 'pmt_activity_budget', 'pmt_quota'],
  ['V723__activity_quota_reservation.sql', 'pmt_activity_participant', 'pmt_quota'],
  ['V723__activity_quota_reservation.sql', 'pmt_activity_reservation', 'pmt_reservation'],
  ['V725__member_store_profile_metrics.sql', 'mbr_member_store', 'mbr_store_profile'],
];

// 无历史数据复制的切换必须核实生产端口及目标表，不能仅凭同名表或注释判定。
const replacements = {
  pay_setting: ['sys_setting', [
    ['pay/pay-domain/src/main/java/ai/neargo/shop/pay/impl/SettleServiceImpl.java', 'SettingPort', 'settings.get(', 'settings.put(', '"finance.invoice-title"'],
    ['pay/pay-domain/src/main/java/ai/neargo/shop/pay/service/impl/WithdrawServiceImpl.java', 'SettingPort', 'settings.get(', 'settings.put(', '"finance.tax-rule"'],
  ]],
  inv_open_credential: ['sec_key_version', [
    ['inventory/inventory-domain/src/main/java/ai/neargo/inventory/domain/service/impl/InventoryCredentials.java', 'CredentialVerifier', 'verifier.issue(', 'verifier.verify(', 'SecretNamespace.INVENTORY'],
  ]],
  sys_ops_api_key: ['sec_key_version', [
    ['shop-core/src/main/java/ai/neargo/shop/platform/impl/OpsApiKeyServiceImpl.java', 'CredentialVerifier', 'credentials.issue(', 'credentials.register('],
  ]],
  ivc_channel_route: ['ivc_regime_profile', [
    ['invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice/service/impl/InvoiceChannelServiceImpl.java', 'profiles.update(', '.set("active_account_no",', '.set("route_version",', '.set("environment",'],
  ]],
};

const historical = [...transfers.map(([, source]) => source), ...Object.keys(replacements)];
const mentioned = new RegExp('\\b(' + historical.join('|') + ')\\b');
const access = new RegExp('(?:\\b(?:FROM|JOIN|INTO|UPDATE|TABLE)\\s+|@TableName\\s*\\(\\s*(?:value\\s*=\\s*)?"|\\.insert\\(\\s*")(' + historical.join('|') + ')\\b', 'ig');

export function historicalAccess(text) {
  if (!mentioned.test(text.toLowerCase())) return [];
  const code = withoutJavaComments(text).replaceAll('`', '').replace(/"\s*\+\s*"/g, '');
  return [...code.matchAll(access)].map(match => match[1].toLowerCase());
}

export function verifyTransfer(sql, source, target, hasTarget, active) {
  // V725 先定位档案，再 JOIN 旧会员关系；其余迁移直接读取源表。
  const read = source === 'mbr_member_store' ? 'JOIN' : 'FROM';
  const copy = new RegExp('\\bINSERT\\s+INTO\\s+' + target + '\\b[^;]+\\bSELECT\\b[^;]+\\b' + read + '\\s+' + source + '\\b', 'i');
  const statements = sql.replace(/--[^\n]*|\/\*[\s\S]*?\*\/|'(?:''|[^'])*'/g, ' ');
  if (!hasTarget || active || !copy.test(statements)) throw new Error('Invalid historical transfer: ' + source);
}

export function historicalOwners(root, schema, entities, owners, active) {
  const result = new Set();
  const mapped = table => schema.has(table) && (entities.has(table) || owners.has(table));
  for (const [file, source, target] of transfers) {
    const sql = readFileSync(join(root, MIGRATION_DIR, file), 'utf8');
    verifyTransfer(sql, source, target, mapped(target), active.has(source));
    result.add(source);
  }
  for (const [source, [target, consumers]] of Object.entries(replacements)) {
    if (!mapped(target) || active.has(source)) throw new Error('Unverified table replacement: ' + source);
    for (const [file, ...required] of consumers) {
      const code = withoutJavaComments(readFileSync(join(root, 'backend', file), 'utf8'));
      if (!required.every(token => code.includes(token))) throw new Error('Missing replacement binding: ' + file);
    }
    result.add(source);
  }
  for (const table of result) {
    if (!schema.has(table) || mapped(table)) throw new Error('Stale historical mapping: ' + table);
  }
  return result;
}
