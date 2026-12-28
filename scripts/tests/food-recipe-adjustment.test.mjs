import test from 'node:test';
import {assertFoodSchemaTarget} from './food-schema-target.mjs';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {createHash} from 'node:crypto';
import * as schema from '../lib/food-schema-sql.mjs';
const s=JSON.parse(fs.readFileSync(new URL('../../docs/technical/design/schema/food-system-design.json',import.meta.url)));
const migrations=new URL('../../backend-modules/shop-industry-food/food-core/src/main/resources/db/industry/food/',import.meta.url);
test('V5 owns only adjustment working rows and preserves frozen V4 bytes',()=>{
 assertFoodSchemaTarget(s);
 const sql=fs.readFileSync(new URL('V5__recipe_adjustment_table.sql',migrations),'utf8');
 assert.equal(sql,schema.renderRecipeAdjustmentV5(s));
 assert.deepEqual([...sql.matchAll(/CREATE TABLE `([^`]+)`/g)].map(m=>m[1]),['fnb_recipe_adjustment']);
 assert.match(sql,/`sort_no` INT NOT NULL/);
 assert.match(sql,/`option_identity_hash` VARCHAR\(64\)[^\n]* NOT NULL/);
 assert.match(sql,/\(`recipe_no`, `option_item_no`, `target_line_no`\)/);
 assert(!sql.includes('ALTER TABLE'));
 const v4=fs.readFileSync(new URL('V4__recipe_draft_tables.sql',migrations));
 assert.equal(createHash('sha256').update(v4).digest('hex'),'afe484f506d4e04ef376e0788b1bff508714039e3c1843aa0919d86391ba951a');
});
test('manual migration inventory includes the entire contiguous sequence after V1 without rewriting actual initial database evidence',()=>{
 assert.equal(s.databaseInitialization.version,'1');
 assert.equal(s.databaseInitialization.businessTableCount,73);
 const names=fs.readdirSync(migrations).filter(n=>n.endsWith('.sql'))
   .sort((a,b)=>Number(a.match(/^V(\d+)__/)[1])-Number(b.match(/^V(\d+)__/)[1]));
 assertFoodSchemaTarget(s);
 names.forEach((name,i)=>assert(name.startsWith('V'+(i+1)+'__'),name));
 const folder='backend-modules/shop-industry-food/food-core/src/main/resources/db/industry/food/';
 assert.deepEqual([s.databaseInitialization.migration,...s.databaseInitialization.additionalMigrations],
   names.map(name=>folder+name));
 assert.equal(s.databaseInitialization.targetSchemaVersion,names.length);
 assert.equal(s.currentDelivery.schema.food,25);
 assert.equal(s.currentDelivery.sourceSchema.food,names.length);
 assert.equal(s.tables.find(t=>t.name==='fnb_recipe_adjustment').deployment,'MIGRATION_V5');
 assert.match(s.dtos.Recipe,/adjustments:RecipeAdjustmentVO\[\]/);
});
