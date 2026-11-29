export function parseCsv(text: string): string[][] {
  const rows:string[][]=[];let row:string[]=[],cell='',quoted=false,closed=false;
  const source=text.replace(/^\uFEFF/,'');
  for(let i=0;i<source.length;i++){
    const c=source[i];
    if(quoted){if(c==='"'){if(source[i+1]==='"'){cell+='"';i++;}else{quoted=false;closed=true;}}else cell+=c;continue;}
    if(c==='"'){if(cell||closed)throw new Error('CSV 引号格式不正确');quoted=true;}
    else if(c===','||c==='\n'||c==='\r'){row.push(cell);cell='';closed=false;if(c!==','){if(c==='\r'&&source[i+1]==='\n')i++;if(row.some(x=>x!==''))rows.push(row);row=[];}}
    else{if(closed)throw new Error('CSV 引号后有多余内容');cell+=c;}
  }
  if(quoted)throw new Error('CSV 存在未闭合引号');row.push(cell);if(row.some(x=>x!==''))rows.push(row);
  if(rows.length>501)throw new Error('每次最多导入500行');return rows;
}
export function bookRows(text:string){const [header,...rows]=parseCsv(text);const required=['title','author','category','location','quantity'];if(!header||required.some(k=>!header.includes(k))||new Set(header).size!==header.length)throw new Error('表头需包含 title,author,category,location,quantity，可选 isbn,summary');return rows.map((row,index)=>{if(row.length!==header.length)throw new Error('第'+(index+2)+'行列数不匹配');const result:Record<string,string|number>={};header.forEach((k,i)=>result[k]=k==='quantity'?Number(row[i]):row[i]||'');return result;});}
