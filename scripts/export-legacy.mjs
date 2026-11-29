import {DatabaseSync} from 'node:sqlite';
import {writeFileSync,mkdirSync} from 'node:fs';
import {floors,resources} from '../../neichang-space/catalog.mjs';
const db=new DatabaseSync(process.argv[2] || '../.archive/neichang-space-before-java-20261121-215205/space.sqlite',{readOnly:true});
const skip=new Set(['sessions','verification_codes','verification_requests']);
const tables=db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'").all().map(x=>x.name).filter(x=>!skip.has(x));
// Flyway migrations are immutable. Export data only; never regenerate V1 here.
writeFileSync('src/main/resources/resources.json',JSON.stringify({floors,resources}));
const value=v=>v===null?'NULL':ArrayBuffer.isView(v)?'X\''+Buffer.from(v).toString('hex')+'\'':typeof v==='number'?String(v):"'"+v.replaceAll('\\','\\\\').replaceAll("'","''")+"'";
let output='-- Import into an EMPTY database only, inside one transaction. Contains password hashes.\nSTART TRANSACTION;\n';
for(const table of tables){const rows=db.prepare('SELECT * FROM '+table).all();for(const row of rows)output+='INSERT INTO `'+table+'` ('+Object.keys(row).map(k=>'`'+k+'`').join(',')+') VALUES ('+Object.values(row).map(value).join(',')+');\n';}
for(const r of resources)output+='INSERT IGNORE INTO resources VALUES ('+value(r.id)+','+value(JSON.stringify(r))+');\n';
output+='COMMIT;\n';mkdirSync('.local',{recursive:true});writeFileSync('.local/legacy-import.sql',output);writeFileSync('.local/import-counts.json',JSON.stringify(Object.fromEntries(tables.map(t=>[t,db.prepare('SELECT COUNT(*) n FROM '+t).get().n])),null,2));db.close();

