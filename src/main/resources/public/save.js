'use strict';
// The page behind the browser button: saves the address given in ?url= and then closes.

const $ = id => document.getElementById(id);
const params = new URLSearchParams(location.search);
let saved = null;
let closeTimer = null;

async function post(path, method, json) {
  return fetch('api/' + path, { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(json) });
}

async function save() {
  const res = await post('items', 'POST', { url: params.get('url') || '', title: params.get('title') || '' });
  if (res.status === 401) {
    $('status').textContent = 'Log in to save';
    $('login-form').hidden = false;
    return;
  }
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    $('status').textContent = 'Not saved';
    $('detail').textContent = data.title || 'The request failed.';
    return;
  }
  saved = data;
  $('status').textContent = data.created ? 'Saved' : 'Already saved';
  $('detail').textContent = data.title || data.url;
  $('tag-form').hidden = false;
  closeTimer = setTimeout(() => window.close(), 4000);
}

$('login-form').addEventListener('submit', async e => {
  e.preventDefault();
  const res = await post('login', 'POST', { user: $('login-user').value.trim(), password: $('login-password').value });
  if (res.ok) {
    $('login-form').hidden = true;
    $('status').textContent = 'Saving…';
    save();
  } else {
    $('status').textContent = 'Wrong name or password';
  }
});

$('tag-input').addEventListener('focus', () => clearTimeout(closeTimer));
$('tag-form').addEventListener('submit', async e => {
  e.preventDefault();
  const tags = saved.tags.concat($('tag-input').value.split(','));
  await post('items/' + saved.id, 'PATCH', { tags });
  window.close();
});

save();
