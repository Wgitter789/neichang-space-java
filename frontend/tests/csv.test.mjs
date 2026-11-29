import test from 'node:test';
import assert from 'node:assert/strict';
import {parseCsv,bookRows} from '../src/csv.ts';
test('CSV handles BOM, quoted commas, escaped quotes and multiline cells',()=>{assert.deepEqual(parseCsv('\ufeffa,b\r\n"x,y","two""quotes\nlines"\r\n'),[['a','b'],['x,y','two"quotes\nlines']]);});
test('CSV rejects malformed quotes and shifted columns',()=>{assert.throws(()=>parseCsv('a,"open'));assert.throws(()=>parseCsv('"closed"x'));assert.throws(()=>bookRows('title,author,category,location,quantity\na,b,c,1'));});
test('book imports require the declared schema and numeric quantities',()=>{assert.throws(()=>bookRows('title,quantity\na,1'));assert.deepEqual(bookRows('title,author,category,location,quantity\n书名,作者,技术,A-01,3'),[{title:'书名',author:'作者',category:'技术',location:'A-01',quantity:3}]);});
