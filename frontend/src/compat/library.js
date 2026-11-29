import { emptyState, skeleton } from './ui.js';
import { bookCategories } from '../content-categories';
const statuses={requested:'待取书',borrowed:'借阅中',returning:'待确认归还',returned:'已归还',cancelled:'已取消',rejected:'已拒绝',expired:'取书超时',lost:'已登记遗失'};
const date=value=>value?new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false}):'—';
export function createLibrary({$,api,escape,user,showDialog,toast,message,confirm}) {
  let tab='catalog',cache=[],loans=[],policy,sequence=0;
  let catalogFilters={ search:'', category:'', available:false };
  const staff=()=>(user()?.role==='admin'||user()?.permissions?.includes('library.manage'));
  const categories=()=>[...new Set([...bookCategories().map(c=>c.label),...cache.map(b=>b.category)])];
  function bookCard(book) {
    const tone=bookCategories().find(c=>c.label===book.category)?.tone || 'sage';
    return `<article class="book-card"><div class="book-spine" data-tone="${escape(tone)}" aria-hidden="true"><span>${escape(book.category)}</span><strong>${escape(book.title)}</strong></div><div class="book-info"><div class="book-meta"><span>${escape(book.category)}</span>${book.isDemo?'<span class="demo-label">演示馆藏</span>':''}<span class="badge ${book.archived?'cancelled':book.available?'checked_in':'missed'}">${book.archived?'已下架':book.available?'可借':'暂不可借'}</span></div><h2>${escape(book.title)}</h2><p>${escape(book.author)}</p><p class="book-stock">可借 ${book.available} / 总计 ${book.total} 册</p><p class="record-meta">${book.isDemo?'演示位置：':'存放位置：'}${escape(book.location)}</p><div class="book-actions"><button class="quiet" data-book-detail="${book.id}">查看详情</button>${!book.archived&&(!book.available||book.waiting)?`<a class="secondary" href="#service">加入候补</a>`:``}${tab==='manage'?`<button class="quiet" data-book-edit="${book.id}">编辑</button><button class="quiet" data-book-tags="${book.id}">主题标签</button><button class="quiet ${book.archived?'':'danger-text'}" data-book-archive="${book.id}">${book.archived?'恢复上架':'下架'}</button>`:`<button class="secondary" data-borrow="${book.id}" ${book.available&&!book.archived&&!book.waiting?'':'disabled'}>申请借阅</button>`}</div></div></article>`;
  }
  function categoryTabs(matching,selected) {
    $('book-category-tabs').innerHTML=['',...categories()].map(label=>`<button type="button" data-book-category="${escape(label)}" aria-pressed="${selected===label}">${escape(label||'全部馆藏')}<span>${label?matching.filter(b=>b.category===label).length:matching.length}</span></button>`).join('');
  }
  function tabs() {
    const options=[['catalog','馆藏目录'],['loans','我的借阅'],...(staff()?[['manage','馆藏管理'],['desk','借阅办理']]:[])];
    $('library-tabs').innerHTML=options.map(([id,label])=>`<button type="button" data-library-tab="${id}" aria-pressed="${tab===id}">${label}</button>`).join('');
    $('library-back').hidden=tab==='catalog';
    $('library-recommendations').hidden=tab!=='catalog';
  }
  function selectTab(next, focusTab=false) {
    if(tab===next)return;
    if(tab==='catalog')catalogFilters={search:$('book-search').value,category:$('book-category').value,available:$('book-available').checked};
    tab=next;
    const catalog=tab==='catalog';
    $('book-search').value=catalog?catalogFilters.search:'';
    $('book-category').value=catalog?catalogFilters.category:'';
    $('book-available').checked=catalog&&catalogFilters.available;
    $('loan-status').value='';
    if($('library').hidden)return;
    const request=render();
    if(focusTab)$('library-tabs').querySelector('[aria-pressed="true"]')?.focus();
    return request;
  }
  function draw() {
    const term=$('book-search').value.trim().toLowerCase();
    const status=$('loan-status').value;
    const isBooks=['catalog','manage'].includes(tab);
    $('book-search').placeholder=isBooks?'搜索书名、作者或 ISBN':'搜索书名或借阅人';
    $('loan-status-label').hidden=isBooks;
    $('book-category-label').hidden=!isBooks;
    $('book-category-tabs').hidden=!isBooks;
    $('library-demo-note').hidden=!isBooks||!cache.some(b=>b.isDemo);
    $('add-book').hidden=tab!=='manage';
    if(isBooks) {
      const category=$('book-category').value;
      const matching=cache.filter(book=>(!term||[book.title,book.author,book.isbn,book.location].join(' ').toLowerCase().includes(term))&&(!$('book-available').checked||(!book.archived&&book.available>0)));
      const books=matching.filter(book=>!category||book.category===category);
      categoryTabs(matching,category);
      $('library-content').className='book-grid';
      $('library-content').innerHTML=books.length?books.map(bookCard).join(''):emptyState('暂无匹配馆藏',cache.length?'试试其他分类、关键词，或取消「仅看可借」。':'管理员可在「馆藏管理」录入真实馆藏后开放借阅。');
    } else {
      const rows=loans.filter(loan=>(!term||[loan.title,loan.name].join(' ').toLowerCase().includes(term))&&(!status||(status==='overdue'?loan.overdue:loan.status===status)));
      $('library-content').className='map-card records-card';
      $('library-content').innerHTML=rows.length?rows.map(loan=>`<article class="record loan-row"><div><strong>${escape(loan.title)}</strong>${loan.isDemo?' <span class="demo-label">演示借阅</span>':''}<p>${escape(loan.author)} · ${escape(loan.location)}${tab==='desk'?' · '+escape(loan.name):''}</p><p>${loan.status==='requested'?'取书截止：'+date(loan.pickupBy):loan.status==='returned'?'归还时间：'+date(loan.returnedAt):loan.dueAt?'应还时间：'+date(loan.dueAt):'申请时间：'+date(loan.requestedAt)}</p>${loan.barcode?`<p class="record-meta">条码：${escape(loan.barcode)} · 读者编号：${loan.userId} · 借阅 #${loan.id}</p>`:``}${loan.renewals?`<p class="record-meta">已续借 ${loan.renewals} 次</p>`:''}${loan.note?`<p>办理备注：${escape(loan.note)}</p>`:''}</div><div class="actions"><span class="badge ${loan.overdue?'missed':loan.status==='returned'?'checked_in':'booked'}">${loan.overdue?'已逾期 · ':''}${statuses[loan.status]}</span>${tab==='desk'?(loan.status==='requested'?`<button class="quiet" data-loan-id="${loan.id}" data-loan-action="approve">确认取书</button><button class="quiet danger-text" data-loan-id="${loan.id}" data-loan-action="reject">拒绝</button>`:['borrowed','returning'].includes(loan.status)?`<button class="quiet" data-loan-id="${loan.id}" data-loan-action="return">确认归还</button>`:''):(loan.status==='requested'?`<button class="quiet" data-loan-id="${loan.id}" data-loan-action="cancel">取消申请</button>`:loan.status==='borrowed'?`${loan.canRenew?`<button class="quiet" data-loan-id="${loan.id}" data-loan-action="renew">续借 ${policy.renewalDays} 天</button>`:''}<button class="quiet" data-loan-id="${loan.id}" data-loan-action="request-return">申请归还</button>`:'')}</div></article>`).join(''):emptyState('没有匹配的借阅记录','借阅申请、取书和归还状态会显示在这里。');
    }
    $('available-label').hidden=!isBooks;
  }
  async function render() {
    if(!user())return;
    if(!staff()&&['manage','desk'].includes(tab))tab='catalog';
    const request=++sequence;tabs();$('refresh-library').disabled=true;$('library-content').className='';$('library-content').innerHTML=skeleton('正在读取馆藏');
    try {
      if(['catalog','manage'].includes(tab)) {
        const result=await api(tab==='manage'?'admin/books':'library/books');
        if(request!==sequence)return;cache=result.items;policy=result.policy;
        const selected=$('book-category').value;
        $('book-category').innerHTML='<option value="">全部分类</option>'+categories().map(value=>`<option value="${escape(value)}">${escape(value)}</option>`).join('');
        if([...$('book-category').options].some(option=>option.value===selected))$('book-category').value=selected;
      } else {
        const results=await Promise.all([api(tab==='desk'?'admin/loans':'library/loans'),api('library/books')]);
        if(request!==sequence)return;loans=results[0];policy=results[1].policy;
      }
      $('lending-policy').textContent=`每人最多 ${policy.maxBooks} 本 · 借期 ${policy.loanDays} 天 · 可续借 ${policy.maxRenewals} 次（${policy.renewalDays} 天） · 申请后 ${policy.pickupHours} 小时内到馆取书`;
      draw();
    }catch(error){if(request!==sequence)return;$('library-content').innerHTML=`<div class="empty-state"><strong>暂时无法读取</strong><p>${escape(error.message)}</p><button class="secondary" id="retry-library">重试</button></div>`;$('retry-library').addEventListener('click',render);}
    finally {if(request===sequence)$('refresh-library').disabled=false;}
  }
  function edit(book) {
    const choices=[...new Set([...bookCategories().map(c=>c.label),...(book?[book.category]:[])])];
    showDialog(book?'编辑馆藏':'新增馆藏',`${book?.isDemo?'<p class="example-note">这是演示馆藏，编辑后仍会保留演示标记。</p>':''}<form id="book-form"><label>书名<input name="title" maxlength="120" required value="${escape(book?.title??'')}"></label><div class="form-columns"><label>作者<input name="author" maxlength="80" required value="${escape(book?.author??'')}"></label><label>分类<select name="category" required>${choices.map(label=>`<option value="${escape(label)}" ${label===book?.category?'selected':''}>${escape(label)}</option>`).join('')}</select></label></div><label>ISBN（选填）<input name="isbn" maxlength="32" value="${escape(book?.isbn??'')}"></label><div class="form-columns"><label>默认馆藏位置（单册位置在馆藏运营调整）<input name="location" required maxlength="80" placeholder="如 3 楼 · A 区 · A-01 书架 · 第 2 层" value="${escape(book?.location??'')}"></label><label>总册数<input name="total" type="number" min="${book?.reserved??0}" max="10000" required value="${book?.total??1}"></label></div><label>简介（选填）<textarea name="summary" rows="3" maxlength="1500">${escape(book?.summary??'')}</textarea></label><p class="status-message" id="book-error" role="alert" hidden></p><button class="primary">保存馆藏</button></form>`);
    const form=$('book-form');
    form.addEventListener('submit',async event=>{
      event.preventDefault();const button=event.submitter;if(button.disabled)return;button.disabled=true;message($('book-error'),'');
      try{const data=Object.fromEntries(new FormData(form));data.total=Number(data.total);await api(book?'admin/books/'+book.id:'admin/books',data);if(!form.isConnected)return;$('dialog').close();toast('馆藏已保存');await render();}
      catch(error){if(form.isConnected)message($('book-error'),error.message);}finally{button.disabled=false;}
    });
  }
  async function action(path,title,description,after=render) {
    showDialog(title,`<p>${escape(description)}</p><button class="primary" id="library-confirm">确认${escape(title)}</button><p class="status-message" id="library-error" role="alert" hidden></p>`);
    const button=$('library-confirm');
    button.addEventListener('click',async()=>{
      if(button.disabled)return;button.disabled=true;
      try{await api(path,{});if(!button.isConnected)return;$('dialog').close();toast(title+'成功');await after();}
      catch(error){if(button.isConnected)message($('library-error'),error.message);}finally{button.disabled=false;}
    });
  }
  async function editTags(book) {
    try {
      const saved=await api('ai/admin/book-tags?bookId='+book.id);
      if(!staff()||!user())return;
      showDialog('图书主题标签',`<p>《${escape(book.title)}》</p><p>仅填写已核实的主题；推荐会同时使用馆藏分类与简介。最多十五项，每项四十字。</p><form id="book-tags-form"><label>主题（用顿号或逗号分隔）<textarea name="tags" maxlength="620" rows="3">${escape(saved.tags.join('、'))}</textarea></label><p class="status-message" id="book-tags-error" role="alert" hidden></p><button class="primary">保存标签</button></form>`);
      const form=$('book-tags-form');
      form.addEventListener('submit',async event=>{
        event.preventDefault();const button=event.submitter;if(button.disabled)return;button.disabled=true;
        try{const tags=String(new FormData(form).get('tags')).split(/[,，、;；\n]/).map(s=>s.trim()).filter(Boolean);await api('ai/admin/book-tags',{bookId:book.id,tags});if(!form.isConnected)return;$('dialog').close();toast('主题标签已保存');}
        catch(error){if(form.isConnected)message($('book-tags-error'),error.message);}finally{button.disabled=false;}
      });
    }catch(error){toast(error.message);}
  }
  $('library-tabs').addEventListener('click',event=>{
    const button=event.target.closest('[data-library-tab]');if(!button)return;void selectTab(button.dataset.libraryTab,true);
  });
  $('library-back').addEventListener('click',()=>void selectTab('catalog',true));
  window.addEventListener('space:show-library-catalog',()=>void selectTab('catalog'));
  $('refresh-library').addEventListener('click',render);$('book-category').addEventListener('change',draw);
  $('book-category-tabs').addEventListener('click',event=>{
    const button=event.target.closest('[data-book-category]');if(!button)return;
    const value=button.dataset.bookCategory;$('book-category').value=value;draw();
    [...$('book-category-tabs').querySelectorAll('button')].find(b=>b.dataset.bookCategory===value)?.focus({preventScroll:true});
  });
  $('book-search').addEventListener('input',draw);$('loan-status').addEventListener('change',draw);$('book-available').addEventListener('change',draw);
  $('library-filters').addEventListener('submit',event=>event.preventDefault());
  $('add-book').addEventListener('click',()=>edit());
  $('library-content').addEventListener('click',event=>{
    const button=event.target.closest('button');if(!button||button.disabled)return;
    const id=Number(button.dataset.bookDetail??button.dataset.bookEdit??button.dataset.bookTags??button.dataset.bookArchive??button.dataset.borrow);
    const book=cache.find(book=>book.id===id);
    if(book&&button.dataset.bookDetail){
      const backLabel=tab==='manage'?'返回馆藏管理':'返回馆藏列表';
      showDialog(book.title,`<div class="actions book-detail-actions"><button class="secondary" type="button" id="book-detail-back">${backLabel}</button></div>${book.isDemo?'<p class="example-note">演示馆藏 · 位置与库存不代表真实入藏信息。</p>':''}<p><strong>${escape(book.author)}</strong> · ${escape(book.category)}</p><p>ISBN：${escape(book.isbn||'未指定版本，暂未填写')}</p><p>存放位置：${escape(book.location)}</p><p>可借 ${book.available} / 总计 ${book.total} 册 · 已预留或借出 ${book.reserved} 册</p><p class="user-content">${escape(book.summary||'暂无简介。')}</p>`);
      $('book-detail-back').addEventListener('click',()=>{$('dialog').close();button.focus({preventScroll:true});});
    }
    else if(book&&button.dataset.bookEdit)edit(book);
    else if(book&&button.dataset.bookTags)void editTags(book);
    else if(book&&button.dataset.bookArchive)confirm(book.archived?'恢复上架':'下架馆藏','admin/books/'+book.id+'/'+(book.archived?'restore':'delete'),'下架后停止新申请，已有借阅与归还不受影响。',render);
    else if(book&&button.dataset.borrow)void action('library/books/'+book.id+'/borrow','申请借阅',(book.isDemo?'这本书是演示馆藏，库存和位置用于功能体验。':'')+'申请《'+book.title+'》后为你保留库存，请在 '+policy.pickupHours+' 小时内到馆取书，由管理员确认。',()=>selectTab('loans',true));
    else if(button.dataset.loanId){
      const actionId=button.dataset.loanAction;
      const name={approve:'确认取书',reject:'拒绝申请',return:'确认归还',cancel:'取消申请',renew:'续借', 'request-return':'申请归还'}[actionId];
      const prefix=tab==='desk'?'admin':'library';
      const path=prefix+'/loans/'+button.dataset.loanId+'/'+actionId;
      if(tab==='desk')confirm(name,path,actionId==='approve'?'请确认已将实体图书交给借阅人，借期从现在起计算。':actionId==='return'?'请确认已收到实体图书，确认后进入待上架，需在馆藏运营中核对位置并上架。':'拒绝后释放预留库存，请说明原因。',render);
      else void action(path,name,actionId==='request-return'?'请将图书交还馆员。馆员确认收到后完成归还，验收上架后才恢复可借。':actionId==='renew'?'未逾期且未续借的图书可续借一次，期限从原应还时间延长。':'取消后将释放为你预留的库存。');
    }
  });
  return {render,clear(){sequence++;tab='catalog';cache=[];loans=[];catalogFilters={search:'',category:'',available:false};$('book-search').value='';$('book-available').checked=false;$('loan-status').value='';$('book-category').value='';$('library-content').replaceChildren();}};
}



