import { emptyState, skeleton } from './ui.js';
const labels={ 'booking.release':'释放占用','booking.delete':'删除记录','booking.restore':'恢复记录','position.close':'关闭位置','position.open':'恢复开放','forum.posts.delete':'删除帖子','forum.posts.restore':'恢复帖子','forum.replies.delete':'删除回复','forum.replies.restore':'恢复回复','book.create':'新增馆藏','book.update':'修改馆藏','book.delete':'下架馆藏','book.restore':'恢复馆藏','loan.approve':'确认借出','loan.reject':'拒绝借阅','loan.return':'确认归还' };
const time=value=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false});
export function createManagement({$,api,escape,showDialog,toast,message,onChanged}) {
  function confirm(title,path,description,onSuccess=onChanged) {
    showDialog(title,`<form id="manage-action-form"><p>${escape(description)}</p><label>处理原因<textarea name="reason" maxlength="200" required rows="3"></textarea></label><p class="status-message" id="manage-error" role="alert" hidden></p><button class="primary ${/删除|释放|下架|拒绝/.test(title)?'danger':''}">${escape(title.startsWith('确认')?title:'确认'+title)}</button></form>`);
    const form=$('manage-action-form');
    form.addEventListener('submit',async event=>{
      event.preventDefault();const button=event.submitter;if(button.disabled)return;button.disabled=true;message($('manage-error'),'');
      try{await api(path,{reason:form.elements.reason.value});if(!form.isConnected)return;$('dialog').close();toast(title+'成功');await onSuccess?.();}
      catch(error){if(form.isConnected)message($('manage-error'),error.message);}finally{button.disabled=false;}
    });
  }
  async function occupancy(item) {
    showDialog('占用处理 · '+item.code,'<div id="occupancy-list">'+skeleton()+'</div>');const target=$('occupancy-list');
    try{
      const rows=await api('admin/occupancy?'+new URLSearchParams({resourceId:item.id}));if(!target.isConnected)return;
      target.innerHTML=rows.length?rows.map(row=>`<article class="record"><div><strong>${escape(row.name)}</strong><p>${escape(time(row.start))} — ${escape(time(row.end))}</p><span class="badge">${row.status==='checked_in'?'已签到':'已预约'}</span></div><button class="quiet danger-text" data-release="${escape(row.id)}">释放占用</button></article>`).join(''):emptyState('没有有效占用','可以直接管理该位置的开放状态。');
      target.querySelectorAll('[data-release]').forEach(button=>button.addEventListener('click',()=>confirm('释放占用','admin/bookings/'+button.dataset.release+'/release','将提前结束或取消该预约，并立即释放位置。')));
    }catch(error){if(target.isConnected)target.textContent=error.message;}
  }
  function forceClose(item, reason, rows) {
    showDialog('确认强制关闭', `<p>将关闭位置 <strong>${escape(item.code)}</strong>，并取消或结束以下 ${rows.length} 条有效预约：</p><ul class="affected-bookings">${rows.map(row=>`<li>${escape(row.name)} · ${escape(time(row.start))} — ${escape(time(row.end))}</li>`).join('')}</ul><p>处理原因：${escape(reason)}</p><p class="record-meta">提交时如有新增有效预约，也将一起释放。历史记录保留，读者可以查看处理原因。</p><button class="primary danger" id="force-close-confirm">确认关闭并释放占用</button><p id="force-close-error" class="status-message" role="alert" hidden></p>`);
    const button=$('force-close-confirm');
    button.addEventListener('click',async()=>{
      if(button.disabled)return;
      button.disabled=true;
      try {
        await api('admin/closure',{resourceId:item.id,reason,closed:true,force:true});
        if(!button.isConnected)return;
        $('dialog').close();toast('位置已关闭，相关占用已释放');await onChanged?.();
      } catch(error) {if(button.isConnected)message($('force-close-error'),error.message);}
      finally {button.disabled=false;}
    });
  }
  async function deletedPosts() {
    showDialog('内容回收站','<div id="deleted-post-list">'+skeleton()+'</div>');const target=$('deleted-post-list');
    try{
      const rows=await api('admin/deleted-posts');if(!target.isConnected)return;
      target.innerHTML=rows.length?rows.map(post=>`<article class="record"><div><strong>${escape(post.title)}</strong><p>${escape(post.author)} · ${escape(time(post.deletedAt))}</p></div><button class="quiet" data-restore-post="${post.id}" data-kind="${post.kind}">恢复内容</button></article>`).join(''):emptyState('回收站为空','删除的帖子与回复可在此恢复。');
      target.querySelectorAll('[data-restore-post]').forEach(button=>button.addEventListener('click',()=>confirm('恢复内容','forum/'+button.dataset.kind+'/'+button.dataset.restorePost+'/restore','恢复后将重新出现在论坛中；已被审核隐藏的内容仍保持隐藏。',deletedPosts)));
    }catch(error){if(target.isConnected)target.textContent=error.message;}
  }
  async function audit() {
    showDialog('管理操作日志','<div id="audit-list">'+skeleton()+'</div>');const target=$('audit-list');
    try{
      const rows=await api('admin/audit');if(!target.isConnected)return;
      target.innerHTML=rows.length?rows.map(row=>`<article class="record"><div><strong>${escape(labels[row.action]??row.action)}</strong><p>${escape(row.actor)} · ${escape(time(row.createdAt))}</p><p>${escape(row.reason)}</p><p class="record-meta">对象：${escape(row.target)}</p></div></article>`).join(''):emptyState('尚无管理操作','管理操作的原因与处理人将记录在这里。');
    }catch(error){if(target.isConnected)target.textContent=error.message;}
  }
  return {confirm,occupancy,forceClose,deletedPosts,audit};
}
