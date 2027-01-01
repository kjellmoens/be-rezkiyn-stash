'use strict';
// Stash front end: a list of saved links and a reader view. Routes live in the URL hash.

const $ = id => document.getElementById(id);
const PAGE = 30;
const state = { view: 'unread', tag: null, q: '', items: [], total: 0, reading: null };
let pollTimer = null;

function el(tag, attrs, ...children) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (k === 'class') e.className = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (v !== null && v !== undefined && v !== false) e.setAttribute(k, v);
  }
  for (const c of children) if (c !== null && c !== undefined) e.append(c);
  return e;
}

async function api(path, options = {}) {
  const init = { method: options.method || 'GET', headers: {} };
  if (options.json !== undefined) {
    init.headers['Content-Type'] = 'application/json';
    init.body = JSON.stringify(options.json);
  } else if (options.body !== undefined) {
    init.headers['Content-Type'] = 'text/plain';
    init.body = options.body;
  }
  const res = await fetch('api/' + path, init);
  if (res.status === 401 && path !== 'login' && path !== 'signup') {
    showLogin();
    throw new Error('Log in first');
  }
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.title || 'The request failed (' + res.status + ')');
  return data;
}

function notice(text, bad) {
  const n = $('notice');
  n.textContent = text;
  n.className = 'notice' + (bad ? ' bad' : '');
  n.hidden = false;
  clearTimeout(notice.timer);
  notice.timer = setTimeout(() => { n.hidden = true; }, 5000);
}

const minutes = words => words > 0 ? Math.max(1, Math.round(words / 220)) + ' min' : '';
const day = seconds => new Date(seconds * 1000).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' });

// --- list ------------------------------------------------------------------------------------

async function loadList(append) {
  const params = new URLSearchParams({ view: state.view, limit: PAGE, offset: append ? state.items.length : 0 });
  if (state.tag) params.set('tag', state.tag);
  if (state.q) params.set('q', state.q);
  const data = await api('items?' + params);
  state.items = append ? state.items.concat(data.items) : data.items;
  state.total = data.total;
  renderList();
  refreshSide();
}

function renderList() {
  const names = { unread: 'To read', favorites: 'Favourites', archive: 'Archive', all: 'Everything', dead: 'Dead links' };
  $('heading').textContent = (state.tag ? 'Tag: ' + state.tag : names[state.view]) + (state.q ? ' — search: ' + state.q : '');
  $('items').replaceChildren(...state.items.map(card));
  $('empty').hidden = state.items.length > 0;
  $('empty').textContent = state.q ? 'Nothing found.' : state.view === 'dead' ? 'No dead links.'
    : 'Nothing here yet. Paste a link above to save it.';
  $('more').hidden = state.items.length >= state.total;
  clearTimeout(pollTimer);
  if (state.items.some(i => i.fetchState === 'pending') && !state.reading) {
    pollTimer = setTimeout(() => refreshPending().catch(() => {}), 2500);
  }
}

// Asks again for the items that the server is still downloading.
async function refreshPending() {
  for (const item of state.items.filter(i => i.fetchState === 'pending').slice(0, 10)) {
    const fresh = await api('items/' + item.id);
    Object.assign(item, fresh);
  }
  renderList();
}

function card(item) {
  const title = item.title || item.url;
  const meta = [item.site || new URL(item.url).hostname, minutes(item.wordCount), day(item.addedAt)].filter(Boolean).join(' · ');
  const thumb = item.image
    ? el('a', { class: 'thumb', href: '#/read/' + item.id },
        el('img', { src: item.image, alt: '', loading: 'lazy', referrerpolicy: 'no-referrer',
          onerror: e => e.target.closest('.thumb').remove() }))
    : null;
  let status = null;
  if (item.fetchState === 'pending') status = el('p', { class: 'meta pending' }, 'Getting the article…');
  if (item.fetchState === 'failed') status = el('p', { class: 'meta error', title: item.fetchError }, 'Could not get the article.');
  if (item.fetchState === 'dead') status = el('p', { class: 'meta error', title: item.fetchError }, 'Dead link: the page is gone.');
  return el('div', { class: 'card' },
    thumb,
    el('div', { class: 'text' },
      el('h3', {}, el('a', { href: '#/read/' + item.id }, title)),
      el('p', { class: 'meta' }, meta),
      status,
      item.excerpt ? el('p', { class: 'excerpt' }, item.excerpt) : null,
      chips(item.tags)),
    el('div', { class: 'actions' },
      el('button', { class: 'fav' + (item.favorite ? ' on' : ''), title: 'Favourite',
        onclick: () => change(item, { favorite: !item.favorite }) }, item.favorite ? '★' : '☆'),
      el('button', { title: item.status === 'unread' ? 'Move to the archive' : 'Move back to the list',
        onclick: () => change(item, { status: item.status === 'unread' ? 'archived' : 'unread' }) },
        item.status === 'unread' ? 'Archive' : 'To read'),
      el('button', { title: 'Change the tags', onclick: () => editTags(item) }, 'Tags'),
      item.fetchState === 'dead' || item.fetchState === 'failed'
        ? el('button', { title: 'Download the article again', onclick: () => retry(item) }, 'Try again') : null,
      el('span', { class: 'spacer' }),
      el('a', { href: item.url, target: '_blank', rel: 'noopener noreferrer', title: 'Open the original page' }, '↗'),
      el('button', { class: 'del', title: 'Delete', onclick: () => remove(item) }, 'Delete')));
}

function chips(tags) {
  return el('div', { class: 'chips' }, ...tags.map(t => el('a', { href: '#/tag/' + encodeURIComponent(t) }, t)));
}

async function change(item, patch) {
  try {
    Object.assign(item, await api('items/' + item.id, { method: 'PATCH', json: patch }));
    if (state.reading) renderReader(); else await loadList(false);
  } catch (e) { notice(e.message, true); }
}

function editTags(item) {
  const answer = prompt('Tags, separated by commas:', item.tags.join(', '));
  if (answer !== null) change(item, { tags: answer.split(',') });
}

async function retry(item) {
  try {
    await api('items/' + item.id + '/refetch', { method: 'POST' });
    await loadList(false);
    notice('Trying again. When the page answers, the link goes back to its list.');
  } catch (e) { notice(e.message, true); }
}

async function remove(item) {
  if (!confirm('Delete "' + (item.title || item.url) + '"?')) return;
  try {
    await api('items/' + item.id, { method: 'DELETE' });
    await loadList(false);
  } catch (e) { notice(e.message, true); }
}

async function refreshSide() {
  const [counts, tags] = await Promise.all([api('counts'), api('tags')]);
  for (const key of ['unread', 'favorites', 'archive', 'dead']) $('count-' + key).textContent = counts[key] || '';
  $('tags').replaceChildren(...tags.map(t =>
    el('a', { href: '#/tag/' + encodeURIComponent(t.tag), class: state.tag === t.tag ? 'on' : '' }, t.tag, el('span', {}, t.count))));
  for (const a of $('nav').querySelectorAll('a')) a.classList.toggle('on', !state.tag && a.dataset.view === state.view);
}

// --- reader ----------------------------------------------------------------------------------

const THEMES = ['light', 'sepia', 'dark'];

function applyReaderSettings() {
  const theme = localStorage.getItem('stash-theme') || 'light';
  $('reader').className = theme === 'light' ? '' : theme;
  $('reader').style.setProperty('--r-size', (localStorage.getItem('stash-size') || '1.15') + 'rem');
}

function renderReader() {
  const item = state.reading;
  $('r-title').textContent = item.title || item.url;
  $('r-meta').textContent = [item.site, item.author, minutes(item.wordCount), 'saved ' + day(item.addedAt)].filter(Boolean).join(' · ');
  $('r-tags').replaceChildren(...chips(item.tags).children);
  $('r-fav').textContent = item.favorite ? '★ Favourite' : '☆ Favourite';
  $('r-archive').textContent = item.status === 'unread' ? 'Archive' : 'To read';
  $('r-original').href = item.url;
  const body = $('r-body');
  if (item.content) {
    body.innerHTML = item.content;   // sanitised by the server (Extractor)
    for (const a of body.querySelectorAll('a')) a.target = '_blank';
  } else {
    const text = item.fetchState === 'pending' ? 'The article is still being downloaded. Try again in a moment.'
      : item.fetchState === 'failed' ? 'The article could not be downloaded. ' + item.fetchError
      : item.fetchState === 'dead' ? 'This link is dead. ' + item.fetchError
      : 'There is no article text for this link.';
    body.replaceChildren(el('p', {}, text),
      el('p', {}, el('button', { onclick: refetch }, 'Download again')));
  }
}

async function refetch() {
  await api('items/' + state.reading.id + '/refetch', { method: 'POST' });
  setTimeout(() => openReader(state.reading.id), 3000);
}

async function openReader(id) {
  try {
    state.reading = await api('items/' + id);
  } catch (e) { location.hash = '#/list'; return; }
  $('app').hidden = true;
  $('reader').hidden = false;
  applyReaderSettings();
  renderReader();
  window.scrollTo(0, 0);
}

// --- routing ---------------------------------------------------------------------------------

async function route() {
  const parts = location.hash.replace(/^#\/?/, '').split('/');
  if (parts[0] === 'read' && parts[1]) return openReader(parts[1]);
  state.reading = null;
  $('reader').hidden = true;
  $('app').hidden = false;
  state.tag = parts[0] === 'tag' && parts[1] ? decodeURIComponent(parts[1]) : null;
  state.view = { favorites: 'favorites', archive: 'archive', all: 'all', tag: 'all', dead: 'dead' }[parts[0]] || 'unread';
  try { await loadList(false); } catch (e) { /* the login dialog is open */ }
}

// --- login, tools ----------------------------------------------------------------------------

let signingUp = false;

async function showLogin() {
  if ($('login').open) return;
  $('login').showModal();
  try {
    const session = await (await fetch('api/session')).json();
    $('signup-line').hidden = !session.signup;
  } catch (e) { /* the login still works without this */ }
}

function setSigningUp(on) {
  signingUp = on;
  $('login-title').textContent = on ? 'Make an account' : 'Stash';
  $('login-submit').textContent = on ? 'Make the account' : 'Log in';
  $('signup-toggle').textContent = on ? 'I have an account' : 'Make an account';
  $('login-password').autocomplete = on ? 'new-password' : 'current-password';
  $('login-error').hidden = true;
}
$('signup-toggle').addEventListener('click', e => { e.preventDefault(); setSigningUp(!signingUp); });

$('login-form').addEventListener('submit', async e => {
  e.preventDefault();
  try {
    await api(signingUp ? 'signup' : 'login',
      { method: 'POST', json: { user: $('login-user').value.trim(), password: $('login-password').value } });
    $('login-password').value = '';
    $('login-error').hidden = true;
    $('login').close();
    route();
  } catch (err) {
    $('login-error').textContent = signingUp ? err.message : 'Wrong name or password.';
    $('login-error').hidden = false;
  }
});
$('login').addEventListener('cancel', e => e.preventDefault());

$('add').addEventListener('submit', async e => {
  e.preventDefault();
  const url = $('add-url').value.trim();
  if (!url) return;
  try {
    const item = await api('items', { method: 'POST', json: { url } });
    $('add-url').value = '';
    notice(item.created ? 'Saved.' : 'You saved this link before. It is back in your list.');
    if (location.hash !== '#/list') location.hash = '#/list'; else await loadList(false);
  } catch (err) { notice(err.message, true); }
});

let searchTimer = null;
$('search').addEventListener('input', () => {
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => { state.q = $('search').value.trim(); loadList(false).catch(() => {}); }, 250);
});
$('more').addEventListener('click', () => loadList(true));

$('r-back').addEventListener('click', () => { if (history.length > 1) history.back(); else location.hash = '#/list'; });
$('r-fav').addEventListener('click', () => change(state.reading, { favorite: !state.reading.favorite }));
$('r-archive').addEventListener('click', () => change(state.reading, { status: state.reading.status === 'unread' ? 'archived' : 'unread' }));
$('r-theme').addEventListener('click', () => {
  const now = localStorage.getItem('stash-theme') || 'light';
  localStorage.setItem('stash-theme', THEMES[(THEMES.indexOf(now) + 1) % THEMES.length]);
  applyReaderSettings();
});
function resize(step) {
  const size = Math.min(1.8, Math.max(0.9, parseFloat(localStorage.getItem('stash-size') || '1.15') + step));
  localStorage.setItem('stash-size', size.toFixed(2));
  applyReaderSettings();
}
$('r-smaller').addEventListener('click', () => resize(-0.1));
$('r-bigger').addEventListener('click', () => resize(0.1));

$('tools-open').addEventListener('click', () => {
  const base = location.origin + location.pathname.replace(/[^/]*$/, '');
  $('bookmarklet').href = "javascript:(function(){window.open('" + base + "save.html?url='+encodeURIComponent(location.href)"
    + "+'&title='+encodeURIComponent(document.title),'stash','width=440,height=280')})()";
  $('import-result').textContent = '';
  $('tools').showModal();
  loadAccount().catch(err => notice(err.message, true));
});

// --- account, tags by themselves, users --------------------------------------------------------

let account = null;

function showAccount(a) {
  account = a;
  $('account-name').textContent = a.name + (a.admin ? ' (administrator)' : '');
  $('account-token').value = a.token;
  $('password-old').hidden = !a.hasPassword;
  $('facets').value = a.facets;
  $('model-url').value = a.model.url;
  $('model-name').value = a.model.model;
  $('model-key').value = '';
  $('model-key').placeholder = a.model.keySet ? 'API key (saved, ends in ' + a.model.keyEnd + ')' : 'API key';
  $('model-preset').value = '';
  $('model-preset').dataset.provider = a.model.provider;
  $('model-note').textContent = a.model.url ? 'Your own model gives the tags: ' + a.model.model + '.'
    : a.serverModel ? 'The model of this Stash gives the tags. You can also use a model of your own.'
    : 'This Stash has no language model. The list works when you fill in a model of your own below.';
  $('model-box').open = !a.serverModel && !a.model.url;
}

async function loadAccount() {
  for (const id of ['facets-result', 'model-result', 'password-result', 'users-result', 'models-result']) $(id).textContent = '';
  await loadModels();
  showAccount(await api('account'));
  $('users-box').hidden = !account.admin;
  if (account.admin) await loadUsers();
}

async function loadUsers() {
  const users = await api('users');
  $('users').replaceChildren(...users.map(u => el('p', { class: 'row' },
    el('span', {}, u.name + (u.admin ? ' (administrator)' : '') + ' — ' + u.links + ' links'),
    el('span', { class: 'spacer' }),
    el('button', { class: 'quiet', onclick: () => resetPassword(u) }, 'New password'),
    u.name === account.name ? null : el('button', { class: 'quiet del', onclick: () => deleteUser(u) }, 'Delete'))));
}

async function resetPassword(u) {
  const password = prompt('New password for ' + u.name + ' (8 characters or more):');
  if (!password) return;
  try {
    await api('users/' + u.id, { method: 'PATCH', json: { password } });
    $('users-result').textContent = u.name + ' has a new password and is logged out everywhere.';
  } catch (e) { $('users-result').textContent = e.message; }
}

async function deleteUser(u) {
  if (!confirm('Delete ' + u.name + ' with all ' + u.links + ' links? This cannot be undone.')) return;
  try {
    await api('users/' + u.id, { method: 'DELETE' });
    await loadUsers();
  } catch (e) { $('users-result').textContent = e.message; }
}

$('user-form').addEventListener('submit', async e => {
  e.preventDefault();
  try {
    await api('users', { method: 'POST', json: { name: $('user-name').value, password: $('user-password').value } });
    $('user-name').value = $('user-password').value = '';
    $('users-result').textContent = 'Added.';
    await loadUsers();
  } catch (err) { $('users-result').textContent = err.message; }
});

$('facets-save').addEventListener('click', async () => {
  try {
    showAccount(await api('account', { method: 'PATCH', json: { facets: $('facets').value } }));
    $('facets-result').textContent = 'Saved. New links get a tag, and the older ones follow in the background.';
  } catch (e) { $('facets-result').textContent = e.message; }
});

// The services and their models come from the server (GET api/models), where the list is kept in the database.
let services = [];

function showModels(list) {
  services = list.services || [];
  $('model-preset').replaceChildren(el('option', { value: '' }, 'Choose a service…'),
    ...services.map((s, i) => el('option', { value: String(i) }, s.name)));
  $('models-json').value = JSON.stringify(list, null, 2);
  // The service that is saved shows as chosen, with its models in the list.
  const at = services.findIndex(s => s.url && s.url === $('model-url').value);
  $('model-preset').value = at < 0 ? '' : String(at);
  $('model-names').replaceChildren(...(at < 0 ? [] : services[at].models).map(m => el('option', { value: m })));
}

async function loadModels() {
  try { showModels(await api('models')); } catch (e) { /* the fields still work by hand */ }
}

$('model-preset').addEventListener('change', () => {
  if ($('model-preset').value === '') return;
  const s = services[Number($('model-preset').value)];
  $('model-preset').dataset.provider = s.provider;
  $('model-url').value = s.url;
  $('model-names').replaceChildren(...s.models.map(m => el('option', { value: m })));
  if (!s.models.includes($('model-name').value)) $('model-name').value = s.models[0] || '';
});

$('models-save').addEventListener('click', async () => {
  try {
    showModels(await api('models', { method: 'PUT', json: JSON.parse($('models-json').value) }));
    $('models-result').textContent = 'Saved.';
  } catch (e) { $('models-result').textContent = e.message; }
});
$('models-reset').addEventListener('click', async () => {
  try { showModels(await api('models', { method: 'DELETE' })); $('models-result').textContent = 'The first list is back.'; }
  catch (e) { $('models-result').textContent = e.message; }
});

async function saveModel(extra) {
  const model = { provider: $('model-preset').dataset.provider || 'openai', url: $('model-url').value.trim(),
    model: $('model-name').value.trim(), key: $('model-key').value, ...extra };
  showAccount(await api('account', { method: 'PATCH', json: { model } }));
}
$('model-save').addEventListener('click', async () => {
  try { await saveModel({}); $('model-result').textContent = 'Saved.'; } catch (e) { $('model-result').textContent = e.message; }
});
$('model-clear').addEventListener('click', async () => {
  try { await saveModel({ clear: true }); $('model-result').textContent = 'Removed.'; } catch (e) { $('model-result').textContent = e.message; }
});
$('model-test').addEventListener('click', async () => {
  try {
    await saveModel({});
    $('model-result').textContent = 'Asking the model…';
    $('model-result').textContent = (await api('account/model/test', { method: 'POST' })).detail;
  } catch (e) { $('model-result').textContent = e.message; }
});

$('token-copy').addEventListener('click', async () => {
  await navigator.clipboard.writeText($('account-token').value);
  notice('The token is copied.');
});
$('token-new').addEventListener('click', async () => {
  if (!confirm('Make a new token? The addon and the apps that use the old one stop working until you give them the new one.')) return;
  showAccount(await api('account/token', { method: 'POST' }));
});
$('password-form').addEventListener('submit', async e => {
  e.preventDefault();
  try {
    showAccount(await api('account', { method: 'PATCH',
      json: { oldPassword: $('password-old').value, password: $('password-new').value } }));
    $('password-old').value = $('password-new').value = '';
    $('password-result').textContent = 'Changed. Your other browsers and phones are logged out.';
  } catch (err) { $('password-result').textContent = err.message; }
});
$('bookmarklet').addEventListener('click', e => e.preventDefault());
$('tools-close').addEventListener('click', () => $('tools').close());
$('logout').addEventListener('click', async () => {
  await api('logout', { method: 'POST' });
  $('tools').close();
  location.reload();
});
$('import-file').addEventListener('change', async e => {
  let imported = 0, skipped = 0;
  try {
    for (const file of e.target.files) {
      $('import-result').textContent = 'Reading ' + file.name + '…';
      const result = await api('import', { method: 'POST', body: await file.text() });
      imported += result.imported;
      skipped += result.skipped;
    }
    $('import-result').textContent = imported + ' links added, ' + skipped + ' skipped (already saved or not valid). '
      + 'The articles are downloaded in the background.';
    loadList(false);
  } catch (err) { $('import-result').textContent = err.message; }
  e.target.value = '';
});

window.addEventListener('hashchange', route);
route();

// The version of Stash, from version.txt, shown under Tools.
fetch('version.txt').then(r => r.ok ? r.text() : '').then(v => { if (v.trim()) $('version').textContent = 'Stash version ' + v.trim(); }).catch(() => {});
