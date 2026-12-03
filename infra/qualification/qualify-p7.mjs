import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { createHash, createHmac } from 'node:crypto';
import { setTimeout as pause } from 'node:timers/promises';

const api = (process.env.FINEDATA_URL ?? 'http://127.0.0.1:4200') + '/api/v1';
const project = process.env.FINEDATA_PROJECT ?? 'finedata-p1-qualified';
const docker = process.env.FINEDATA_DOCKER ?? 'docker';
const secretDir = process.env.FINEDATA_SECRET_DIR ?? 'local-data/secrets';
const evidenceDir = 'local-data/p7';
const run = process.env.FINEDATA_P7_RUN ?? new Date().toISOString().replace(/\D/g, '');
assert.match(run, /^\d{17}$/);

async function call(path, body, expected, headers = {}) {
  const response = await fetch(api + '/' + path, body === undefined ? undefined : {
    method: 'POST',
    headers: {'Content-Type': 'application/json', ...headers},
    body: JSON.stringify(body)
  });
  const data = await response.json();
  assert.equal(expected === undefined ? response.ok : response.status,
    expected ?? true, path + ' ' + response.status + ' ' + (data.detail ?? data.code ?? ''));
  return data;
}

async function wait(path, field, target, timeout = 180_000) {
  const deadline = Date.now() + timeout;
  do {
    const data = await call(path);
    if (data[field] === target) return data;
    if (['FAILED', 'CANCELLED', 'UNCERTAIN'].includes(data[field])) {
      throw Error(path + ' ' + JSON.stringify(data.error ?? data.failure ?? data.message ?? data[field]));
    }
    await pause(500);
  } while (Date.now() < deadline);
  throw Error('Timed out: ' + path);
}

async function query(sql) {
  const submitted = await call('queries', {sql, timeout_seconds: 25});
  await wait('queries/' + submitted.id, 'state', 'COMPLETED');
  return (await call('queries/' + submitted.id + '/results')).rows;
}

async function source(engine, database) {
  const host = engine === 'postgresql' ? 'demo-postgres' : 'demo-mysql';
  const password = (await readFile(secretDir + '/p7-' + (engine === 'postgresql' ? 'postgres' : 'mysql') + '-reader', 'utf8')).trim();
  const configuration = {engine, name: 'P7 ' + engine, host, port: engine === 'postgresql' ? 5432 : 3306,
    database, username: 'finedata_reader', password, tls_enabled: engine === 'mysql',
    trust_server_certificate: engine === 'mysql', timeout_seconds: 5};
  const valid = await call('connection-tests', configuration, 202);
  const proof = await wait('connection-tests/' + valid.id, 'status', 'SUCCEEDED');
  const invalid = await call('connection-tests', {...configuration, password: 'invalid-demo-password'}, 202);
  const invalidTest = await wait('connection-tests/' + invalid.id, 'status', 'FAILED');
  assert.equal(invalidTest.error.code, 'AUTHENTICATION_REJECTED');
  const tls = await call('connection-tests', {...configuration, tls_enabled: true, trust_server_certificate: false}, 202);
  const tlsTest = await wait('connection-tests/' + tls.id, 'status', 'FAILED');
  assert.ok(['TLS_REJECTED', 'JDBC_CONNECTION_FAILED'].includes(tlsTest.error.code));
  const existing = (await call('sources?size=100&engine=' + engine)).items.find(item => item.name === configuration.name);
  const saved = existing ?? await call('sources', {configuration, test_id: valid.id}, 201);
  assert.ok(!(JSON.stringify(saved).includes(password) || 'password' in saved));
  return {saved, version: proof.server_version, authRejection: invalidTest.error.code, tlsRejection: tlsTest.error.code};
}

function nativeBaseline(engine) {
  const pg = engine === 'postgresql';
  const commands = pg
    ? 'export PGPASSWORD="$(cat /run/secrets/p7-postgres-reader)"; psql -h 127.0.0.1 -U finedata_reader -d finedata_demo -At -F "|" -c "$1"'
    : 'export MYSQL_PWD="$(cat /run/secrets/p7-mysql-reader)"; mysql --protocol TCP -h 127.0.0.1 -u finedata_reader -N -B finedata_demo -e "$1" | tr "\t" "|"';
  const counts = execFileSync(docker, ['exec', project + '-demo-' + (pg ? 'postgres' : 'mysql') + '-1',
    'bash', '-o', 'pipefail', '-c', commands, 'p7-native',
    'SELECT COUNT(*), SUM(amount) FROM ' + (pg ? 'demo.' : '') + 'invoice'], {encoding: 'utf8'}).trim();
  return counts.split('|');
}

function columnsWithPolicy(fields, policies) {
  return fields.map(({name}) => ({name, policy: policies[name] ?? 'NONE'}));
}

async function qualify(engine) {
  const database = 'finedata_demo';
  const pg = engine === 'postgresql';
  const schema = pg ? 'demo' : database;
  const {saved, ...diagnostics} = await source(engine, database);
  const from = 'sources/' + saved.id;
  assert.deepEqual(await call(from + '/schemas'), [schema]);
  const tables = (await call(from + '/tables?schema=' + schema)).items;
  const table = name => {
    const found = tables.find(item => item.name === name);
    assert.ok(found, name + ' missing');
    return from + '/tables/' + found.id;
  };
  const invoice = await call(table('invoice'));
  assert.deepEqual(invoice.primary_key, ['invoice_id']);
  assert.equal(invoice.foreign_keys[0].referenced_table, 'customer');
  assert.equal(invoice.foreign_keys[0].column, 'customer_id');
  assert.equal(invoice.foreign_keys[0].referenced_column, 'customer_id');
  const invoicePreview = await call(table('invoice') + '/preview?limit=3');
  assert.equal(invoicePreview.rows.length, 3);
  assert.equal(invoicePreview.rows[0][3], '1.26');
  assert.equal(invoicePreview.truncated, true);
  const baseline = nativeBaseline(engine);
  const fields = async name => call(table(name) + '/columns');
  const settings = async (name, options = {}) => ({
    source_id: saved.id, table_id: (await call(table(name))).id,
    columns: columnsWithPolicy(await fields(name), options.policies ?? {}),
    destination: 'p7-' + engine + '-' + (options.label ?? name.toLowerCase()) + '-' + run,
    format: options.format ?? 'PARQUET', compression: options.compression ?? 'SNAPPY',
    partition_by: options.partitions ?? [], batch_size: 17, fetch_size: 11
  });
  const publish = async job => {
    const jobs = await call('storage/jobs?q=' + encodeURIComponent(job.destination));
    const completed = jobs.items.find(item => item.status === 'COMPLETED' && item.request.destination === job.destination);
    const submit = completed ?? await call('storage/jobs', job);
    await wait('storage/jobs/' + submit.id, 'status', 'COMPLETED');
    const dataset = await wait('storage/datasets/' + submit.id, 'state', 'PUBLISHED');
    const inventory = await call('storage/datasets/' + submit.id + '/files?size=100');
    assert.ok(inventory.length > 0 && inventory.every(file => file.sha256 && file.last_modified));
    return {...dataset, sqlTable: 'lake.finedata.' + dataset.table};
  };

  const customer = await publish(await settings('customer', {policies: {last_name: 'FULL_MASK', email: 'HASH'}}));
  const protectedRows = await query(
    `SELECT count(*), count_if(last_name = '****' AND regexp_like(email, '^[a-f0-9]{64}$')), count_if(city IS NULL), count_if(city = '') FROM ${customer.sqlTable}`
  );
  assert.equal(protectedRows[0][0], protectedRows[0][1]);
  assert.equal(Number(protectedRows[0][0]) * 2, Number(baseline[0]));
  const customers = Number(protectedRows[0][0]);
  assert.equal(Number(protectedRows[0][2]), Math.floor(customers / 3));
  assert.equal(Number(protectedRows[0][3]), Math.floor((customers + 2) / 3));
  const protectedEmail = (await query(`SELECT email FROM ${customer.sqlTable} WHERE customer_id = 1`))[0][0];
  const hmacKey = Buffer.from((await readFile(secretDir + '/finedata-ingestion-hmac', 'utf8')).trim(), 'base64');
  assert.ok(protectedEmail === createHmac('sha256', hmacKey).update('user1@example.invalid').digest('hex'));
  const parquet = await publish(await settings('invoice', {compression: 'ZSTD', partitions: ['invoice_date']}));
  const invoiceRows = await query(`SELECT count(*), sum(amount), count(DISTINCT invoice_date) FROM ${parquet.sqlTable}`);
  assert.deepEqual(invoiceRows[0].slice(0, 2), baseline);
  assert.equal(invoiceRows[0][2], String(parquet.partitions));
  const csv = await publish(await settings('invoice', {label: 'invoice-csv', format: 'CSV', compression: 'GZIP'}));
  assert.deepEqual((await query(`SELECT count(*), sum(amount) FROM ${csv.sqlTable}`))[0], baseline);

  const mapping = 'Mapping_Edge%';
  const edgeOptions = pg ? {complex_json: 'EXCLUDE', complex_array: 'EXCLUDE'} : {};
  if (pg) {
    const unsupported = await call('storage/jobs', await settings(mapping, {label: 'unsupported'}), 202);
    const rejected = await wait('storage/jobs/' + unsupported.id, 'status', 'FAILED');
    assert.match(JSON.stringify(rejected), /Type SQL non pris en charge/);
  }
  const edge = await publish(await settings(mapping, {label: 'edge', policies: edgeOptions}));
  const label = 'fd_encoded_' + Buffer.from('Label%_Quoted').toString('hex');
  const common = `${label}, exact_value, CAST(day_value AS VARCHAR), CAST(civil_value AS VARCHAR), CAST(instant_value AS VARCHAR), to_hex(bytes_value)`;
  const specific = pg ? 'uuid_value' : 'unsigned_value, huge_value, tiny_flag, bit_flag, to_hex(bit_bytes), enum_value, "json_value"';
  const edgeRows = await query(`SELECT ${common}, ${specific} FROM ${edge.sqlTable} ORDER BY edge_id`);
  assert.deepEqual(edgeRows[0].slice(0, 6), ['Été, 東京', '12345678901234567890123456789.123456789',
    '1900-01-01', '2025-02-10 12:45:00.123456000', '2025-02-10 07:15:00.123456000', '00FF7F']);
  assert.equal(edgeRows[1][0], '');
  assert.equal(edgeRows[1][5], '');
  assert.ok(edgeRows[2].every(value => value === null));
  if (pg) {
    assert.equal(edgeRows[0][6], '12345678-1234-5678-9abc-123456789abc');
  } else {
    assert.deepEqual(edgeRows[0].slice(6, 12), ['4294967295', '18446744073709551615', '2', 'true', '016D', 'PAID']);
    assert.equal(JSON.parse(edgeRows[0][12]).kind, 'edge');
  }

  const ingestion = await settings('invoice', {label: 'iceberg'});
  const op = await call('iceberg/tables', {name: 'P7 ' + engine + ' Invoice ' + run, ingestion,
    partition: {transform: 'MONTH', column: 'invoice_date'}}, 202, {'Idempotency-Key': 'p7-' + engine + '-' + run});
  const snapshot = await wait('iceberg/operations/' + op.id, 'state', 'COMPLETED');
  const iceberg = (await call('iceberg/tables/' + snapshot.table_id)).table;
  const icebergRows = await query('SELECT count(*), sum(amount) FROM iceberg.finedata_iceberg.' + iceberg.table
    + ' FOR VERSION AS OF ' + snapshot.snapshot_id);
  assert.deepEqual(icebergRows[0], baseline);
  const report = {sourceId: saved.id, diagnostics, baseline, protectedRows,
    invoice: {id: parquet.id, rows: invoiceRows[0]}, csv: {id: csv.id}, edgeRows,
    iceberg: {id: snapshot.table_id, snapshot: snapshot.snapshot_id}};
  await writeFile(evidenceDir + '/' + engine + '.json', JSON.stringify(report, null, 2));
  console.log(engine + ' qualified through Hive and Iceberg: ' + baseline.join(' | '));

  const scenarios = ['CSV', 'PARQUET'].map(format => ({
    label: format, format, compression: 'UNCOMPRESSED', partition_by: [], batch_size: 1000
  }));
  const benchmark = await call('benchmarks', {name: 'P7 ' + engine + ' CSV vs Parquet ' + run, source_id: saved.id,
    table_id: invoice.id, columns: columnsWithPolicy(await fields('invoice'), {}), scenarios,
    fetch_size: 11, warmup: 1, repetitions: 3, queries: ['COUNT', 'SUM'], amount_column: 'amount'});
  await call('benchmarks/' + benchmark.id + '/launch', null);
  const finished = await wait('benchmarks/' + benchmark.id, 'state', 'COMPLETED', 420_000);
  assert.equal(finished.completed_runs, 8);
  const exported = await call('benchmarks/' + benchmark.id + '/export?format=json');
  for (const run of exported.runs) {
    assert.deepEqual(run.result.queries.COUNT.result.rows, [[baseline[0]]]);
    assert.deepEqual(run.result.queries.SUM.result.rows, [[baseline[1]]]);
  }
  await writeFile(evidenceDir + '/benchmark-' + engine + '.json', JSON.stringify(exported, null, 2));
  console.log(engine + ' benchmark completed: ' + benchmark.id + ' (8/8)');
  return report;
}

await mkdir(evidenceDir, {recursive: true});
const capabilities = await call('connectors');
assert.deepEqual(capabilities.map(({engine, modes}) => [engine, modes]), [
  ['sqlserver', ['JDBC_BATCH']], ['postgresql', ['JDBC_BATCH']], ['mysql', ['JDBC_BATCH']]
]);
for (const engine of process.argv[2] ? [process.argv[2]] : ['postgresql', 'mysql']) {
  assert.ok(['postgresql', 'mysql'].includes(engine), 'Unsupported qualification engine');
  await qualify(engine);
}
for (const id of ['10704acc-1622-49ed-ae90-00049888ce50', '68c9453b-a4bb-4c4e-bb2e-3852ab3faa08']) {
  const response = await fetch(api + '/benchmarks/' + id + '/export?format=json');
  assert.ok(response.ok);
  const sha = bytes => createHash('sha256').update(bytes).digest('hex');
  assert.equal(sha(Buffer.from(await response.arrayBuffer())), sha(await readFile('local-data/p5/' + id + '.json')));
}
console.log('P5 Small and Medium SHA-256 verified');
