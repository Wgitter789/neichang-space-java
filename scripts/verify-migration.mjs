import { DatabaseSync } from 'node:sqlite';
import { spawnSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';

// Read only. Passwords and avatar bytes are compared in memory and never logged.
const snapshot = process.argv[2] || '../.archive/neichang-space-before-java-20261121-215205/space.sqlite';
const source = new DatabaseSync(snapshot, { readOnly: true });
const ignored = new Set(['sessions', 'verification_codes', 'verification_requests']);
const tables = source.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'").all().map(row => row.name).filter(name => !ignored.has(name));
const quote = name => '`' + name.replaceAll('`', '``') + '`';
const report = { snapshot, checkedAt: new Date().toISOString(), tables: [], differences: [], expectedChanges: [] };
const demoResult = spawnSync(process.env.MYSQL_CLIENT || 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe', [
  '--protocol=TCP','--host=127.0.0.1','--port=3306','--user='+(process.env.DB_USER || 'neichang_java'),
  '--database=neichang_space_java','--batch','--raw','--skip-column-names',
  "--execute=SELECT JSON_OBJECT('kind',kind,'id',entity_id) FROM demo_content WHERE seed_key LIKE 'library-community-v1:%'"
], {encoding:'utf8'});
if(demoResult.status!==0)throw new Error('Unable to read demonstration ownership metadata');
const trackedExamples = new Set(demoResult.stdout.trim().split(/\r?\n/).filter(Boolean).map(line=>{const row=JSON.parse(line);return row.kind+':'+row.id;}));
const demoKind = {users:'user',library_books:'book',forum_posts:'post'};
for (const table of tables) {
  const columns = source.prepare('PRAGMA table_info(' + quote(table) + ')').all();
  const keys = columns.filter(col => col.pk).sort((a, b) => a.pk - b.pk).map(col => col.name);
  const fields = columns.flatMap(col => ["'" + col.name + "'", col.type === 'BLOB' ? `HEX(${quote(col.name)})` : quote(col.name)]).join(',');
  const result = spawnSync(process.env.MYSQL_CLIENT || 'C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe', [
    '--protocol=TCP', '--host=127.0.0.1', '--port=3306', '--user=' + (process.env.DB_USER || 'neichang_java'),
    '--database=neichang_space_java', '--default-character-set=utf8mb4', '--batch', '--raw', '--skip-column-names',
    '--execute=SELECT JSON_OBJECT(' + fields + ') FROM ' + quote(table)
  ], { encoding: 'utf8', maxBuffer: 32 * 1024 * 1024 });
  if (result.status !== 0) throw new Error('MySQL read failed for ' + table + ': ' + result.stderr);
  const targetRows = result.stdout.trim() ? result.stdout.trim().split(/\r?\n/).map(line => JSON.parse(line)) : [];
  const rowKey = row => JSON.stringify(keys.map(key => row[key]));
  const target = new Map(targetRows.map(row => [rowKey(row), row]));
  const originalRows = source.prepare('SELECT * FROM ' + quote(table)).all();
  for (const row of originalRows) {
    const key = rowKey(row), current = target.get(key);
    if (!current) { report.differences.push({ table, key, issue: 'missing row' }); continue; }
    target.delete(key);
    for (const col of columns) {
      const original = col.type === 'BLOB' && row[col.name] !== null ? Buffer.from(row[col.name]).toString('hex').toUpperCase() : row[col.name];
      if (original === current[col.name]) continue;
      const upgradedPassword = table === 'users' && col.name === 'password' && current.password.startsWith('{bcrypt-sha256}');
      const settled = table === 'bookings' && col.name === 'status' && (
        row.status === 'booked' && current.status === 'missed' && row.start_at + 1200000 <= Date.now() ||
        row.status === 'checked_in' && current.status === 'completed' && row.end_at <= Date.now());
      if (upgradedPassword || settled) report.expectedChanges.push({ table, key, column: col.name, reason: upgradedPassword ? 'password upgraded after login' : 'scheduled time settlement' });
      else report.differences.push({ table, key, column: col.name, issue: 'content differs' });
    }
  }
  for (const [key,row] of target) {
    if(demoKind[table] && trackedExamples.has(demoKind[table]+':'+row.id)) report.expectedChanges.push({table,key,reason:'explicitly imported demonstration content'});
    else report.differences.push({ table, key, issue: 'additional row' });
  }
  report.tables.push({ table, source: originalRows.length, target: targetRows.length });
}
source.close();
mkdirSync('.local', { recursive: true });
writeFileSync('.local/migration-verification.json', JSON.stringify(report, null, 2));
for (const item of report.tables) console.log(`${item.table}: ${item.source} -> ${item.target}`);
console.log(`Expected runtime changes: ${report.expectedChanges.length}; unexplained differences: ${report.differences.length}`);
if (report.differences.length) process.exitCode = 1;
