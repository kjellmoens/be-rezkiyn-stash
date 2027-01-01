'use strict';
const api = globalThis.browser ?? globalThis.chrome;
const $ = id => document.getElementById(id);

api.storage.local.get(['server', 'token']).then(s => {
  $('server').value = s.server || '';
  $('token').value = s.token || '';
});

$('form').addEventListener('submit', async e => {
  e.preventDefault();
  let origin;
  try {
    origin = new URL($('server').value.trim());
  } catch (err) {
    $('result').textContent = 'This is not a valid address.';
    return;
  }
  const server = origin.href.replace(/\/+$/, '');
  const token = $('token').value.trim();
  // Ask for access to this one site only. The browser shows a question the first time.
  const granted = await api.permissions.request({ origins: [origin.origin + '/*'] });
  if (!granted) {
    $('result').textContent = 'Without access to this address the addon cannot save.';
    return;
  }
  await api.storage.local.set({ server, token });
  try {
    const res = await fetch(server + '/api/counts', {
      credentials: 'omit', headers: token ? { Authorization: 'Bearer ' + token } : {}
    });
    if (res.status === 401) $('result').textContent = 'Saved, but Stash refused the token.';
    else if (!res.ok) $('result').textContent = 'Saved, but Stash answered with status ' + res.status + '.';
    else $('result').textContent = 'It works. You have ' + (await res.json()).unread + ' links to read.';
  } catch (err) {
    $('result').textContent = 'Saved, but the address cannot be reached.';
  }
});
