const byId = id => document.getElementById(id);
const examples = document.querySelectorAll('.examples button');
let searchVersion = 0;
let selectedPath = '';
let folderCount = 0;
let hasSearched = false;

async function api(path, body) {
  const response = await fetch(path, body === undefined ? {cache: 'no-store'} : {
    method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)
  });
  const data = await response.json();
  if (!response.ok) throw new Error(data.detail || '暂时无法完成此操作。');
  return data;
}

function element(tag, className, value) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (value) node.textContent = value;
  return node;
}

function showMessage(title, description, icon = false) {
  const message = byId('message');
  message.replaceChildren();
  if (icon) {
    const badge = element('div', 'empty-icon');
    badge.append(element('span', 'glass'));
    badge.setAttribute('aria-hidden', 'true');
    message.append(badge);
  }
  message.append(element('strong', '', title), element('p', '', description));
  message.hidden = false;
}

async function refreshFolders() {
  const {folders} = await api('/api/folders');
  folderCount = folders.length;
  byId('folders').replaceChildren(...folders.map(path => {
    const item = element('li', '', path);
    item.title = path;
    return item;
  }));
}

async function refreshStatus() {
  try {
    const state = await api('/api/status');
    byId('files').textContent = state.files;
    byId('records').textContent = state.records;
    byId('reindex').disabled = !folderCount || state.running;
    const progress = byId('progress');
    progress.hidden = !state.running;
    progress.max = state.total || 1;
    progress.value = state.completed;
    byId('status').textContent = state.running ? `正在索引 · ${state.completed} / ${state.total}` :
      state.errors.length ? '部分资料需要处理' : folderCount ? '索引已就绪' : '还没有添加资料夹';
    byId('current').textContent = state.current;
    const modelStatus = byId('model-status');
    const modelLabel = state.model.loaded ? '语义模型 · 已就绪' :
      `语义模型 · 未加载（${state.model.error || '首次编码时加载'}）`;
    if (modelStatus.textContent !== modelLabel) modelStatus.textContent = modelLabel;
    modelStatus.parentElement.classList.toggle('ready', state.model.loaded);
    const warnings = [...state.errors, ...state.warnings];
    byId('warning').hidden = !warnings.length;
    byId('warning').textContent = warnings.join(' ');
    if (!hasSearched && folderCount) {
      showMessage(state.running ? '正在整理你的资料' : '可以开始搜索了',
        state.running ? '索引完成后，资料会出现在搜索结果中。' : '输入一句描述，或点击上方的示例查询。', true);
    }
  } catch {
    byId('status').textContent = '暂时无法读取索引状态';
  } finally {
    setTimeout(refreshStatus, 1500);
  }
}

function folderError(message) {
  byId('folder-error').textContent = message;
  byId('folder-error').hidden = !message;
}

byId('folder-form').addEventListener('submit', async event => {
  event.preventDefault();
  const button = event.submitter;
  button.disabled = true;
  folderError('');
  try {
    await api('/api/folders', {path: byId('path').value});
    byId('path').value = '';
    await refreshFolders();
  } catch (error) {
    folderError(error.message);
  } finally {
    button.disabled = false;
  }
});
byId('reindex').addEventListener('click', async () => {
  folderError('');
  byId('reindex').disabled = true;
  try {
    await api('/api/index', {force: true});
  } catch (error) {
    folderError(error.message);
    byId('reindex').disabled = false;
  }
});

function card(result) {
  const article = element('article', 'card');
  const preview = element('div', 'preview', result.thumbnail ? '' : '文档');
  if (result.thumbnail) {
    const image = element('img');
    image.src = result.thumbnail;
    image.alt = '';
    image.loading = 'lazy';
    image.decoding = 'async';
    image.addEventListener('error', () => {
      image.remove();
      preview.append(document.createTextNode('预览不可用'));
    });
    preview.append(image);
  }
  const label = result.page == null ? result.kind :
    result.kind === 'PDF' ? `第 ${result.page} 页` : `第 ${result.page} 张幻灯片`;
  preview.append(element('span', 'badge', label));
  const body = element('div', 'card-content');
  const name = element('h3', 'card-title', result.name);
  name.style.margin = '0';
  const meta = element('div', 'card-meta');
  meta.append(element('span', '', result.modified), element('span', '', `相关度 ${Math.round(result.score * 100)}%`));
  const button = element('button', 'text-button location-button', '查看文件位置');
  button.type = 'button';
  button.addEventListener('click', async () => {
    selectedPath = result.path;
    byId('copy-status').textContent = '';
    byId('location-path').textContent = selectedPath;
    byId('location').showModal();
    try {
      const location = await api(`/api/files/${result.id}/location`);
      if (selectedPath === result.path) {
        selectedPath = location.path;
        byId('location-path').textContent = selectedPath;
      }
    } catch (error) {
      if (selectedPath === result.path) byId('copy-status').textContent = error.message;
    }
  });
  body.append(name, meta, element('p', 'snippet', result.snippet || '暂无文字片段。'));
  if (result.page != null && result.kind === 'PDF') {
    const pageLink = element('a', 'text-button location-button page-link', '打开此页');
    pageLink.href = `/api/files/${result.id}/pdf#page=${result.page}`;
    pageLink.target = '_blank';
    pageLink.rel = 'noopener';
    body.append(pageLink);
  } else if (result.page != null && result.thumbnail) {
    const pageButton = element('button', 'text-button location-button page-link', '查看此页');
    pageButton.type = 'button';
    pageButton.addEventListener('click', () => {
      byId('preview-title').textContent = label;
      byId('preview-image').src = result.thumbnail;
      byId('page-preview').showModal();
    });
    body.append(pageButton);
  }
  body.append(button);
  article.append(preview, body);
  return article;
}

byId('copy').addEventListener('click', async () => {
  try {
    await navigator.clipboard.writeText(selectedPath);
    byId('copy-status').textContent = '已复制';
  } catch {
    byId('copy-status').textContent = '请选中路径后手动复制。';
  }
});

async function runSearch() {
  const query = byId('query').value.trim();
  if (!query) return;
  const version = ++searchVersion;
  hasSearched = true;
  byId('grid').replaceChildren();
  byId('result-count').textContent = '';
  showMessage('正在查找资料…', '你可以继续修改搜索内容。');
  try {
    const {results} = await api('/api/search?q=' + encodeURIComponent(query));
    if (version !== searchVersion) return;
    if (!results.length) {
      showMessage('暂时没有找到匹配的资料', folderCount ?
        '试试更短的关键词，或确认资料夹已经完成索引。' : '请先添加一个资料夹，等索引完成后再搜索。', true);
      return;
    }
    byId('message').hidden = true;
    byId('result-count').textContent = `显示 ${results.length} 条`;
    byId('grid').replaceChildren(...results.map(card));
  } catch {
    if (version === searchVersion) showMessage('搜索暂时不可用', '请确认拾忆正在运行，然后重试。');
  }
}
byId('search-form').addEventListener('submit', event => {
  event.preventDefault();
  runSearch();
});
document.addEventListener('keydown', event => {
  if (event.key !== '/' || event.defaultPrevented || event.isComposing || event.repeat ||
      event.ctrlKey || event.metaKey || event.altKey ||
      event.target.isContentEditable || event.target.closest?.('input, textarea, select') ||
      document.querySelector('dialog[open]')) return;
  event.preventDefault();
  byId('query').focus();
});
examples.forEach(button => button.addEventListener('click', () => {
  byId('query').value = button.textContent;
  runSearch();
}));
refreshFolders().catch(() => folderError('暂时无法读取资料夹列表。')).finally(refreshStatus);
