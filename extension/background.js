'use strict';
// Stash browser addon: the toolbar button saves the page, the right-click menu saves a page or a link.
// It talks to POST /api/items of your Stash with the API token from the options page.

const api = globalThis.browser ?? globalThis.chrome;

api.runtime.onInstalled.addListener(() => {
  api.contextMenus.create({ id: 'save-page', title: 'Save this page to Stash', contexts: ['page'] });
  api.contextMenus.create({ id: 'save-link', title: 'Save this link to Stash', contexts: ['link'] });
  api.storage.local.get(['server']).then(s => { if (!s.server) api.runtime.openOptionsPage(); });
});

api.action.onClicked.addListener(tab => save(tab.url, tab.title, tab.id));

api.contextMenus.onClicked.addListener((info, tab) => {
  if (info.menuItemId === 'save-link') save(info.linkUrl, '', tab && tab.id);
  else save(info.pageUrl, tab ? tab.title : '', tab && tab.id);
});

async function save(url, title, tabId) {
  const { server, token } = await api.storage.local.get(['server', 'token']);
  if (!server) {
    api.runtime.openOptionsPage();
    return;
  }
  if (!/^https?:/i.test(url || '')) {
    badge(tabId, '!', '#a8402f', 'Only web pages can be saved');
    return;
  }
  badge(tabId, '…', '#66736b', 'Saving…');
  try {
    const headers = { 'Content-Type': 'application/json' };
    if (token) headers.Authorization = 'Bearer ' + token;
    const res = await fetch(server + '/api/items', {
      method: 'POST', headers, credentials: 'omit', body: JSON.stringify({ url, title: title || '' })
    });
    if (res.status === 401) throw new Error('Stash refused the token. Check the options.');
    if (!res.ok) throw new Error('Stash answered with status ' + res.status);
    const item = await res.json();
    badge(tabId, '✓', '#1f6f5c', item.created ? 'Saved to Stash' : 'Already in Stash');
  } catch (e) {
    badge(tabId, '!', '#a8402f', e.message || 'Could not reach Stash');
  }
}

function badge(tabId, text, color, title) {
  const target = tabId === undefined || tabId === null ? {} : { tabId };
  api.action.setBadgeText({ text, ...target });
  api.action.setBadgeBackgroundColor({ color, ...target });
  api.action.setTitle({ title, ...target });
}
