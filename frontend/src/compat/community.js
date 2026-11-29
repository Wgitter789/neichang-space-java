import { avatarMarkup } from './profile.js';
import { emptyState, skeleton } from './ui.js';
import { forumCategories } from '../content-categories';
const feedbackLabels = { seat: '座椅或桌面', power: '插座', scan: '签到二维码', other: '其他问题' };
const postDate = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
});

export function createCommunity({ $, api, escape, user, showDialog, closeDialog, toast, message }) {
  let category = '';
  let listPage = 1;
  let replyPage = 1;
  let lastPostId;
  let loadId = 0;
  let searchTimer;

  const name = (key) => forumCategories().find(c=>c.code===key)?.label || key;
  const categoryOptions = () => forumCategories()
    .filter(c => c.code !== 'notice' || (user()?.role==='admin'||user()?.permissions?.includes('forum.moderate')))
    .map(c => '<option value="' + escape(c.code) + '">' + escape(c.label) + '</option>').join('');
  const articleMeta = (author, time) => escape(author) + ' · ' + postDate.format(time);

  function submitDialog(formId, callback) {
    const form = $(formId);
    form.addEventListener('submit', async (event) => {
      event.preventDefault();
      const button = event.submitter;
      if (button?.disabled) return;
      if (button) button.disabled = true;
      message($('community-error'), '');
      try {
        await callback(Object.fromEntries(new FormData(form)));
      } catch (error) {
        if (form.isConnected) message($('community-error'), error.message);
      } finally {
        if (button) button.disabled = false;
      }
    });
  }
  const error = '<p class="status-message" id="community-error" role="alert" hidden></p>';

  function deleteContent(kind,id,postId) {
    const staff=(user()?.role==='admin'||user()?.permissions?.includes('forum.moderate'));
    showDialog(kind==='posts'?'删除帖子':'删除回复', '<form id="delete-content-form"><p>删除后将不再对读者展示，管理员可从内容回收站恢复。</p>' + (staff?'<label>处理原因<textarea name="reason" maxlength="200" required rows="3"></textarea></label>':'') + error + '<button class="primary danger">确认删除</button></form>');
    submitDialog('delete-content-form',async data=>{
      await api('forum/'+kind+'/'+id+'/delete',{reason:staff?data.reason:'作者自行删除'});
      closeDialog();toast('内容已删除');
      if(kind==='posts')location.hash='forum';else await render(postId);
    });
  }

  function postDialog() {
    if (!user()) return;
    showDialog('发帖',
      '<form id="forum-form"><label>版块<select name="category">' + categoryOptions() + '</select></label>' +
      '<label>标题<input name="title" maxlength="80" required></label>' +
      '<label>正文<textarea name="body" rows="5" maxlength="1500" required></textarea></label>' +
      ((user().role==='admin'||user().permissions?.includes('forum.moderate')) ? '<label id="notice-pin" class="check-line" hidden><input type="checkbox" name="pinned">置顶公告</label>' : '') +
      error + '<button class="primary">发布</button></form>');
    const picker = $('forum-form').elements.category;
    if (category && [...picker.options].some((entry) => entry.value === category)) picker.value = category;
    function syncPin() {
      if ($('notice-pin')) $('notice-pin').hidden = picker.value !== 'notice';
    }
    picker.addEventListener('change', syncPin);
    syncPin();
    submitDialog('forum-form', async (data) => {
      const post = await api('forum/posts', { ...data, pinned: data.pinned === 'on' });
      closeDialog();
      location.hash = 'forum/' + post.id;
      toast('帖子已发布');
    });
  }

  function report(postId, replyId) {
    if (!user()) return;
    showDialog(replyId ? '举报回复' : '举报帖子', '<form id="report-form"><label>举报说明<textarea name="reason" rows="4" maxlength="200" required></textarea></label>' +
      error + '<button class="primary">提交举报</button></form>');
    submitDialog('report-form', async ({ reason }) => {
      await api('forum/posts/' + postId + '/report', { reason, replyId });
      closeDialog();
      toast('举报已提交，管理员会处理');
    });
  }
  function reply(postId, parent) {
    if (!user()) return;
    const title = parent ? '回复评论' : '发表评论';
    const context = parent ? '<p class="record-meta">回复 ' + escape(parent.author) + '</p>' : '';
    showDialog(title, '<form id="reply-form">' + context +
      '<label>内容<textarea name="body" rows="5" maxlength="600" required></textarea></label>' +
      error + '<button class="primary">' + title + '</button></form>');
    const form = $('reply-form');
    submitDialog('reply-form', async ({ body }) => {
      const saved = await api('forum/posts/' + postId + '/reply', { body, parentReplyId: parent?.id });
      if (!form.isConnected || !$('dialog').open) return;
      closeDialog();
      if (lastPostId === postId && !$('forum').hidden) await render(postId, saved.id);
      toast(parent ? '回复已发表' : '评论已发表');
    });
  }

  function commentMarkup(item) {
    const parent = item.inReplyTo;
    let context = '';
    if (parent?.available) {
      context = `<blockquote class="forum-reply-context"><button class="quiet" type="button"
        data-jump-reply="${parent.id}" aria-label="查看 ${escape(parent.author)} 的原评论">回复 ${escape(parent.author)}</button>
        <p>${escape(parent.excerpt)}</p></blockquote>`;
    } else if (parent) context = '<p class="record-meta">原评论已不可见</p>';
    return `<article class="forum-answer" id="forum-comment-${item.id}" tabindex="-1"><p class="record-meta">${
      avatarMarkup({ name: item.author, avatar: item.avatar }, escape)
    }${articleMeta(item.author, item.createdAt)}</p>${context}<p class="user-content">${escape(item.body)}</p>
      <div class="actions"><button class="quiet" data-reply-to="${item.id}" type="button">回复</button>
      <button class="quiet" data-report-reply="${item.id}" type="button">举报</button>${item.canDelete ?
        `<button class="quiet danger-text" data-delete-reply="${item.id}" type="button">删除</button>` : ''}</div></article>`;
  }

  function controls(pageNumber, hasMore, onChange) {
    if (pageNumber <= 1 && !hasMore) return;
    $('forum-content').insertAdjacentHTML('beforeend', '<div class="forum-pages">' +
      (pageNumber > 1 ? '<button class="quiet" type="button" id="forum-prev">上一页</button>' : '') +
      (hasMore ? '<button class="quiet" type="button" id="forum-next">下一页</button>' : '') + '</div>');
    $('forum-prev')?.addEventListener('click', () => onChange(pageNumber - 1));
    $('forum-next')?.addEventListener('click', () => onChange(pageNumber + 1));
  }

  async function render(postId, anchor) {
    if (!user()) return;
    const request = ++loadId;
    const previousPostId = lastPostId;
    if (postId !== previousPostId) replyPage = 1;
    lastPostId = postId;
    const back = $('forum-back');
    back.hidden = !postId;
    if (postId && postId !== previousPostId) {
      clearTimeout(searchTimer);
      back.scrollIntoView({ block: 'start' });
      back.focus({ preventScroll: true });
    }
    $('forum-controls').hidden = Boolean(postId);
    $('forum-search-form').hidden = Boolean(postId);
    $('new-post').hidden = Boolean(postId);
    $('forum-content').innerHTML = skeleton('正在读取论坛');
    if (!$('forum-controls').children.length) $('forum-controls').innerHTML=[{code:'',label:'全部'},...forumCategories()].map(c=>`<button type="button" data-category="${escape(c.code)}" aria-pressed="false">${escape(c.label)}</button>`).join('');
    for (const tab of document.querySelectorAll('[data-category]')) {
      tab.setAttribute('aria-pressed', String(tab.dataset.category === category));
    }
    try {
      if (!postId) {
        const query = new URLSearchParams({ page: String(listPage) });
        if (category) query.set('category', category);
        const term=$('forum-search').value.trim();
        if(term)query.set('q',term);
        const result = await api('forum/posts?' + query);
        if (request !== loadId) return;
        $('forum-content').innerHTML = result.items.length ? result.items.map((post) =>
          '<article class="record forum-row"><div class="author-post">' + avatarMarkup({name:post.author,avatar:post.avatar},escape) + '<div><a class="forum-link" href="#forum/' + post.id + '">' + escape(post.title) + '</a>' +
          '<p>' + (post.isDemo?'<span class="demo-label">示例内容</span> ':'') + (post.pinned ? '置顶 · ' : '') + escape(name(post.category)) + ' · ' + articleMeta(post.author, post.createdAt) + '</p></div></div>' +
          '<span class="record-meta">' + post.replies + ' 条回复</span></article>').join('') :
          emptyState(term||category?'暂无匹配帖子':'这里还很安静',term?'试试其他关键词，或切换版块。':'分享一个想法，或发起你的第一场讨论。', '', 'discussion');
        controls(listPage, result.hasMore, (next) => { listPage = next; void render(); });
        if (previousPostId) {
          const postLink = $('forum-content').querySelector(`a[href="#forum/${previousPostId}"]`);
          (postLink ?? $('forum-title')).focus();
        }
        return;
      }
      const query = new URLSearchParams({ page: String(replyPage) });
      if (anchor != null) query.set('replyId', String(anchor));
      const result = await api('forum/posts/' + postId + '?' + query);
      if (request !== loadId) return;
      const { post, replies } = result;
      replyPage = result.page ?? replyPage;
      $('forum-content').innerHTML = '<div class="forum-detail"><p class="record-meta">' +
        avatarMarkup({name:post.author,avatar:post.avatar},escape) + escape(name(post.category)) + ' · ' + articleMeta(post.author, post.createdAt) + '</p>' + (post.isDemo?'<p class="example-note">示例内容 · 由系统演示账号提供，用于体验分类与讨论功能。</p>':'') + '<h2>' + escape(post.title) +
        '</h2><p class="user-content">' + escape(post.body) + '</p><div class="actions"><button class="quiet" id="forum-reply" type="button">评论帖子</button>' +
        '<button class="quiet" id="forum-report" type="button">举报</button>' + (post.canDelete ? '<button class="quiet danger-text" id="forum-delete" type="button">删除帖子</button>' : '') + '</div></div><div class="forum-replies"><h3>评论</h3>' +
        (replies.length ? replies.map(commentMarkup).join('') : '<p class="record-meta">暂无评论。</p>') + '</div>';
      $('forum-delete')?.addEventListener('click', () => deleteContent('posts',post.id));
      for (const button of $('forum-content').querySelectorAll('[data-delete-reply]')) button.addEventListener('click', () => deleteContent('replies',Number(button.dataset.deleteReply),post.id));
      $('forum-reply').addEventListener('click', () => reply(post.id));
      $('forum-report').addEventListener('click', () => report(post.id));
      const commentsById = new Map(replies.map(item => [String(item.id), item]));
      for (const button of $('forum-content').querySelectorAll('[data-reply-to]')) {
        button.addEventListener('click', () => reply(post.id, commentsById.get(button.dataset.replyTo)));
      }
      for (const button of $('forum-content').querySelectorAll('[data-jump-reply]')) {
        button.addEventListener('click', () => void render(post.id, Number(button.dataset.jumpReply)));
      }
      for (const button of $('forum-content').querySelectorAll('[data-report-reply]')) {
        button.addEventListener('click', () => report(post.id, Number(button.dataset.reportReply)));
      }
      controls(replyPage, result.hasMore, (next) => { replyPage = next; void render(postId); });
      if (anchor != null && !$('forum').hidden) {
        const target = $('forum-comment-' + anchor);
        target?.scrollIntoView({ block: 'nearest' });
        target?.focus({ preventScroll: true });
      }
    } catch (error) {
      if (request !== loadId) return;
      if (anchor != null && error.status === 404) {
        toast('该评论已不可见');
        await render(postId);
        return;
      }
      $('forum-content').innerHTML = '<p role="alert">' + escape(error.message) + '</p>' +
        '<button class="quiet" id="forum-retry" type="button">重试</button>';
      $('forum-retry').addEventListener('click', () => void render(postId, anchor));
    }
  }

  function feedback(bookingId) {
    showDialog('报告座位问题', '<p>这条反馈会和当前预约一起提交给值班管理员。</p><form id="feedback-form">' +
      '<label>问题类型<select name="category">' + Object.entries(feedbackLabels).map(([key, label]) => '<option value="' + key + '">' + label + '</option>').join('') +
      '</select></label><label>发生了什么<textarea name="body" rows="4" maxlength="600" required></textarea></label>' + error +
      '<button class="primary">提交反馈</button></form>');
    submitDialog('feedback-form', async (data) => {
      await api('feedback', { ...data, bookingId });
      closeDialog();
      toast('反馈已提交，可在「我的反馈」查看');
    });
  }

  async function feedbackList(staff) {
    showDialog(staff ? '预约反馈' : '我的反馈', '<p id="feedback-list">正在读取…</p>');
    const target = $('feedback-list');
    try {
      const items = await api(staff ? 'admin/feedback' : 'feedback');
      if (!target.isConnected) return;
      target.outerHTML = '<div id="feedback-list">' + (items.length ? items.map((item) =>
        '<article class="forum-answer"><p class="record-meta">' + escape(item.location) + ' · ' +
        feedbackLabels[item.category] + ' · ' + postDate.format(item.createdAt) + '</p><p class="user-content">' + escape(item.body) +
        '</p>' + (item.resolution ? '<p>值班答复：' + escape(item.resolution) + '</p>' :
          staff ? '<button class="quiet" data-resolve-feedback="' + item.id + '" type="button">回复并完成</button>' : '<p>待处理</p>') + '</article>'
      ).join('') : '<p>暂无反馈。</p>') + '</div>';
      for (const button of $('feedback-list').querySelectorAll('[data-resolve-feedback]')) {
        button.addEventListener('click', () => {
          showDialog('答复反馈', '<form id="resolve-feedback"><label>处理结果<textarea name="resolution" rows="4" maxlength="400" required></textarea></label>' +
            error + '<button class="primary">保存结果</button></form>');
          submitDialog('resolve-feedback', async (data) => {
            await api('admin/feedback/' + button.dataset.resolveFeedback, data);
            toast('已保存处理结果');
            await feedbackList(true);
          });
        });
      }
    } catch (error) {
      target.textContent = error.message;
    }
  }

  async function moderation() {
    showDialog('论坛举报', '<div id="moderation-list">正在读取…</div>');
    const target = $('moderation-list');
    try {
      const reports = await api('admin/forum-reports');
      if (!target.isConnected) return;
      target.innerHTML = reports.length ? reports.map((entry) =>
        '<article class="forum-answer"><p class="record-meta">' + (entry.replyId ? '回复' : '帖子') + ' · ' + escape(entry.title) +
        '</p><p class="user-content">' + escape(entry.content) + '</p><p>举报说明：' + escape(entry.reason) +
        '</p><div class="actions"><button class="quiet" data-decision="hide" data-report="' + entry.id + '" type="button">隐藏内容</button>' +
        '<button class="quiet" data-decision="dismiss" data-report="' + entry.id + '" type="button">驳回举报</button></div></article>').join('') :
        '<p>暂无待处理举报。</p>';
      for (const button of target.querySelectorAll('[data-report]')) {
        button.addEventListener('click', async () => {
          button.disabled = true;
          try {
            await api('admin/forum-reports/' + button.dataset.report, { decision: button.dataset.decision });
            await moderation();
          } catch (error) {
            toast(error.message);
            button.disabled = false;
          }
        });
      }
    } catch (error) {
      target.textContent = error.message;
    }
  }

  $('new-post').addEventListener('click', postDialog);
  $('forum-controls').addEventListener('click',event=>{
      const tab=event.target.closest('[data-category]');if(!tab)return;
      clearTimeout(searchTimer);
      category = tab.dataset.category;
      listPage = 1;
      void render();
  });
  function search(){clearTimeout(searchTimer);listPage=1;void render();}
  $('forum-search-form').addEventListener('submit',event=>{event.preventDefault();search();});
  $('forum-search').addEventListener('input',()=>{clearTimeout(searchTimer);searchTimer=setTimeout(search,250);});
  function clear() {
    clearTimeout(searchTimer);$('forum-search').value='';
    loadId++;
    category = '';
    listPage = 1;
    replyPage = 1;
    lastPostId = undefined;
    $('forum-content').replaceChildren();
  }

  return { render, clear, feedback, feedbackList, moderation };
}

