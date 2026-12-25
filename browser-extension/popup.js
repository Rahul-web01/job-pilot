// JobPilot Autofill popup: pick the job, then fill this tab or every open job tab. The work itself runs in
// background.js, so you can close this popup; open it again to see how it's going.

const API = 'http://localhost:8080';
const HEADERS = { 'X-JobPilot': 'extension' };
const $ = id => document.getElementById(id);

let tab;
let hasPhoto = false;

async function api(path, options = {}) {
  const r = await fetch(API + path, { ...options, headers: { ...HEADERS, ...(options.headers || {}) } });
  if (!r.ok) throw new Error(`JobPilot answered ${r.status}`);
  return r;
}

function status(text, cls = '') {
  $('status').className = cls;
  $('status').textContent = text;
}

function opts() {
  return { useAi: $('useAi').checked, submit: $('submit').checked, tickConsent: $('consent').checked, hasPhoto, background: $('background').checked };
}

async function saveOpts() {
  await chrome.storage.local.set({ opts: { useAi: $('useAi').checked, submit: $('submit').checked, tickConsent: $('consent').checked, background: $('background').checked } });
  $('consentRow').hidden = !$('submit').checked;
}

function showLog(runLog = [], running = false) {
  const box = $('log');
  box.innerHTML = '';
  for (const e of runLog) {
    const li = document.createElement('li');
    li.textContent = e.line;
    li.className = e.cls || '';
    box.appendChild(li);
  }
  box.hidden = !runLog.length;
  box.scrollTop = box.scrollHeight;
  $('fill').disabled = $('all').disabled = $('queue').disabled = running;
  $('stop').hidden = !running;
}

async function init() {
  [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  let lookup;
  try {
    lookup = await (await api('/api/ext/jobs?url=' + encodeURIComponent(tab.url || ''))).json();
  } catch (e) {
    $('offline').hidden = false;
    return;
  }
  hasPhoto = lookup.hasPhoto;
  const remembered = (await chrome.runtime.sendMessage({ type: 'tabJob', tabId: tab.id })).jobId;
  const jobs = lookup.jobs.slice();
  if (lookup.match && !jobs.some(j => j.id === lookup.match.id)) jobs.unshift(lookup.match);
  const select = $('job');
  // a page JobPilot doesn't know: offer to add it as a new job (first, and picked, unless this tab is a known job)
  if (/^https?:/.test(tab.url || '') && !(tab.url || '').startsWith(API)) {
    const o = document.createElement('option');
    o.value = 'page';
    o.textContent = 'This page (add it as a new job)';
    select.appendChild(o);
  }
  for (const j of jobs) {
    const o = document.createElement('option');
    o.value = j.id;
    o.textContent = `${j.company}: ${j.title}`;
    select.appendChild(o);
  }
  const { lastJob, opts: saved } = await chrome.storage.local.get(['lastJob', 'opts']);
  const exact = lookup.exact && lookup.match ? lookup.match.id : null;
  const pageOption = [...select.options].some(o => o.value === 'page');
  select.value = String(exact || remembered || (pageOption ? 'page' : (lastJob || (jobs[0] && jobs[0].id) || '')));
  // the job this tab was added as may not be in the ready list (not tailored): "This page" finds it again by its address
  if (select.selectedIndex < 0 && pageOption) select.value = 'page';
  if (select.selectedIndex < 0 && select.options.length) select.selectedIndex = 0;
  select.onchange = () => chrome.storage.local.set({ lastJob: select.value });
  if (saved) {
    $('useAi').checked = saved.useAi !== false;
    $('submit').checked = !!saved.submit;
    $('consent').checked = !!saved.tickConsent;
    $('background').checked = saved.background !== false;
  }
  for (const id of ['useAi', 'submit', 'consent', 'background']) $(id).onchange = saveOpts;
  $('consentRow').hidden = !$('submit').checked;
  for (const id of ['ui', 'aiRow', 'submitRow', 'buttons', 'queueRow']) $(id).hidden = false;
  if (!exact && !remembered && select.value !== 'page') status('Check the job above is the one this form is for.', 'warn');

  const { runLog, running } = await chrome.storage.local.get(['runLog', 'running']);
  showLog(runLog, running);
  chrome.storage.onChanged.addListener(async () => {
    const s = await chrome.storage.local.get(['runLog', 'running']);
    showLog(s.runLog, s.running);
  });
}

$('fill').onclick = async () => {
  const sel = $('job');
  if (sel.value === 'page') {
    await chrome.runtime.sendMessage({ type: 'runPage', tabId: tab.id, opts: { ...opts(), background: false } });
    return;
  }
  const name = sel.options[sel.selectedIndex].textContent.split(':')[0];
  await chrome.runtime.sendMessage({ type: 'run', tabId: tab.id, jobId: sel.value, name, opts: { ...opts(), background: false } });
};

$('addLinks').onclick = async () => {
  const text = $('links').value;
  if (!/https?:\/\//.test(text)) { status('Paste at least one link that starts with http:// or https://.', 'warn'); return; }
  const res = await chrome.runtime.sendMessage({ type: 'links', text });
  const problems = (res.problems || []).join(' ');
  status(res.added ? `Added ${res.added} ${res.added === 1 ? 'job' : 'jobs'}. JobPilot tailors each one (a few minutes), `
    + 'then they are filled and submitted here in Chrome. Keep Chrome open.' + (problems ? ' ' + problems : '')
    : (problems || 'Nothing added.'), res.added ? 'ok' : 'warn');
  if (res.added) $('links').value = '';
};

$('queue').onclick = async () => {
  await chrome.runtime.sendMessage({ type: 'applyQueue', count: Number($('count').value) || 25, opts: opts() });
};

$('all').onclick = async () => {
  await chrome.runtime.sendMessage({ type: 'runAll', opts: opts() });
};

$('stop').onclick = async () => {
  await chrome.runtime.sendMessage({ type: 'stopAll' });
};

$('applied').onclick = async () => {
  try {
    await api(`/api/ext/jobs/${$('job').value}/applied`, { method: 'POST' });
    status('Marked Applied in JobPilot. Good luck!', 'ok');
  } catch (e) {
    status('Could not mark it: ' + e.message, 'bad');
  }
};

init();

// bring JobPilot's own (minimized) work window on screen
document.getElementById('showWork').addEventListener('click', async () => {
  const res = await chrome.runtime.sendMessage({ type: 'showWork' });
  if (res && res.ok) window.close();
  else document.getElementById('showWork').textContent = 'Nothing is running right now';
});
