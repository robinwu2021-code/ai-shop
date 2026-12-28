import assert from 'node:assert/strict';

// 当前源码验收口径。V1 初始化记录、生产验收记录仍由对应测试单独锁定。
export function assertFoodSchemaTarget(design) {
  const versions = { food: 37, core: 725, inventory: 27 };
  const { databaseInitialization, sourceImplementation, currentDelivery } = design;
  assert.deepEqual(sourceImplementation.targetVersions, versions);
  assert.deepEqual(currentDelivery.sourceSchema, versions);
  assert.deepEqual(databaseInitialization.currentSourceTarget, { ...versions, status: sourceImplementation.status });
  assert.equal(databaseInitialization.targetSchemaVersion, versions.food);
  assert.equal(databaseInitialization.additionalMigrations.length, versions.food - 1);
  const names = design.tables.filter(t => t.name.startsWith('fnb_')).map(t => t.name);
  assert.equal(names.length, 140);
  assert.equal(new Set(names).size, names.length);
  assert.equal(design.catalogEnhancement.targetBusinessTableCount, names.length);
}
