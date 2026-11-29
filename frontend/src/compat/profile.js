import { mountAvatarCropper } from '../avatar-cropper';
export function avatarMarkup(user, escape, extra = '') {
  return user.avatar ? `<img class="avatar ${extra}" src="${escape(user.avatar)}" alt="${escape(user.name ?? user.author ?? '')}的头像">`
    : `<span class="avatar ${extra}" aria-hidden="true">${escape([...(user.name ?? user.author ?? '?')][0] ?? '?')}</span>`;
}

export function createProfile({ $, api, escape, user, showDialog, toast, message, onSaved, logout }) {
  return function openProfile() {
    const current = user();
    if (!current) return;
    let avatar;
    let processing = false;
    let disposeCrop;
    showDialog('个人中心', `<div class="profile-layout"><form id="profile-form"><div id="avatar-preview">${avatarMarkup(current,escape,'auth-avatar')}</div>
      <label>显示名称<input name="name" value="${escape(current.name)}" maxlength="30" required autocomplete="nickname"></label>
      <label class="upload-zone" id="avatar-drop">更换头像<input id="avatar-file" type="file" accept="image/png,image/jpeg,image/webp"><span>点击选择或拖入图片 · PNG / JPEG / WebP，最大 5 MB</span></label>
      <p class="record-meta" id="avatar-status" role="status"></p><button class="quiet" id="remove-avatar" type="button">移除头像</button>
      <div id="avatar-crop-host" hidden></div>
      <p class="status-message" id="profile-error" role="alert" hidden></p><button class="primary">保存个人资料</button></form>
      <section class="profile-account-panel"><h3>账号</h3><dl class="profile-grid"><dt>登录账号</dt><dd>${escape(current.account)}</dd><dt>身份</dt><dd>${current.role==='admin'?'值班管理员':'读者'}</dd></dl>
      <div class="profile-actions"><a href="#library/loans" id="profile-loans" class="secondary">我的借阅</a><button class="secondary" id="profile-logout" type="button">退出登录</button></div></section></div>`);
    const form=$('profile-form');
    const submit=form.querySelector('.primary');
    const host=$('avatar-crop-host');
    function closeCrop() {
      disposeCrop?.();disposeCrop=undefined;host.hidden=true;processing=false;
      delete submit.dataset.disabledReason;
      submit.disabled=false;$('avatar-file').disabled=false;$('remove-avatar').disabled=false;
    }
    $('dialog').addEventListener('close',()=>{disposeCrop?.();disposeCrop=undefined;},{once:true});
    function select(file) {
      if (!file || processing) return;
      if (!['image/png','image/jpeg','image/webp'].includes(file.type) || file.size>5*1024*1024) return message($('profile-error'),'请选择 5 MB 以内的 PNG、JPEG 或 WebP 图片。');
      processing=true;submit.dataset.disabledReason='请先完成裁剪';submit.disabled=true;message($('profile-error'),'');
      $('avatar-file').disabled=true;$('remove-avatar').disabled=true;host.hidden=false;
      const previousStatus=$('avatar-status').textContent;
      $('avatar-status').textContent='请调整方形裁剪区域，确认后再保存个人资料。';
      disposeCrop=mountAvatarCropper(host,file,{
        onApply(encoded){
          avatar=encoded;closeCrop();
          $('avatar-preview').innerHTML=avatarMarkup({name:current.name,avatar},escape,'auth-avatar');
          $('avatar-status').textContent=file.name+' · 已裁剪为 256 × 256，保存后生效';
          submit.focus();
        },
        onCancel(){closeCrop();$('avatar-status').textContent=previousStatus;$('avatar-file').focus();},
        onError(error){closeCrop();message($('profile-error'),'无法处理图片：'+error);$('avatar-status').textContent=previousStatus;$('avatar-file').focus();}
      });
      $('avatar-file').value='';
    }
    $('avatar-file').addEventListener('change',event=>void select(event.target.files[0]));
    const drop=$('avatar-drop');
    for(const name of ['dragenter','dragover']) drop.addEventListener(name,event=>{event.preventDefault();drop.classList.add('dragging');});
    drop.addEventListener('dragleave',()=>drop.classList.remove('dragging'));
    drop.addEventListener('drop',event=>{event.preventDefault();drop.classList.remove('dragging');void select(event.dataTransfer.files[0]);});
    $('remove-avatar').addEventListener('click',()=>{
      if(processing)return;avatar=null;$('avatar-preview').innerHTML=avatarMarkup({name:current.name},escape,'auth-avatar');$('avatar-status').textContent='保存后将恢复为首字头像';
    });
    form.addEventListener('submit',async event=>{
      event.preventDefault();if(processing||submit.disabled)return;submit.disabled=true;message($('profile-error'),'');
      try {
        const result=await api('profile',{name:form.elements.name.value,...(avatar===undefined?{}:{avatar})});
        if(!form.isConnected)return;
        onSaved(result);$('dialog').close();toast('个人资料已更新');
      } catch(error){if(form.isConnected)message($('profile-error'),error.message);}
      finally{submit.disabled=false;}
    });
    $('profile-logout').addEventListener('click',logout);
    $('profile-loans').addEventListener('click',()=>$('dialog').close());
  };
}
