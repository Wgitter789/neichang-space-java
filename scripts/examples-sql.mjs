import { readFileSync, mkdirSync, writeFileSync } from 'node:fs';
const action = process.argv[2] || 'seed';
if (!['seed','retire'].includes(action)) throw new Error('Use seed or retire');
const data = JSON.parse(readFileSync('examples/catalog.json','utf8'));
const categories = JSON.parse(readFileSync('src/main/resources/content-categories.json','utf8'));
const quote = value => typeof value === 'number' ? String(value) : "'" + String(value).replaceAll('\\','\\\\').replaceAll("'","''") + "'";
const prefix = data.batch + ':';
const keys = [...data.books, ...data.posts].map(item => item.key);
if (new Set(keys).size !== keys.length) throw new Error('Duplicate example key');
for (const book of data.books) {
  if (!categories.books.some(c=>c.label===book.category) || !book.location || !Number.isInteger(book.total) || book.total<1 || book.total>10000) throw new Error('Invalid example book');
  if (!Array.isArray(book.tags) || book.tags.length>15 || book.tags.some(tag=>typeof tag!=='string'||!tag.trim()||[...tag].length>40)) throw new Error('Invalid example tags');
}
for (const post of data.posts) if (!categories.forum.some(c=>c.code===post.category)) throw new Error('Invalid example post');
let sql = `START TRANSACTION;\nSET @now=FLOOR(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000);\nINSERT IGNORE INTO demo_content_batches VALUES(${quote(data.batch)},@now);\nSELECT batch_key FROM demo_content_batches WHERE batch_key=${quote(data.batch)} FOR UPDATE;\n`;
function insert(key, kind, statement) {
  const seedKey=quote(prefix+key);
  sql += statement + ` WHERE NOT EXISTS (SELECT 1 FROM demo_content WHERE seed_key=${seedKey});\nSET @example_id=IF(ROW_COUNT()=1,LAST_INSERT_ID(),NULL);\nINSERT INTO demo_content(seed_key,kind,entity_id,created_at) SELECT ${seedKey},${quote(kind)},@example_id,@now WHERE @example_id IS NOT NULL;\n`;
}
if (action==='seed') {
  // An unloggable local system author, never an existing user or privileged account.
  insert('author','user',"INSERT INTO users(account,name,password,role) SELECT 'demo-library-system','系统示例','!disabled:demo-content','member'");
  sql += `SET @author=(SELECT entity_id FROM demo_content WHERE seed_key=${quote(prefix+'author')});\n`;
  for (const b of data.books) {
    insert('book-'+b.key,'book',`INSERT INTO library_books(title,author,isbn,category,location,summary,total,created_at,updated_at) SELECT ${[b.title,b.author,'',b.category,b.location,'演示馆藏：位置与库存用于体验，未指定具体版本。\n'+b.summary,b.total].map(quote).join(',')},@now,@now`);
    // V6/V9 inventory and tags are created only for the book inserted above.
    // Re-running Seed leaves all existing books, copies and staff edits intact.
    const numbers=Array.from({length:b.total},(_,i)=>`SELECT ${i+1} AS num`).join(' UNION ALL ');
    sql += `INSERT INTO library_copies(book_id,barcode,location,status,created_at,updated_at) SELECT @example_id,CONCAT('NCB-EX-',@example_id,'-',n.num),${quote(b.location)},'AVAILABLE',@now,@now FROM (${numbers}) n WHERE @example_id IS NOT NULL;\n`;
    sql += `INSERT INTO copy_events(copy_id,loan_id,actor_id,from_status,to_status,reason,created_at) SELECT id,NULL,NULL,NULL,'AVAILABLE','新增模拟馆藏单册',@now FROM library_copies WHERE book_id=@example_id;\n`;
    for (const tag of new Set([b.category,...b.tags])) sql += `INSERT INTO book_tags(book_id,tag) SELECT @example_id,${quote(tag)} WHERE @example_id IS NOT NULL;\n`;
  }
  for (const p of data.posts) insert('post-'+p.key,'post',`INSERT INTO forum_posts(author_id,category,title,body,created_at,pinned) SELECT @author,${[p.category,p.title,p.body].map(quote).join(',')},@now,0`);
} else {
  sql += `UPDATE library_books b JOIN demo_content d ON d.entity_id=b.id AND d.kind='book' SET b.archived=1,b.updated_at=@now WHERE d.seed_key LIKE ${quote(prefix+'%')} AND d.retired_at IS NULL;\n`;
  sql += `UPDATE forum_posts p JOIN demo_content d ON d.entity_id=p.id AND d.kind='post' SET p.deleted_at=COALESCE(p.deleted_at,@now) WHERE d.seed_key LIKE ${quote(prefix+'%')} AND d.retired_at IS NULL;\n`;
  sql += `UPDATE demo_content SET retired_at=COALESCE(retired_at,@now) WHERE seed_key LIKE ${quote(prefix+'%')};\n`;
}
sql += 'COMMIT;\nSELECT kind,COUNT(*) AS tracked, SUM(retired_at IS NOT NULL) AS retired FROM demo_content GROUP BY kind;\n';
mkdirSync('.local',{recursive:true});
writeFileSync('.local/examples-'+action+'.sql', sql);
console.log(`Prepared ${action}: ${data.books.length} book examples and ${data.posts.length} post examples.`);
