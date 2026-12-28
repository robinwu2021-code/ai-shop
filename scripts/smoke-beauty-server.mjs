import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const jar = fileURLToPath(new URL(
  '../backend-modules/shop-industry-beauty/beauty-server/target/beauty-server-0.1.0-SNAPSHOT.jar',
  import.meta.url,
));
const java = process.env.JAVA_HOME ? process.env.JAVA_HOME + '/bin/java' : 'java';

// Run the packaged classpath without a database. Missing runtime dependencies must not pass this check.
const result = spawnSync(java, [
  '-jar', jar, '--server.address=127.0.0.1', '--server.port=0',
  '--spring.datasource.url=', '--spring.datasource.username=', '--spring.datasource.password=',
], { encoding: 'utf8', timeout: 40000 });
if (result.error) throw result.error;
const output = result.stdout + result.stderr;
assert.equal(result.status, 1, 'Expected startup to fail without a database');
assert.match(output, /Failed to configure a DataSource: 'url' attribute is not specified/);
console.log('PASS beauty-server requires a configured database.');
