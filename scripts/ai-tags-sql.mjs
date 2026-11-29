import {readFileSync, mkdirSync, writeFileSync} from 'node:fs';

const data=JSON.parse(readFileSync('examples/catalog.json','utf8'));
const quote=value=>"'"+String(value).replaceAll('\\','\\\\').replaceAll("'","''")+"'";
let sql='START TRANSACTION;\n';
for(const book of data.books){
  if(!Array.isArray(book.tags)||book.tags.length>15||book.tags.some(tag=>typeof tag!=='string'||!tag.trim()||[...tag].length>40))throw new Error('Invalid demo topic tags');
  // Match the stable demo identity AND its original metadata. Never tag a
  // real book or overwrite metadata that staff edited after example import.
  for(const tag of new Set(book.tags))sql+=`INSERT IGNORE INTO book_tags(book_id,tag) SELECT b.id,${quote(tag)} FROM library_books b JOIN demo_content d ON d.entity_id=b.id AND d.kind='book' WHERE d.seed_key=${quote(data.batch+':book-'+book.key)} AND d.retired_at IS NULL AND b.archived=0 AND b.title=${quote(book.title)} AND b.category=${quote(book.category)} AND b.summary=${quote('演示馆藏：位置与库存用于体验，未指定具体版本。\n'+book.summary)};\n`;
}
sql+='COMMIT;\nSELECT COUNT(DISTINCT book_id) AS tagged_books,COUNT(*) AS tag_relations FROM book_tags;\n';
mkdirSync('.local',{recursive:true});
writeFileSync('.local/ai-demo-tags.sql',sql);
console.log('Prepared reviewed demo tags; existing tags are preserved.');
