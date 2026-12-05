'use strict';

const $ = id => document.getElementById(id);
const names = {system: '系统下载', aict: 'AICT 下载'};
const roots = [...document.querySelectorAll('[data-root]')];
const collator = new Intl.Collator('zh-CN', {numeric: true});
const date = new Intl.DateTimeFormat('zh-CN', {dateStyle: 'medium', timeStyle: 'short'});
const dialog = $('actions');
let root = 'system', parts = [], entries = [], revision = 0;
let loading = false, busy = false, ready = false, source, selected, action;

function status(message, error = false) {
  $('message').textContent = message;
  $('message').classList.toggle('error', error);
}

async function native(action, extra = {}, location = {root, parts}) {
  return phone.execute(source, {action, ...location, ...extra});
}

function size(bytes) {
  if (bytes < 1024) return bytes + ' B';
  const unit = Math.min(3, Math.floor(Math.log(bytes) / Math.log(1024)));
  return (bytes / 1024 ** unit).toFixed(1) + ' ' + ['', 'KB', 'MB', 'GB'][unit];
}

function render() {
  const query = $('search').value.trim().toLocaleLowerCase();
  const sort = $('sort').value;
  const filtered = entries.filter(entry => entry.name.toLocaleLowerCase().includes(query));
  filtered.sort((a, b) => Number(b.folder) - Number(a.folder)
    || (sort === 'recent' ? b.modified - a.modified : sort === 'size' ? b.bytes - a.bytes : 0)
    || collator.compare(a.name, b.name));
  $('files').replaceChildren();
  for (const entry of filtered) {
    const row = document.createElement('li');
    row.className = 'row';
    const control = document.createElement('button');
    control.type = 'button';
    control.className = 'file';
    const name = document.createElement('span');
    name.className = 'name';
    name.textContent = entry.name;
    const meta = document.createElement('span');
    meta.className = 'meta';
    meta.textContent = entry.folder ? '文件夹 ›' :
      [size(entry.bytes), entry.modified > 0 && date.format(entry.modified)].filter(Boolean).join(' · ');
    control.append(name, meta);
    control.onclick = async () => {
      if (entry.folder) {
        parts = [...parts, entry.name];
        navigate();
        return;
      }
      control.disabled = true;
      try { await native('open', {name: entry.name}); }
      catch (error) { status(error.message, true); }
      finally { control.disabled = false; }
    };
    row.append(control);
    if (!entry.folder) {
      const more = document.createElement('button');
      more.type = 'button';
      more.className = 'more';
      more.textContent = '⋯';
      more.setAttribute('aria-label', entry.name + '的操作');
      more.onclick = () => {
        selected = {entry, location: {root, parts: [...parts]}};
        $('selected-name').textContent = entry.name;
        setAction(null);
        dialog.showModal();
      };
      row.append(more);
    }
    $('files').append(row);
  }
  status(filtered.length ? filtered.length + ' 项' : query ? '没有匹配的文件' : '此目录为空');
}

async function load() {
  const current = ++revision;
  loading = true;
  entries = [];
  $('files').replaceChildren();
  $('back').hidden = !parts.length;
  $('location').textContent = [names[root], ...parts].join(' / ');
  for (const button of roots) button.setAttribute('aria-pressed', String(button.dataset.root === root));
  status('正在读取下载文件…');
  try {
    const result = await native('list');
    if (current !== revision) return;
    entries = result;
    render();
  } catch (error) {
    if (current === revision) status(error.message, true);
  } finally {
    if (current === revision) loading = false;
  }
}

function navigate() {
  $('search').value = '';
  load();
}

function setAction(mode) {
  action = mode;
  $('dialog-title').textContent = mode === 'rename' ? '重命名' : mode === 'delete' ? '删除文件' : '文件操作';
  $('rename-field').hidden = mode !== 'rename';
  $('rename-input').required = mode === 'rename';
  $('delete-note').hidden = mode !== 'delete';
  $('rename').hidden = $('delete').hidden = !!mode;
  $('confirm').hidden = !mode;
  $('confirm').textContent = mode === 'delete' ? '确认删除' : '保存名称';
  $('confirm').classList.toggle('danger', mode === 'delete');
  $('dialog-error').hidden = true;
  if (mode === 'rename') {
    $('rename-input').value = selected.entry.name;
    $('rename-input').focus();
    const end = selected.entry.name.lastIndexOf('.');
    $('rename-input').setSelectionRange(0, end > 0 ? end : selected.entry.name.length);
  }
}

for (const button of roots) button.onclick = () => {
  if (!ready || root === button.dataset.root) return;
  root = button.dataset.root;
  parts = [];
  navigate();
};
$('back').onclick = () => { parts = parts.slice(0, -1); navigate(); };
$('refresh').onclick = () => { if (ready) load(); };
$('search').oninput = $('sort').onchange = () => { if (ready && !loading && entries.length) render(); };
$('rename').onclick = () => setAction('rename');
$('delete').onclick = () => setAction('delete');
$('cancel').onclick = () => dialog.close();
dialog.oncancel = event => { if (busy) event.preventDefault(); };
$('action-form').onsubmit = async event => {
  event.preventDefault();
  if (busy || !action) return;
  busy = $('cancel').disabled = $('confirm').disabled = true;
  $('dialog-error').hidden = true;
  const {name, bytes, modified} = selected.entry;
  try {
    await native(action, {name, bytes, modified, newName: $('rename-input').value}, selected.location);
    dialog.close();
    await load();
  } catch (error) {
    $('dialog-error').textContent = error.message;
    $('dialog-error').hidden = false;
  } finally {
    busy = $('cancel').disabled = $('confirm').disabled = false;
  }
};

(async () => {
  if (!window.AICTNative || typeof window.phone?.execute !== 'function') {
    status('请在手机的 AICT 内置浏览器打开此页面。', true);
    return;
  }
  try {
    const response = await fetch('./native.js');
    if (!response.ok) throw Error('无法加载文件管理功能');
    source = await response.text();
    ready = true;
    await load();
  } catch (error) {
    status(error.message, true);
  }
})();
