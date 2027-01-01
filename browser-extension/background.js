// JobPilot Autofill, background part: remembers which job each tab is for, and fills (and, if you turned it on,
// submits) applications, one tab at a time. Progress goes to chrome.storage so the popup can show it.
importScripts('page-scripts.js');

const API = 'http://localhost:8080';
const HEADERS = { 'X-JobPilot': 'extension' };
const sleep = ms => new Promise(r => setTimeout(r, ms));

async function api(path, options = {}) {
  const r = await fetch(API + path, { signal: AbortSignal.timeout(60000), ...options, headers: { ...HEADERS, ...(options.headers || {}) } });
  if (!r.ok) throw new Error(`JobPilot answered ${r.status}`);
  return r;
}

// ---- which job is each tab for --------------------------------------------------------------------------------

async function tabJobs() {
  return (await chrome.storage.session.get('tabJobs')).tabJobs || {};
}

/** Storage updates that read, change and write the same key run one at a time, or parallel tabs lose entries. */
let storageChain = Promise.resolve();
function serial(fn) {
  const next = storageChain.then(fn, fn);
  storageChain = next.catch(() => {});
  return next;
}

function setTabJob(tabId, jobId) {
  return serial(async () => {
    const all = await tabJobs();
    if (jobId == null) delete all[tabId]; else all[tabId] = jobId;
    await chrome.storage.session.set({ tabJobs: all });
  });
}

async function lookup(url) {
  return (await api('/api/ext/jobs?url=' + encodeURIComponent(url || ''))).json();
}

/** A tab opened a job JobPilot knows: remember it, and keep it while the tab moves on to the company's form. */
chrome.tabs.onUpdated.addListener(async (tabId, change) => {
  if (!change.url || !/^https?:/.test(change.url)) return;
  try {
    const l = await lookup(change.url);
    if (l.exact && l.match) await setTabJob(tabId, l.match.id);
  } catch (e) { /* JobPilot not running */ }
});

/** "Apply" opened the form in a new tab: it belongs to the same job. */
chrome.tabs.onCreated.addListener(async tab => {
  if (tab.openerTabId == null) return;
  const all = await tabJobs();
  if (all[tab.openerTabId] != null) await setTabJob(tab.id, all[tab.openerTabId]);
});

chrome.tabs.onRemoved.addListener(tabId => setTabJob(tabId, null));
chrome.tabs.onUpdated.addListener((tabId, change) => { if (change.url && ourTabs.has(tabId)) rememberWorkUrl(change.url); });

// ---- progress log -------------------------------------------------------------------------------------------

async function log(line, cls = '') {
  try { await api('/api/ext/log', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ line }) }); } catch (e) { /* JobPilot not running */ }
  await serial(async () => {
    const { runLog = [] } = await chrome.storage.local.get('runLog');
    runLog.push({ line, cls, at: Date.now() });
    await chrome.storage.local.set({ runLog: runLog.slice(-60) });
  });
}

// ---- one tab ------------------------------------------------------------------------------------------------

async function waitForLoad(tabId, timeout = 20000) {
  const end = Date.now() + timeout;
  await sleep(800);
  while (Date.now() < end) {
    const t = await Promise.race([chrome.tabs.get(tabId), sleep(5000).then(() => ({ status: 'loading' }))]);
    if (t.status === 'complete') { await sleep(1500); return; }
    await sleep(500);
  }
}

/**
 * Runs func in the tab's frames one by one. (Asking for all frames at once fails for the whole page as soon as
 * one frame is off limits, like a blank or a reCAPTCHA frame, and real forms nearly always have one.)
 */
async function inPage(tabId, func, args = [], allFrames = true) {
  let frameIds = [0];
  if (allFrames) {
    try { frameIds = (await chrome.webNavigation.getAllFrames({ tabId }) || []).map(f => f.frameId); } catch (e) { /* main frame only */ }
    if (!frameIds.length) frameIds = [0];
  }
  const out = [];
  for (const frameId of frameIds) {
    try {
      // a frame that never answers (a frozen background page) must not hang the whole run: 20 s at most
      const [r] = await Promise.race([chrome.scripting.executeScript({ target: { tabId, frameIds: [frameId] }, func, args }),
        sleep(20000).then(() => { throw new Error('frame did not answer'); })]);
      if (r) out.push(r);
    } catch (e) { /* a frame we may not touch: skip it */ }
  }
  return out;
}

/** A bot check is showing: give it up to 30 s to pass by itself (it usually does in your own Chrome). */
async function waitOutChallenge(tabId, s) {
  for (let i = 0; i < 10 && s.challenge; i++) {
    await sleep(3000);
    await waitForLoad(tabId, 10000);
    s = await state(tabId, false);
  }
  return s;
}

/** How many real, labelled questions the page shows (a site's search box doesn't count). */
async function formSize(tabId) {
  let n = 0;
  for (const r of await inPage(tabId, readFields)) n += (r.result || []).filter(f => f.kind !== 'file').length;
  return n;
}

async function state(tabId, successBefore) {
  const res = await inPage(tabId, pageState, [successBefore]);
  const s = { said: '', textLen: 0, success: false, successText: false, urlDone: false, errors: [], challenge: false, login: false, fields: 0, url: '' };
  for (const r of res) {
    const v = r.result;
    if (!v) continue;
    s.success ||= v.success; s.successText ||= v.successText; s.urlDone ||= v.urlDone; s.challenge ||= v.challenge; s.login ||= v.login; if (!s.said && v.said) s.said = v.said; s.textLen += v.textLen || 0; if (!s.url) s.url = v.url;
    s.errors.push(...v.errors); s.fields += v.fields;
  }
  return s;
}

async function toBase64(response) {
  const buf = new Uint8Array(await response.arrayBuffer());
  let s = '';
  for (let i = 0; i < buf.length; i += 0x8000) s += String.fromCharCode.apply(null, buf.subarray(i, i + 0x8000));
  return btoa(s);
}

async function file(jobId, kind) {
  try {
    const r = await api(`/api/ext/jobs/${jobId}/files/${kind}`);
    const cd = r.headers.get('Content-Disposition') || '';
    const name = (cd.match(/filename="?([^";]+)"?/) || [])[1] || kind;
    return { name, type: r.headers.get('Content-Type') || 'application/octet-stream', data: await toBase64(r) };
  } catch (e) {
    return null;
  }
}

/** Reads and fills the form in the tab once. */
async function fillOnce(tabId, jobId, opts, files) {
  if (/myworkday(jobs|site)\.com/i.test((await chrome.tabs.get(tabId)).url || '')) { try {
    const w = (await inPage(tabId, workdayPrepare, [], false)).map(r => r.result).find(Boolean);
    if (w && w.hear && await workdaySource(tabId, 'Workday')) w.hear = null;
    await workdayWork(tabId);
    await workdayPickList(tabId, 'phone device type', '^(mobile|cell|mobile phone|cellular)$');
    if (w && w.hear) await log(`Workday "How did you hear" box not picked. Options shown: ${w.options || 'none'}. Box: ${w.hear}`, 'warn');
  } catch (e) { /* carry on */ } }
  const frames = await inPage(tabId, readFields);
  const all = [];
  for (const f of frames) for (const field of (f.result || [])) all.push({ frameId: f.frameId, ...field });
  const questions = all.filter(f => f.kind !== 'file' && f.kind !== 'captcha');
  const report = { found: all.length, filled: 0, attached: [], ai: [], needs: [], blocking: 0, ticked: [] };
  if (!all.length) return report;
  const answers = questions.length ? await (await api(`/api/ext/jobs/${jobId}/answers`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ useAi: opts.useAi, fields: questions.map(q => ({ label: q.label, kind: q.kind, required: q.required, options: q.options })) }),
  })).json() : [];
  report.qa = questions.map((q, i) => `${(q.label || '?').slice(0, 90)} [${q.kind}${q.options && q.options.length ? ': ' + q.options.slice(0, 6).join('/') : ''}] → ${answers[i] ? (answers[i].answer || '').slice(0, 40) + ' (' + answers[i].kind + ')' : 'none'}`);
  const byKey = new Map();
  questions.forEach((q, i) => byKey.set(q.frameId + ':' + q.key, answers[i]));
  for (const frameId of new Set(all.map(f => f.frameId))) {
    const plan = all.filter(f => f.frameId === frameId).map(f => ({ ...f, answer: byKey.get(frameId + ':' + f.key) || null }));
    const [res] = await chrome.scripting.executeScript({
      target: { tabId, frameIds: [frameId] }, func: fillFields, args: [plan, files, opts] }).catch(() => [{}]);
    const r = (res && res.result) || {};
    report.filled += r.filled || 0;
    report.blocking += r.blocking || 0;
    for (const k of ['attached', 'ai', 'needs', 'ticked']) report[k].push(...(r[k] || []));
  }
  return report;
}

/**
 * Fills the application in this tab; with opts.submit, also presses Submit when nothing required is left,
 * and marks the job Applied once the site confirms it. Returns 'applied', 'filled' or 'needs-you'.
 */
let lastTab = null;
/** Background mode: the tab you were on stays in front while job tabs work behind it. */
let backgroundRun = false;
let yourTab = null;
const ourTabs = new Set();

// ---- JobPilot works in its own minimized window, so your Chrome window never fills with its tabs -------------------
let workWindowId = null;
let starterTab = null;
async function workWindow() {
  if (workWindowId == null) workWindowId = (await chrome.storage.session.get('workWindowId')).workWindowId ?? null;
  if (workWindowId != null) { try { await chrome.windows.get(workWindowId); return workWindowId; } catch (e) { workWindowId = null; } }
  // made as a normal window first, then minimized once it is on screen: a window created minimized is never drawn on
  // Wayland, so it could never be opened (GNOME counts it on the dock but can't show it)
  const w = await chrome.windows.create({ url: 'about:blank', focused: false, state: 'normal' });
  workWindowId = w.id;
  await sleep(1500);
  try { await chrome.windows.update(w.id, { state: 'minimized' }); } catch (e) { /* fine */ }
  starterTab = w.tabs && w.tabs[0] ? w.tabs[0].id : null;
  await chrome.storage.session.set({ workWindowId });
  await ensureYourWindow();
  return workWindowId;
}
/**
 * A window that starts minimized never appears on Wayland, so if it is Chrome's only window, clicking Chrome's icon
 * shows nothing. Whenever that could happen (start-up, a new work window), make sure you have a normal window of your own.
 */
async function ensureYourWindow() {
  try {
    const yours = (await chrome.windows.getAll({ windowTypes: ['normal'] })).filter(w => w.id !== workWindowId);
    if (!yours.length) await chrome.windows.create({ focused: true, state: 'maximized' });
  } catch (e) { /* fine */ }
}
chrome.runtime.onStartup.addListener(() => setTimeout(ensureYourWindow, 8000));
/** Work windows made by older versions (created minimized, so never drawn): closed, so no window is stuck out of reach. */
async function closeStuckWorkWindows() {
  try {
    const { workUrls = [] } = await chrome.storage.local.get('workUrls');
    const known = new Set(workUrls);
    const saved = (await chrome.storage.session.get('workWindowId')).workWindowId;
    for (const w of await chrome.windows.getAll({ populate: true, windowTypes: ['normal'] })) {
      if (w.state !== 'minimized') continue;
      const onlyWork = (w.tabs || []).every(t => known.has(t.url) || known.has(t.pendingUrl) || /^(about:blank|chrome:\/\/newtab)/.test(t.url || t.pendingUrl || ''));
      if (w.id === saved || onlyWork) { try { await chrome.windows.remove(w.id); } catch (e) { /* gone */ } }
    }
    workWindowId = null;
    await chrome.storage.session.remove('workWindowId');
    await ensureYourWindow();
  } catch (e) { /* fine */ }
}
chrome.runtime.onInstalled.addListener(() => closeStuckWorkWindows());
/** A tab for JobPilot's own work, in its minimized window. Its address is remembered so Chrome can't reopen it later. */
async function workTab(url) {
  let t;
  try { t = await chrome.tabs.create({ windowId: await workWindow(), url, active: false }); }
  catch (e) { t = await chrome.tabs.create({ url, active: false }); }
  ourTabs.add(t.id);
  // the work window is minimized once, when it's made; after that it's never minimized again, so when you open it
  // (Chrome's window list) it stays open. (On Wayland Chrome can't tell whether you're looking at a window.)
  if (starterTab != null) { try { await chrome.tabs.remove(starterTab); } catch (e) { /* gone */ } starterTab = null; }
  rememberWorkUrl(url);
  return t;
}
function rememberWorkUrl(url) {
  if (!url || url === 'about:blank') return Promise.resolve();
  return serial(async () => {
    const { workUrls = [] } = await chrome.storage.local.get('workUrls');
    if (!workUrls.includes(url)) await chrome.storage.local.set({ workUrls: [...workUrls, url].slice(-400) });
  });
}
/** When Chrome starts it reopens last time's tabs: close the ones that were JobPilot's work, not yours. */
async function closeLeftoverWork() {
  const { workUrls = [] } = await chrome.storage.local.get('workUrls');
  const known = new Set(workUrls);
  let closed = 0;
  for (const t of await chrome.tabs.query({})) {
    if (known.has(t.url) || known.has(t.pendingUrl)) { try { await chrome.tabs.remove(t.id); closed++; } catch (e) { /* gone */ } }
  }
  await chrome.storage.local.set({ workUrls: [] });
  if (closed) await log(`Chrome reopened ${closed} of my old tabs at start-up: closed them. My work runs in a minimized window.`);
}

/**
 * You opened Chrome (clicked its icon) while JobPilot's minimized work window was the only window: Chrome brings that
 * one up instead of a window of yours. Give you a normal window of your own right away, and put the work window back.
 */
chrome.windows.onFocusChanged.addListener(async id => {
  try {
    if (workWindowId == null || id !== workWindowId) return;
    const yours = (await chrome.windows.getAll({ windowTypes: ['normal'] })).filter(w => w.id !== workWindowId);
    if (yours.length) return; // you have a window of your own and chose this one to watch: leave it open for you
    // no window of yours (Chrome's icon brought up the hidden work window): open a normal one for you, behind which
    // the work window stays available from Chrome's window list
    await chrome.windows.create({ focused: true, state: 'maximized' });
  } catch (e) { /* fine */ }
});
// Chrome's icon clicked with no window of yours open, while the work window exists: same thing

/** JobPilot works in its own minimized window, so it never switches your tabs: you stay free to use Chrome. */
async function keepYourTabInFront() { /* nothing: your tabs are yours */ }

// a site that opens its form in a new tab makes Chrome jump to it: during a background run, jump back
chrome.tabs.onCreated.addListener(tab => {
  if (backgroundRun && tab.openerTabId != null && ourTabs.has(tab.openerTabId)) {
    ourTabs.add(tab.id);
    setTimeout(keepYourTabInFront, 300);
    // a form that opens a new window: move its tab into JobPilot's minimized window, or minimize that window
    setTimeout(async () => {
      try {
        if (workWindowId == null || tab.windowId === workWindowId) return;
        const opener = await chrome.tabs.get(tab.openerTabId).catch(() => null);
        if (opener && opener.windowId !== workWindowId) return; // a tab of yours
        try { await chrome.tabs.move(tab.id, { windowId: workWindowId, index: -1 }); }
        catch (e) { const w = await chrome.windows.get(tab.windowId, { populate: true }); if (w.tabs.every(x => ourTabs.has(x.id))) await chrome.windows.update(tab.windowId, { state: 'minimized' }); }
      } catch (e) { /* gone */ }
    }, 200);
  }
});

async function runTab(tabId, jobId, opts, name) {
  lastTab = tabId;
  lastTabOf.set(jobId, tabId);
  const keepAlive = setInterval(() => chrome.runtime.getPlatformInfo(), 20000);
  try {
    if (!opts.background) await chrome.tabs.update(tabId, { active: true });
    // sites that only draw their form while the page is visible (Wellfound's animated pop-up): a small window of
    // their own, opened behind yours without taking focus, counts as visible; your own window stays in front
    try {
      const u = (await chrome.tabs.get(tabId)).url || (await chrome.tabs.get(tabId)).pendingUrl || '';
      if (opts.background && /wellfound\.com/.test(u)) {
        // stays in JobPilot's minimized window: nothing pops up in front of you
      }
    } catch (e) { /* stay where it is */ }
    await waitForLoad(tabId);
    const files = {
      resume: await file(jobId, 'resume'),
      cover: await file(jobId, 'cover-letter'),
      photo: opts.hasPhoto ? await file(jobId, 'photo') : null,
    };
    let s = await state(tabId, false);
    // a page that is still building itself (or about to show a bot check): give it a few seconds
    for (let i = 0; i < 6 && !s.challenge && s.fields < 2 && (s.textLen < 200 || i < 3); i++) { await sleep(2000); s = await state(tabId, false); }
    s = await waitOutChallenge(tabId, s);
    if (s.challenge) { await log(`${name}: a "verify you are human" check is showing. Do it, then run again.`, 'warn'); return 'needs-you'; }
    // already sent earlier (Wellfound shows "Applied" on the job): record it
    if (/wellfound\.com|shine\.com|apna\.co/.test(s.url || '') && /Applied/.test(s.said || '')) {
      await api(`/api/ext/jobs/${jobId}/applied`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ evidence: s.said, url: s.url }) });
      await log(`${name}: ${s.said}. Marked Applied in JobPilot.`, 'ok');
      return 'applied';
    }
    if (s.login) { await log(`${name}: this site needs your own account first (Workday and similar sites make every applicant sign up). Create it or sign in yourself in this tab, then press "Do this tab" again and I'll fill the rest. [${(await chrome.tabs.get(tabId)).url}]`, 'warn'); return 'login'; }
    // a LinkedIn / Naukri job page: always its Apply button first (the site's own search box isn't the form)
    const boardJobPage = async () => /linkedin\.com\/jobs\/view|naukri\.com\/job-listings|wellfound\.com\/jobs\/|shine\.com\/jobs\/|apna\.co\/job\/|jobs\.workable\.com\/view\/|himalayas\.app\/companies\/[^/]+\/jobs\//.test((await chrome.tabs.get(tabId)).url || '');
    let retriedError = false, ibmTried = 0;
    for (let tries = 0; ((await formSize(tabId)) < 2 || (tries === 0 && await boardJobPage())) && tries < (/careers\.ibm\.com/.test((await chrome.tabs.get(tabId)).url || '') ? 8 : 4); tries++) {
      const before = new Set((await chrome.tabs.query({})).map(t => t.id));
      // "Apply on company site" usually opens a pop-up, which Chrome blocks when no person clicked: catch the address
      // the page wanted to open (kept for this site across its next page), so the tab can go there itself
      try {
        await chrome.scripting.executeScript({ target: { tabId }, world: 'MAIN', func: () => {
          const keep = u => { try { const url = new URL(u, location.href).href; sessionStorage.setItem('jobpilotOpen', url); document.documentElement.dataset.jobpilotOpen = url; } catch (e) { /* ignore */ } };
          const original = window.open;
          window.open = function (u, ...rest) { if (u) keep(u); const w = original.call(window, u, ...rest); return w; };
        } });
      } catch (e) { /* page we may not touch */ }
      let pressed = null;
      try { const c = (await inPage(tabId, dismissCookies, [], false)).map(r => r.result).find(Boolean); if (c) { await log(`${name}: pressed "${c}" on the cookie notice.`); await sleep(1000); } } catch (e) { /* none */ }
      // Wellfound opens its form only on a real click: made through Chrome's debugging interface (a bar shows briefly)
      if (/wellfound\.com/.test((await chrome.tabs.get(tabId)).url || '')) pressed = await realClickApply(tabId);
      // Workday's application pages (/apply/...) are the form itself: pressing "Apply" again there starts over
      // (after "Continue Application" the address ends in plain /apply)
      const onWorkdayForm = /myworkday(jobs|site)\.com\/.*\/apply(\/|\?|$)/i.test((await chrome.tabs.get(tabId)).url || '');
      if (onWorkdayForm) {
        // the "Start Your Application" box can show on the /apply address itself: its "Apply Manually" opens the form
        const manual = await readOne(tabId, () => {
          const b = [...document.querySelectorAll('a, button, [role=button]')].find(el => /^apply manually$/i.test((el.innerText || el.textContent || '').trim()) && el.getBoundingClientRect().width > 0);
          if (!b) return null; b.click(); return true;
        }, []);
        if (manual) {
          await log(`${name}: pressed "Apply Manually".`);
          for (let w = 0; w < 15; w++) { await sleep(2000); if ((await formSize(tabId)) >= 2 || (await state(tabId, false)).login) break; }
          const s2 = await state(tabId, false);
          if (s2.login) { await log(`${name}: this site needs your own account first (Workday and similar sites make every applicant sign up). Create it or sign in yourself in this tab, then press "Do this tab" again and I'll fill the rest. [${s2.url}]`, 'warn'); return 'login'; }
        }
        // a page your saved draft already filled has few empty boxes but its own "Save and Continue": that's the form
        const stepButton = () => readOne(tabId, () => [...document.querySelectorAll('button')].some(b => b.getBoundingClientRect().width > 0 && /^(save and continue|next|submit|review)$/i.test((b.innerText || '').trim())), []);
        for (let w = 0; w < 10 && (await formSize(tabId)) < 2 && !(await stepButton()); w++) await sleep(2000);
        if ((await formSize(tabId)) >= 2 || await stepButton()) break;
        const seen = await readOne(tabId, () => [...document.querySelectorAll('input,textarea,select')].map(e => `${e.tagName.toLowerCase()}:${e.type}:${e.getAttribute('data-automation-id') || e.id}:${e.getBoundingClientRect().width > 0 ? 'shown' : 'hidden'}`).slice(0, 25).join(' '), []);
        await log(`${name}: Workday form shows no boxes I can fill. Boxes on the page: ${seen || 'none'} [${(await chrome.tabs.get(tabId)).url}]`, 'warn');
        return 'needs-you';
      }
      // IBM: after "Apply now", a page asking how to apply (From Device / Copy & Paste / Without Resume)
      if (!pressed && ibmTried < 8 && /careers\.ibm\.com\/.*(ApplicationMethods|JobApplication)/i.test((await chrome.tabs.get(tabId)).url || '')) {
        // From Device once; if the page is still here, Without Resume (the form asks for the resume later)
        const how = await readOne(tabId, ibmApplicationMethod, [ibmTried++ ? null : files.resume], 60000);
        if (how) { pressed = how; await log(`${name}: chose "${how}".`); await sleep(5000); await waitForLoad(tabId, 20000); continue; }
      }
      if (!pressed) pressed = (await inPage(tabId, clickApply, [], false)).map(r => r.result).find(Boolean);
      for (let w = 0; !pressed && w < 6; w++) { // a page still drawing its buttons
        await sleep(3000);
        pressed = (await inPage(tabId, clickApply, [], false)).map(r => r.result).find(Boolean);
      }
      if (!pressed && !retriedError) { // the site's own error page ("Something went wrong · Try again"): reload once
        const err = (await inPage(tabId, () => /something went wrong|try again|went wrong/i.test((document.body && document.body.innerText || '').slice(0, 2000)), [], false)).map(r => r.result).find(Boolean);
        if (err) {
          retriedError = true;
          await log(`${name}: the site showed an error page; reloading it once.`);
          await sleep(5000);
          await chrome.tabs.reload(tabId);
          await waitForLoad(tabId, 25000);
          await sleep(4000);
          pressed = (await inPage(tabId, clickApply, [], false)).map(r => r.result).find(Boolean);
          for (let w = 0; !pressed && w < 4; w++) { await sleep(3000); pressed = (await inPage(tabId, clickApply, [], false)).map(r => r.result).find(Boolean); }
        }
      }
      if (!pressed) {
        // the Apply button itself sent the application (Naukri's company-site link can apply through Naukri)
        // the tab's own address only: a job page's text ("we'll be in touch") or a frame inside it proves nothing
        const url = (await chrome.tabs.get(tabId)).url || '';
        if (/naukri\.com\/myapply\/showAcp/.test(url) && /multiApplyResp=.*(%22|")\d+(%22|"):20[02]/i.test(url)) {
          const done = { said: '' };
          await api(`/api/ext/jobs/${jobId}/applied`, { method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ evidence: done.said || 'The site showed its "application sent" page.', url }) });
          await log(`${name}: SUBMITTED (the site's "application sent" page). Marked Applied in JobPilot.`, 'ok');
          return 'applied';
        }
      }
      if (!pressed) { await log(`${name}: no application form or Apply button found on this page. [${(await chrome.tabs.get(tabId)).url}]`, 'warn'); return 'needs-you'; }
      await log(`${name}: pressed "${pressed}".`);
      // a form that slides in takes a few seconds: wait for it before pressing again (a second press can close it)
      for (let k = 0; k < 4; k++) { await sleep(2000); if ((await formSize(tabId)) >= 2) break; }
      // Workday: "Apply" opens a "Start Your Application" box; its "Apply Manually" leads to the form (or to sign-in
      // when you're signed out). Without this press there's never a form, and every Workday job looked signed out.
      if (/myworkdayjobs\.com|myworkdaysite\.com/i.test((await chrome.tabs.get(tabId)).url || '')) {
        for (let k = 0; k < 4; k++) {
          const manual = await readOne(tabId, () => {
            const b = [...document.querySelectorAll('a, button, [role=button]')].find(el => /^apply manually$/i.test((el.innerText || el.textContent || '').trim()) && el.getBoundingClientRect().width > 0);
            if (!b) return null; b.click(); return 'Apply Manually';
          }, []);
          if (manual) {
            await log(`${name}: pressed "Apply Manually".`);
            // Workday draws its form a while after the address changes: wait for it (or for its sign-in page)
            for (let w = 0; w < 15; w++) { await sleep(2000); if ((await formSize(tabId)) >= 2 || (await state(tabId, false)).login) break; }
            break;
          }
          await sleep(2000);
        }
      }
      // one-click sites (Shine, Apna): the press itself applies, and the button turns into "Applied"
      if (/shine\.com|apna\.co/.test((await chrome.tabs.get(tabId)).url || '')) {
        const done = await state(tabId, false);
        if (done && done.success) {
          await api(`/api/ext/jobs/${jobId}/applied`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ evidence: done.said || 'Applied', url: done.url }) });
          await log(`${name}: applied (${done.said || 'the site shows Applied'}).`, 'ok');
          return 'applied';
        }
      }
      if (/real click/.test(pressed) && await readOne(tabId, () => [...document.querySelectorAll('textarea')].some(t => t.getBoundingClientRect().width > 0), [])) break;
      // the pop-up was blocked (no new tab): go to the address it wanted, in this tab
      if (!(await chrome.tabs.query({})).some(t => !before.has(t.id))) {
        const wanted = await readOne(tabId, () => document.documentElement.dataset.jobpilotOpen || sessionStorage.getItem('jobpilotOpen'), []);
        if (wanted && /^https?:/.test(wanted)) {
          await readOne(tabId, () => sessionStorage.removeItem('jobpilotOpen'), []);
          await chrome.tabs.update(tabId, { url: wanted });
          await log(`${name}: going to the company's site: ${wanted.slice(0, 120)}`);
          await waitForLoad(tabId);
        }
      }
      // "Apply" often opens the company's own form in a new tab: carry on there
      const fresh = (await chrome.tabs.query({})).filter(t => !before.has(t.id));
      const mine = fresh.filter(t => t.openerTabId === tabId);
      const here = (await chrome.tabs.get(tabId)).windowId;
      // a new tab elsewhere is yours (opened by you meanwhile), not the job's form
      const opened = mine.length ? mine : fresh.filter(t => !ourTabs.has(t.id) && t.openerTabId == null && t.windowId === here);
      if (opened.length) {
        const next = opened[opened.length - 1];
        await setTabJob(next.id, jobId);
        tabId = next.id;
        lastTab = tabId;
        lastTabOf.set(jobId, tabId);
        ourTabs.add(tabId);
        if (opts.background) await keepYourTabInFront(); else await chrome.tabs.update(tabId, { active: true });
        await log(`${name}: the form opened in a new tab, carrying on there.`);
      }
      await waitForLoad(tabId);
      s = await waitOutChallenge(tabId, await state(tabId, false));
      if (s.challenge) { await log(`${name}: a "verify you are human" check is showing. Do it, then press "Do this tab". [${s.url}]`, 'warn'); return 'needs-you'; }
      if (s.login) { await log(`${name}: this site needs your own account first (Workday and similar sites make every applicant sign up). Create it or sign in yourself in this tab, then press "Do this tab" again and I'll fill the rest. [${s.url}]`, 'warn'); return 'login'; }
    }
    // a job board's date can be a re-listing date: on a Manatal page, ask JobPilot how old the posting really is
    const here = (await chrome.tabs.get(tabId)).url || '';
    // the company's own hiring site: JobPilot adds the company so its other jobs get searched too
    api('/api/ext/discover', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ url: here }) }).catch(() => {});
    if (!opts.yourChoice && /careers-page\.com\/[^/]+\/job\//.test(here)) {
      try {
        const age = await (await api(`/api/ext/jobs/${jobId}/posting-age?url=${encodeURIComponent(here)}`)).json();
        if (age.tooOld) {
          await log(`${name}: this posting is about ${age.days} days old (older than you want). Marked Skipped in JobPilot.`, 'warn');
          return 'skipped';
        }
      } catch (e) { /* can't tell: carry on */ }
    }
    let place = opts.yourChoice ? null : (await inPage(tabId, skippedPlace, [opts.skipPlaces || []], false)).map(r => r.result).find(Boolean);
    if (place && opts.paidEnough) place = null; // pays enough to be worth that place
    if (place) {
      try { await api(`/api/ext/jobs/${jobId}/skip`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ reason: `The company's page says ${place}.` }) }); } catch (e) { /* ignore */ }
      await log(`${name}: the company's page says ${place}, a place you skip. Marked Skipped in JobPilot.`, 'warn');
      return 'skipped';
    }
    let fixedOnce = false, phoneFixed = false, retrying = false, workdayWaited = false;
    let noteWritten = false;
    if (/wellfound\.com/.test((await chrome.tabs.get(tabId)).url || '')) noteWritten = await writeNote(tabId, jobId, name);
    // Workday applications run over up to 7 pages (sign-in, information, experience, questions, disclosures, identity, review)
    const maxSteps = /myworkday(jobs|site)\.com/i.test((await chrome.tabs.get(tabId)).url || '') ? 9 : 6;
    for (let step = 1; step <= maxSteps; step++) {
      // files only on the first page: attaching again would make some sites read the resume again and reset the form
      // Workday asks for the resume on its second or third page: attach it wherever its upload box is still empty
      const workdayUpload = step > 1 && await readOne(tabId, () => /myworkday(jobs|site)\.com$/.test(location.hostname)
        && !!document.querySelector('input[type=file]') && !document.querySelector('[data-automation-id="file-upload-successful"], [data-automation-id="file-upload-item"], [data-automation-id="fileUploadedItem"]'), []);
      let r = await fillOnce(tabId, jobId, opts, step === 1 || workdayUpload ? files : {});
      if (r.attached.length) {
        // some sites (SmartRecruiters) read the resume and re-fill the form themselves, emptying boxes we had typed:
        // let them finish, then fill again whatever is empty now (no files this time, or they'd read it again)
        await sleep(7000);
        const again = await fillOnce(tabId, jobId, opts, {});
        if (again.found) r = { ...again, filled: r.filled + again.filled, attached: r.attached, ticked: [...r.ticked, ...again.ticked] };
      }
      // a Workday page with every box already filled (your saved draft) and its own "Save and Continue": go on
      if (!r.found && /myworkday(jobs|site)\.com\/.*\/apply(\/|\?|$)/i.test((await chrome.tabs.get(tabId)).url || '') && !(await state(tabId, false)).login
        && await readOne(tabId, () => [...document.querySelectorAll('button')].some(b => b.getBoundingClientRect().width > 0 && /^(save and continue|next|submit)$/i.test((b.innerText || '').trim())), [])) r.found = 1;
      if (!r.found) {
        const here = (await chrome.tabs.get(tabId)).url || '';
        // Workday, Taleo, SuccessFactors and Oracle hiring sites show no form until you have an account with that
        // company: that's a sign-in, so its jobs wait and you're told once, instead of every job failing
        if (/myworkdayjobs\.com|myworkdaysite\.com|taleo\.net|successfactors\.(com|eu)|oraclecloud\.com/i.test(here) || SIGN_IN_PAGE.test(here)) {
          await log(`${name}: this company's hiring site needs your own account first. [${here}]`, 'warn');
          return 'login';
        }
        await log(`${name}: no form fields found. [${here}]`, 'warn');
        return 'needs-you';
      }
      const now = await state(tabId, false);
      if (now.login) { await log(`${name}: this site needs your own account first (Workday and similar sites make every applicant sign up). Create it or sign in yourself in this tab, then press "Do this tab" again and I'll fill the rest. [${(await chrome.tabs.get(tabId)).url}]`, 'warn'); return 'login'; }
      // a Workday page your saved draft already filled (or that the Workday steps just typed) is done: go on to its next page
      // (IBM's application steps keep what you entered too)
      const prefilled = /myworkday(jobs|site)\.com|careers\.ibm\.com\/.*JobApplication/i.test((await chrome.tabs.get(tabId)).url || '');
      if (!r.filled && !r.attached.length && !noteWritten && !retrying && !prefilled) {
        const here = (await chrome.tabs.get(tabId)).url || '';
        // the Apply button led to the company's sign-in page (IBMid, Google, Microsoft, Workday...): that's an account
        // to make once, so the company's jobs wait and you're told once, instead of each job failing
        if (SIGN_IN_PAGE.test(here)) {
          await log(`${name}: Apply leads to a sign-in page. [${here}]`, 'warn');
          return 'login';
        }
        await log(`${name}: found a form but nothing to fill, so I left it alone. [${here}]`, 'warn');
        if (r.qa && r.qa.length) await log(`${name}: its questions: ${r.qa.slice(0, 8).join(' | ')}`, 'warn');
        return 'needs-you';
      }
      retrying = false;
      let line = `${name}: filled ${r.filled}` + (r.attached.length ? `, attached ${r.attached.join(' + ')}` : '');
      if (r.ticked.length) line += `, ticked: ${r.ticked.join('; ')}`;
      await log(line + '.');
      if (r.attached.includes('photo')) { await sleep(2000); await inPage(tabId, confirmDialogs); await sleep(1500); }
      if (!opts.submit) {
        if (r.needs.length) await log(`${name} still needs you: ${[...new Set(r.needs)].join('; ')}`, 'warn');
        return 'filled';
      }
      if (r.blocking) {
        await log(`${name}: not submitted. Needs you: ${[...new Set(r.needs)].join('; ')}`, 'warn');
        // list them on the Profile page: answer once there and this job (and others asking the same) is tried again
        try { await api(`/api/ext/jobs/${jobId}/questions`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ questions: [...new Set(r.needs)] }) }); } catch (e) { /* older JobPilot */ }
        return 'needs-you';
      }
      const before = await state(tabId, false);
      const pressed = (await inPage(tabId, pressSubmit, [], false)).map(x => x.result).find(Boolean);
      // Workday's page still loading (no boxes yet, "Save and Continue" greyed out): wait for it, then fill this step again
      if (!pressed && !workdayWaited && /myworkday(jobs|site)\.com/i.test((await chrome.tabs.get(tabId)).url || '')) {
        workdayWaited = true;
        for (let w = 0; w < 12; w++) {
          await sleep(2500);
          const ready = await readOne(tabId, () => [...document.querySelectorAll('button')].some(b => /^save and continue$|^submit$|^next$/i.test((b.innerText || '').trim()) && !b.disabled && b.getAttribute('aria-disabled') !== 'true'), []);
          if (ready) break;
        }
        retrying = true;
        step--;
        continue;
      }
      if (!pressed) {
        await log(`${name}: filled, but I couldn't find its Submit button. Press it yourself.`, 'warn');
        if (r.qa && r.qa.length) await log(`${name}: its questions: ${r.qa.filter(q => !/\(PROFILE\)$/.test(q)).slice(0, 10).join(' | ')}`, 'warn');
        const d = (await inPage(tabId, submitDiagnostics)).map(x => x.result).filter(Boolean);
        for (const x of d) await log(`${name} (diagnosis) buttons: ${x.buttons.join(' | ')} || invalid: ${x.invalid.join(' | ')}`);
        await sleep(1500);
        return 'needs-you';
      }
      await log(`${name}: pressed "${pressed.pressed}".`);
      await sleep(4000);
      await waitForLoad(tabId, 15000);
      let after = await state(tabId, before.successText);
      for (let i = 0; i < 4 && !after.success && !after.urlDone && !after.challenge && !after.errors.length; i++) {
        await sleep(2500);
        after = await state(tabId, before.successText);
      }
      if (after.success || after.urlDone) {
        const url = (await chrome.tabs.get(tabId)).url;
        await snap(tabId, name + ' CONFIRMED');
        await api(`/api/ext/jobs/${jobId}/applied`, { method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ evidence: after.said || 'The page address shows the application was completed.', url }) });
        await log(`${name}: the site said: "${(after.said || '').slice(0, 140)}"`, 'ok');
        await log(`${name}: SUBMITTED. Marked Applied in JobPilot.`, 'ok');
        return 'applied';
      }
      if (after.challenge) { await log(`${name}: the site wants a human check before it accepts. Do it and press Submit, then "I submitted it".`, 'warn'); return 'needs-you'; }
      if (after.errors.length) {
        await log(`${name}: the site refused: ${after.errors.join(' | ')}`, 'warn');
        // "not a valid phone number": many forms have their own +91 box and want just the 10 digits
        if (!phoneFixed && /phone|mobile/i.test(after.errors.join(' '))) {
          phoneFixed = true;
          const n = (await inPage(tabId, tenDigitPhone, [], false)).map(x => x.result).find(Boolean);
          if (n) { await log(`${name}: wrote the phone as 10 digits; trying again.`); await sleep(1500); retrying = true; continue; }
        }
        // once per form: fill what it just asked for (an entry it opened, a box it now marks required), save, go on
        if (!fixedOnce) {
          fixedOnce = true;
          const again = await fillOnce(tabId, jobId, opts, {});
          if (again.filled && !again.blocking) {
            const saved = (await inPage(tabId, pressSaveInline, [], false)).map(x => x.result).find(Boolean);
            await log(`${name}: filled ${again.filled} more${saved ? `, pressed "${saved}"` : ''}; trying again.`);
            await sleep(2000);
            retrying = true;
            continue;
          }
        }
        return 'needs-you';
      }
      if (pressed.final && /submit|send|apply|finish|complete/i.test(pressed.pressed) && after.fields === 0 && !/verify|code|otp|email/i.test(after.url || '')) {
        await snap(tabId, name + ' CONFIRMED');
        await api(`/api/ext/jobs/${jobId}/applied`, { method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ evidence: 'The form went away after Submit and the site showed no error (no thank-you message).', url: (await chrome.tabs.get(tabId)).url }) });
        await log(`${name}: the form went away after Submit, so it looks sent. Marked Applied (check your email to be sure).`, 'ok');
        return 'applied';
      }
      // a multi-step form moved to its next page: fill that one too
    }
    await log(`${name}: too many steps; finish it yourself.`, 'warn');
    return 'needs-you';
  } catch (e) {
    await log(`${name}: stopped: ${e.message}`, 'bad');
    return 'needs-you';
  } finally {
    clearInterval(keepAlive);
  }
}

// ---- messages from the popup --------------------------------------------------------------------------------

let running = false;
// a fresh start (Chrome opened, extension reloaded) means no run is going on, whatever an earlier one left behind
chrome.storage.local.set({ running: false });

async function runMany(items, opts) {
  if (running) { await log('Already working, wait for it to finish.', 'warn'); return; }
  running = true;
  await chrome.storage.local.set({ running: true });
  const tally = { applied: 0, filled: 0, 'needs-you': 0, skipped: 0 };
  try {
    for (const it of items) {
      const r = await runTab(it.tabId, it.jobId, opts, it.name);
      tally[r === 'login' ? 'needs-you' : r] = (tally[r === 'login' ? 'needs-you' : r] || 0) + 1;
    }
    await log(`Done: ${tally.applied} submitted, ${tally.filled} filled, ${tally['needs-you']} need you.`, tally['needs-you'] ? 'warn' : 'ok');
  } finally {
    running = false;
    await chrome.storage.local.set({ running: false });
  }
}

/** Jobs worth applying to right now: India or worldwide, not Bangalore/Mumbai, not senior, best first. */
function suitable(j, skip) {
  const loc = j.location || '', title = j.title || '';
  // the places on your Profile's skip list (unless this job pays enough to be worth it)
  if ((skip || []).some(p => p && loc.toLowerCase().includes(p.toLowerCase())) && !j.paidEnoughThere) return false;
  if (!/india|worldwide/i.test(loc)) return false;
  if (/senior|staff|\blead\b|principal|architect|manager|\bonly\b|\b([5-9]|1[0-9])\s*(\+|-|to)\s*\d*\s*(years|yrs)/i.test(title)) return false;
  if (/sihamco/i.test(j.company || '')) return false; // Riyadh, needs a passport
  return true;
}

/** A picture of a stuck tab, plus its buttons, sent to JobPilot so the problem can be looked at later. */
async function snap(tabId, name) {
  // a locked screen makes Chrome's screenshot wait forever: give it 10 s, then go on without it
  return Promise.race([snapNow(tabId, name), sleep(10000)]);
}

async function snapNow(tabId, name) {
  try {
    if (!/CONFIRMED$/.test(name)) {
      const seen = (await inPage(tabId, visibleButtons, [], false)).map(r => r.result).find(Boolean) || [];
      await log(`${name} buttons on that page: ${seen.join(' | ')}`);
    }
  } catch (e) { /* ignore */ }
  try {
    const t = await chrome.tabs.get(tabId);
    if (!t.active) {
      if (backgroundRun) return; // working in the background: no screenshot (Chrome can only picture the tab in front)
      await chrome.tabs.update(tabId, { active: true });
    }
    await sleep(800);
    const data = await chrome.tabs.captureVisibleTab(t.windowId, { format: 'jpeg', quality: 60 });
    const [r] = await chrome.scripting.executeScript({ target: { tabId }, func: () => [...document.querySelectorAll('a, button, [role=button], input[type=submit]')]
      .filter(e => e.getBoundingClientRect().width > 0).map(e => (e.innerText || e.value || e.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim()).filter(Boolean).slice(0, 40) });
    await api('/api/ext/shot', { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name, url: t.url, buttons: (r && r.result) || [], data }) });
  } catch (e) { await log(`(screenshot failed: ${e.message})`); }
}

/** Opens each suitable job itself, applies, and closes the tabs it finished; tabs that need you stay open. */
async function applyQueue(count, opts, ids) {
  const l = await lookup('');
  if (ids && ids.length) {
    opts = { ...opts, skipPlaces: l.skipPlaces || [] };
    const want = new Set(ids.map(Number));
    const picked = l.jobs.filter(j => want.has(j.id));
    await log(`[v${chrome.runtime.getManifest().version}] Applying to ${picked.length} chosen jobs.`);
    return runQueue({ jobs: picked.map(j => ({ id: j.id, company: j.company, applyUrl: j.applyUrl, yourChoice: j.chosenByYou, paidEnough: j.paidEnoughThere })), next: 0, opts,
      tally: { applied: 0, filled: 0, 'needs-you': 0, skipped: 0 } });
  }
  const seen = new Set();
  const open = new Set(Object.values(await tabJobs()).map(Number));
  const { givenUp = {} } = await chrome.storage.local.get('givenUp');
  const version = chrome.runtime.getManifest().version;
  for (const id of Object.keys(givenUp)) if (givenUp[id] === version) open.add(Number(id));
  opts = { ...opts, skipPlaces: l.skipPlaces || [] };
  const queue = l.jobs.filter(j => suitable(j, l.skipPlaces)).filter(j => !open.has(j.id)).filter(j => {
    const key = (j.company || '').split(/\s+/)[0].toLowerCase() + '|' + (j.title || '').toLowerCase();
    return !seen.has(key) && seen.add(key);
  }).slice(0, count);
  await log(`[v${chrome.runtime.getManifest().version}] Applying to ${queue.length} jobs, one at a time. Leave Chrome alone till it says Done; jobs that would need you are skipped.`);
  await runQueue({ jobs: queue.map(j => ({ id: j.id, company: j.company, applyUrl: j.applyUrl })), next: 0, opts,
    tally: { applied: 0, filled: 0, 'needs-you': 0, skipped: 0 } });
}

/** True when the internet works (a phone hotspot can drop for a while). */
async function online() {
  // a slow phone hotspot can take 7+ s to answer: try two sites, 20 s each, before calling the internet down
  for (const url of ['https://www.google.com/generate_204', 'https://www.cloudflare.com/cdn-cgi/trace']) {
    try { await fetch(url, { mode: 'no-cors', cache: 'no-store', signal: AbortSignal.timeout(20000) }); return true; }
    catch (e) { /* try the next */ }
  }
  return false;
}

/** Waits (up to an hour) for the internet to come back, so jobs aren't written off while offline. */
async function waitForInternet() {
  if (await online()) return true;
  await log('The internet is down. Waiting for it to come back before going on.', 'warn');
  for (let i = 0; i < 120; i++) {
    await sleep(30000);
    if (await online()) { await log('The internet is back. Carrying on.', 'ok'); return true; }
  }
  return false;
}

/** Chrome's own "This site can't be reached" page instead of the site. */
async function errorPage(tabId) {
  try { await chrome.scripting.executeScript({ target: { tabId }, func: () => 1 }); return false; }
  catch (e) { return /error page/i.test(e.message || ''); }
}

/** True when the job's page says the posting is closed (no longer taking applications, expired, filled, 404). */
async function jobClosed(tabId) {
  try {
    const [r] = await chrome.scripting.executeScript({ target: { tabId }, func: () => {
      if (/greenhouse\.io\/.*[?&]error=true/.test(location.href)) return true;
      // Naukri sends an expired job to a search page with expJD=true; Glassdoor to its search (SRCH_) page
      if (/naukri\.com\/.*[?&]expJD=true/i.test(location.href) || /glassdoor\.[a-z.]+\/Job\/.*SRCH_/.test(location.href)) return true;
      // a LinkedIn job with no Apply button at all (neither Easy Apply nor the company's site) has stopped taking applications
      if (/linkedin\.com\/jobs\/view/.test(location.href) && ![...document.querySelectorAll('a, button')].some(e => /\bapply\b/i.test((e.innerText || '') + ' ' + (e.getAttribute('aria-label') || '')) && e.getBoundingClientRect().width > 0)) return true; // Greenhouse sends a removed job to its board with error=true
      const t = ((document.title || '') + ' ' + ((document.body && document.body.innerText) || '')).slice(0, 8000);
      return /no longer accepting applications|not accepting applications|this job is no longer available|job (posting )?(has )?(expired|closed)|position (has been )?(filled|closed)|job (you are looking for|you're looking for) (is no longer|doesn't exist|does not exist)|this (job|position|role|posting) (is )?(no longer (open|active|available)|has been (closed|removed|filled))|page (not found|doesn't exist)|\b404\b/i.test(t);
    } });
    return !!(r && r.result);
  } catch (e) { return false; }
}

/** Works through a saved queue from where it got to; the progress is saved after every job so a restart can resume. */
const PARALLEL_TABS = 6; // six job tabs at once (you asked for 6 at a time)
/** Which tab each job ended up in (a form can open in a new tab). */
const lastTabOf = new Map();
let givenUpChain = Promise.resolve();
function giveUp(id) {
  givenUpChain = givenUpChain.then(async () => {
    const { givenUp = {} } = await chrome.storage.local.get('givenUp');
    const version = chrome.runtime.getManifest().version;
    for (const k of Object.keys(givenUp)) if (givenUp[k] !== version) delete givenUp[k]; // only this version's count
    givenUp[id] = version;
    await chrome.storage.local.set({ givenUp });
  });
  return givenUpChain;
}

/**
 * A tab finished and nothing is left in this run: take the next jobs JobPilot has waiting, so all tabs keep
 * working instead of waiting for the slowest form of the batch.
 */
let toppingUp = null;
async function topUp(run) {
  if (!toppingUp) {
    toppingUp = (async () => {
      try {
        const { ids } = await (await api('/api/ext/run-request')).json();
        if (!ids || !ids.length) return;
        const l = await lookup('');
        const want = new Set(ids.map(Number));
        const have = new Set(run.jobs.map(j => j.id));
        const more = l.jobs.filter(j => want.has(j.id) && !have.has(j.id))
          .map(j => ({ id: j.id, company: j.company, applyUrl: j.applyUrl, yourChoice: j.chosenByYou, paidEnough: j.paidEnoughThere }));
        if (more.length) {
          run.jobs.push(...more);
          await log(`Taking ${more.length} more jobs while the others finish.`);
          await chrome.storage.local.set({ activeRun: run });
        }
      } catch (e) { /* JobPilot not running */ }
    })().finally(() => { toppingUp = null; });
  }
  await toppingUp;
}

/** One job in its own tab. Returns the result, or 'retry' when the internet dropped. */
/** Sites waiting for you to sign in (a tab is open there): their other jobs wait, so you sign in once, not once per job. */
const signInHosts = new Set();
const hostOf = u => { try { return new URL(u).hostname.replace(/^www\./, ''); } catch (e) { return ''; } };

async function doJob(run, j) {
  let result = 'needs-you';
  await waitForInternet();
  if (signInHosts.has(hostOf(j.applyUrl))) return 'later'; // after you sign in there, the next round does it
  try {
    try { await chrome.browsingData.remove({ origins: ['https://jobs.smartrecruiters.com'] }, { localStorage: true, indexedDB: true }); } catch (e) { /* ignore */ }
    const tab = run.opts.background ? await workTab(j.applyUrl) : await chrome.tabs.create({ url: j.applyUrl, active: true });
    ourTabs.add(tab.id);
    await setTabJob(tab.id, j.id);
    result = await runTab(tab.id, j.id, { ...run.opts, yourChoice: !!j.yourChoice, paidEnough: !!j.paidEnough }, j.company);
    const last = lastTabOf.get(j.id) ?? tab.id;
    lastTabOf.delete(j.id);
    const close = async () => { for (const id of new Set([tab.id, last])) { try { await chrome.tabs.remove(id); } catch (e) { /* already closed */ } } };
    if (result === 'login') {
      // the site that asked for the sign-in: a LinkedIn job can lead to a company site (Taleo, Workday) that wants an
      // account, and that must not hold up every other LinkedIn job
      let host = hostOf(j.applyUrl);
      try { host = hostOf((await chrome.tabs.get(last)).url) || host; } catch (e) { /* tab gone */ }
      // what the page said, so a wrong "sign in" reading can be told apart from a real one
      try { const said = await readOne(last, () => (document.body && document.body.innerText || '').replace(/\s+/g, ' ').slice(0, 400), []); if (said) await log(`${host} page text: ${said}`); } catch (e) { /* ignore */ }
      signInHosts.add(host);
      // the job's own site too (careers.ibm.com sends you to login.ibm.com): its other jobs wait without opening a tab
      // (never a job site: one LinkedIn job asking for a Workday account mustn't hold up every LinkedIn job)
      const own = hostOf(j.applyUrl);
      if (own && !/linkedin|naukri|indeed|foundit|timesjobs|hirist|freshersworld|instahyre|glassdoor|wellfound|google\.|hiring\.cafe|shine|apna|internshala|unstop|cutshort/i.test(own)) signInHosts.add(own);
      // the job stays waiting (not given up): once you've signed in to that site in your own Chrome window, the next
      // round applies to all its jobs. The tab is closed so nothing piles up or pops up.
      await giveUp(j.id);
      await log(`${host}: wants you signed in before applying. Sign in to ${host} once in your own Chrome window; I'll apply to its jobs from then on.`, 'warn');
      await close();
      return 'later';
    }
    if ((result === 'needs-you' || result === 'filled') && (!(await online()) || await errorPage(last)) && (j.netRetries || 0) < 3) {
      j.netRetries = (j.netRetries || 0) + 1;
      await log(`${j.company}: the page didn't load (internet problem). I'll try it again.`, 'warn');
      await close();
      await waitForInternet();
      return 'retry';
    }
    if ((result === 'needs-you' || result === 'filled') && await jobClosed(last)) {
      // the posting itself says it's closed: that one really is Skipped
      try { await api(`/api/ext/jobs/${j.id}/skip`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ reason: 'the job is closed (no longer taking applications)' }) }); } catch (e) { /* ignore */ }
      await log(`${j.company}: this job is closed, moved to Skipped.`);
      await close();
      return 'skipped';
    }
    if (result === 'needs-you' || result === 'filled') {
      await snap(last, j.company);
      await giveUp(j.id);
      try { await api(`/api/ext/jobs/${j.id}/gave-up`, { method: 'POST' }); } catch (e) { /* ignore */ }
      await log(`${j.company}: can't be finished without you, so I closed it and moved on.`);
    }
    if (!(result !== 'applied' && result !== 'skipped' && run.opts.closeUnfinished === false)) await close();
  } catch (e) {
    await log(`${j.company}: stopped: ${e.message}`, 'bad');
  }
  return result;
}

/** Jobs that arrived while job sites were being read: they start the moment that ends (never dropped). */
let waitingJobs = [];
let currentRun = null;
chrome.storage.local.get('waitingJobs').then(r => { if (r.waitingJobs && r.waitingJobs.length) waitingJobs = r.waitingJobs; });

async function startWaiting() {
  if (running || !waitingJobs.length) return;
  let l;
  try { l = await lookup(''); } catch (e) { return; } // JobPilot not answering: the jobs keep waiting
  if (running || !waitingJobs.length) return;
  const jobs = waitingJobs.splice(0);
  await chrome.storage.local.set({ waitingJobs: [] });
  runQueue({ jobs, next: 0, opts: { useAi: true, submit: true, tickConsent: true, hasPhoto: l.hasPhoto, background: true, skipPlaces: l.skipPlaces || [] },
    tally: { applied: 0, filled: 0, 'needs-you': 0, skipped: 0 } });
}

async function runQueue(run) {
  if (running) {
    if (currentRun) { // a run is going on: its tabs take these too
      const have = new Set(currentRun.jobs.map(j => j.id));
      const more = run.jobs.filter(j => !have.has(j.id));
      currentRun.jobs.push(...more);
      if (more.length) {
        await chrome.storage.local.set({ activeRun: currentRun });
        await log(`Added ${more.length} jobs to the run going on.`);
      }
    } else { // job sites are being read: these start right after
      const have = new Set(waitingJobs.map(j => j.id));
      waitingJobs.push(...run.jobs.filter(j => !have.has(j.id)));
      await chrome.storage.local.set({ waitingJobs });
      await log(`Reading job sites first; ${waitingJobs.length} jobs start right after.`);
    }
    return;
  }
  running = true;
  currentRun = run;
  signInHosts.clear(); // a new round: sites you've signed in to since are tried again
  backgroundRun = run.opts.background !== false;
  run.opts = { ...run.opts, background: backgroundRun };
  try {
    const [front] = await chrome.tabs.query({ active: true, lastFocusedWindow: true });
    yourTab = front ? front.id : null;
  } catch (e) { yourTab = null; }
  await chrome.storage.local.set({ running: true, activeRun: run });
  // Chrome stops an extension that looks idle: keep it busy for the whole run, not just while a form is open
  const keepAlive = setInterval(() => chrome.runtime.getPlatformInfo(), 20000);
  try {
    // several job tabs at once: each worker takes the next job until none are left
    // jobs finished out of order (6 tabs) are remembered in the saved run, so carrying on after a restart
    // never applies to them a second time
    const done = new Set(run.done || []);
    let nextIdx = run.next;
    const skipDone = () => { while (nextIdx < run.jobs.length && done.has(nextIdx)) nextIdx++; };
    // a worker with nothing to do waits while the others are busy (more jobs can arrive), so all tabs keep working
    let busy = 0;
    const worker = async () => {
      for (;;) {
        if (stopping) return;
        skipDone();
        if (nextIdx >= run.jobs.length) await topUp(run);
        skipDone();
        if (nextIdx >= run.jobs.length) {
          if (busy === 0) return;
          await sleep(5000);
          continue;
        }
        const i = nextIdx++;
        busy++;
        const j = run.jobs[i];
        let result;
        do { result = await doJob(run, j); } while (result === 'retry');
        run.tally[result] = (run.tally[result] || 0) + 1;
        busy--;
        done.add(i);
        while (done.has(run.next)) run.next++;
        run.done = [...done].filter(x => x >= run.next);
        await chrome.storage.local.set({ activeRun: run });
      }
    };
    await Promise.all(Array.from({ length: PARALLEL_TABS }, (_, k) => sleep(k * 1500).then(worker)));
    currentRun = null; // from here, new jobs wait for the next run instead of joining one that's ending
    const t = run.tally;
    await log(`Done: ${t.applied} submitted, ${t.skipped} skipped (Bangalore/Mumbai), ${t['needs-you'] + t.filled} skipped because they need a person (CAPTCHA, robot check, emailed code or a question only you can answer).`, t.applied ? 'ok' : 'warn');
    await chrome.storage.local.remove('activeRun');
  } finally {
    clearInterval(keepAlive);
    backgroundRun = false;
    ourTabs.clear();
    running = false;
    currentRun = null;
    await chrome.storage.local.set({ running: false });
  }
  startWaiting();
}

/** Chrome restarted the extension in the middle of a run: carry on with the jobs that were left. */
async function resumeRun() {
  if (running) return;
  if (await stopRequested()) { await chrome.storage.local.remove('activeRun'); return; }
  const { activeRun } = await chrome.storage.local.get('activeRun');
  if (!activeRun || activeRun.next >= activeRun.jobs.length) return;
  await log(`Carrying on where the run stopped: ${activeRun.jobs.length - activeRun.next} jobs left.`, 'warn');
  runQueue(activeRun);
}

chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  (async () => {
    if (msg.type === 'showWork') { // the popup's "Show JobPilot's window": bring it on screen for you to watch
      if (workWindowId == null) workWindowId = (await chrome.storage.session.get('workWindowId')).workWindowId ?? null;
      try {
        await chrome.windows.update(workWindowId, { state: 'normal', focused: true, drawAttention: true });
        reply({ ok: true });
      } catch (e) { reply({ ok: false }); } // no work window right now: nothing is running
      return;
    }
    if (msg.type === 'stopAll') {
      reply({ ok: true });
      stopNow(true);
      return;
    }
    if (msg.type === 'applyQueue') {
      await chrome.storage.local.set({ runLog: [] });
      reply({ ok: true });
      applyQueue(msg.count || 25, msg.opts, msg.ids);
      return;
    }
    if (msg.type === 'tabJob') {
      reply({ jobId: (await tabJobs())[msg.tabId] ?? null });
      return;
    }
    if (msg.type === 'run') {
      await chrome.storage.local.set({ runLog: [] });
      await setTabJob(msg.tabId, Number(msg.jobId));
      reply({ ok: true });
      // you picked this tab yourself: your skip rules (places, posting age) don't stop it
      runMany([{ tabId: msg.tabId, jobId: Number(msg.jobId), name: msg.name }], { ...msg.opts, yourChoice: true });
      return;
    }
    if (msg.type === 'runPage') {
      // a page JobPilot doesn't know: save it as a job (from what this tab shows), then fill and submit it
      await chrome.storage.local.set({ runLog: [] });
      reply({ ok: true });
      try {
        const t = await chrome.tabs.get(msg.tabId);
        const [r] = await chrome.scripting.executeScript({ target: { tabId: msg.tabId },
          func: () => ({ title: (() => {
            const generic = /^(create account|sign in|log ?in|apply|application|job application|careers?|jobs?|home|workday)\b/i;
            const heads = [...document.querySelectorAll('h1, h2, [data-automation-id=jobPostingHeader]')].map(h => (h.innerText || '').trim())
              .filter(t => t && t.length < 120 && !generic.test(t));
            return generic.test(document.title || '') || !document.title ? (heads[0] || document.title || '') : document.title;
          })(), text: (document.body && document.body.innerText || '').slice(0, 20000) }) });
        const job = await (await api('/api/ext/jobs/from-page', { method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ url: t.url, title: r.result.title, text: r.result.text }) })).json();
        await setTabJob(msg.tabId, job.id);
        await log(`Added this page to JobPilot as "${job.company}: ${job.title}".`);
        runMany([{ tabId: msg.tabId, jobId: job.id, name: job.company }], { ...msg.opts, yourChoice: true });
      } catch (e) {
        await log(`Couldn't add this page: ${e.message}`, 'bad');
      }
      return;
    }
    if (msg.type === 'links') {
      try {
        const res = await (await api('/api/ext/links', { method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ text: msg.text }) })).json();
        reply(res);
      } catch (e) {
        reply({ added: 0, problems: ['JobPilot is not running.'] });
      }
      return;
    }
    if (msg.type === 'runAll') {
      const all = await tabJobs();
      const tabs = await chrome.tabs.query({ currentWindow: true });
      const l = await lookup('');
      const names = new Map(l.jobs.map(j => [j.id, j.company]));
      const items = [];
      for (const t of tabs) {
        if (!/^https?:/.test(t.url || '') || (t.url || '').startsWith(API)) continue;
        let jobId = all[t.id];
        if (jobId == null) {
          try { const m = await lookup(t.url); if (m.exact && m.match) jobId = m.match.id; } catch (e) { /* ignore */ }
        }
        if (jobId != null && names.has(Number(jobId))) items.push({ tabId: t.id, jobId: Number(jobId), name: names.get(Number(jobId)) });
      }
      await chrome.storage.local.set({ runLog: [] });
      reply({ count: items.length });
      if (!items.length) { await log('No open tabs are JobPilot jobs. Open them from JobPilot first.', 'warn'); return; }
      await log(`Working through ${items.length} job tabs, one at a time. Leave this window alone till it's done.`);
      runMany(items, msg.opts);
    }
  })();
  return true;
});

// ---- runs started from JobPilot (so it works while you're away from the keyboard) ---------------------------

// ---- job sites read in your own Chrome, where you signed in once (LinkedIn, Naukri, Wellfound) ---------------

const SITE_NAMES = { linkedin: 'LinkedIn', naukri: 'Naukri', wellfound: 'Wellfound', hiringcafe: 'hiring.cafe', google: 'Google Jobs', indeed: 'Indeed', foundit: 'Foundit', timesjobs: 'TimesJobs', hirist: 'Hirist', freshersworld: 'Freshersworld', instahyre: 'Instahyre', glassdoor: 'Glassdoor' };
const pause = (min, max) => sleep(min + Math.random() * (max - min));

/** Wellfound's application is one note to the company: JobPilot writes it for this job, it goes in the box. */
async function writeNote(tabId, jobId, name) {
  try {
    const [a] = await (await api(`/api/ext/jobs/${jobId}/answers`, { method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ fields: [{ label: 'Write a short note to the hiring team: why you are interested in this role and a good fit (3-5 sentences)', kind: 'textarea', required: true, options: [] }], useAi: true }) })).json();
    const text = a && (a.answer || a.value || a.text);
    if (!text) return false;
    const ok = await readOne(tabId, t => {
      const box = [...document.querySelectorAll('textarea')].find(x => x.getBoundingClientRect().width > 0 && !x.value.trim());
      if (!box) return false;
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value').set.call(box, t);
      box.dispatchEvent(new Event('input', { bubbles: true }));
      box.dispatchEvent(new Event('change', { bubbles: true }));
      return true;
    }, [text]);
    if (ok) await log(`${name}: wrote the note to the company.`);
    return ok;
  } catch (e) { return false; }
}

/** Presses the page's Apply button with a real mouse click (some sites ignore clicks made by scripts). */
async function realClickApply(tabId) {
  const box = await readOne(tabId, () => {
    const vis = e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
    const b = [...document.querySelectorAll('button, a, [role=button]')].filter(vis)
      .find(e => /^apply( now)?$/i.test((e.innerText || '').trim()) && !e.closest('nav, header'));
    if (!b) return null;
    b.scrollIntoView({ block: 'center', behavior: 'instant' });
    return new Promise(done => setTimeout(() => { // let any smooth scrolling settle before measuring
      const r = b.getBoundingClientRect();
      const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
      done({ x: r.left + r.width / 2, y: r.top + r.height / 2, label: (b.innerText || '').trim(), covered: !!(top && !b.contains(top) && !top.contains(b)),
        coverer: top ? (top.tagName + ' ' + (top.innerText || '').slice(0, 40)) : '' });
    }, 900));
  }, []);
  if (box && box.covered) await log(`the Apply button is covered by: ${box.coverer}`);
  if (!box) return null;
  const target = { tabId };
  try {
    await chrome.debugger.attach(target, '1.3');
    for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
      await chrome.debugger.sendCommand(target, 'Input.dispatchMouseEvent', { type, x: box.x, y: box.y, button: 'left', clickCount: 1 });
    }
  } catch (e) {
    await log(`couldn't make a real click: ${e.message}`, 'warn');
    return null;
  } finally {
    try { await chrome.debugger.detach(target); } catch (e) { /* detached */ }
  }
  return box.label + ' (real click)';
}

/** Workday's "How Did You Hear About Us?" list only takes real clicks: open it and pick a source (into a category too). */
async function workdaySource(tabId, name) {
  const target = { tabId };
  let attached = false, chosen = [], boxClicks = 0;
  try {
    for (let k = 0; k < 8; k++) {
      const t = await readOne(tabId, workdaySourceTarget, []);
      if (!t || t.done) { if (t && chosen.length) await log(`${name}: "How did you hear about us": ${chosen.join(' › ')}.`); return !!t; }
      if (!attached) { await chrome.debugger.attach(target, '1.3'); attached = true; }
      for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
        await chrome.debugger.sendCommand(target, 'Input.dispatchMouseEvent', { type, x: t.x, y: t.y, button: 'left', clickCount: 1 });
      }
      if (t.what !== 'the box') chosen.push(t.what);
      else if (++boxClicks >= 2) {
        // clicking doesn't open this site's list (LSEG): search it, typing like a person, then Enter
        for (const ch of (boxClicks === 2 ? 'LinkedIn' : 'Other')) {
          const code = /[a-z]/i.test(ch) ? 'Key' + ch.toUpperCase() : '';
          await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyDown', key: ch, code, windowsVirtualKeyCode: ch.toUpperCase().charCodeAt(0), text: ch, unmodifiedText: ch });
          await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyUp', key: ch, code, windowsVirtualKeyCode: ch.toUpperCase().charCodeAt(0) });
          await sleep(40);
        }
        await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, text: '\r', unmodifiedText: '\r' });
        await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13 });
        await sleep(1500);
      }
      await sleep(1300);
    }
  } catch (e) {
    await log(`${name}: couldn't pick "How did you hear about us": ${e.message}`, 'warn');
  } finally {
    if (attached) { try { await chrome.debugger.detach(target); } catch (e) { /* detached */ } }
  }
  return false;
}

/** Workday's My Experience page: types your internship, dates, school and field of study for real (it keeps nothing else). */
let experienceCache = null;
async function workdayWork(tabId) {
  if (experienceCache == null) { try { experienceCache = await (await api('/api/ext/experience')).json(); } catch (e) { return; } }
  if (!experienceCache) return;
  const first = await readOne(tabId, workdayExperience, [experienceCache]);
  if (!first || !first.tasks.length) return;
  const target = { tabId };
  const key = async (k, code, vk) => {
    await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'rawKeyDown', key: k, code, windowsVirtualKeyCode: vk });
    await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyUp', key: k, code, windowsVirtualKeyCode: vk });
  };
  const done = [];
  try {
    await chrome.debugger.attach(target, '1.3');
    for (let n = 0; n < first.tasks.length + 3; n++) {
      const now = await readOne(tabId, workdayExperience, [experienceCache]);
      const t = now && now.tasks.find(x => !done.includes(x.field + x.sel + x.v)); // each box tried once per page
      if (!t) break;
      if (t.mode !== 'prompt') {
        if (!(await readOne(tabId, workdayFocus, [t.field, t.sel]))) break;
        await sleep(200);
        await chrome.debugger.sendCommand(target, 'Input.insertText', { text: t.v });
        await sleep(250);
        if (t.mode === 'text') await key('Tab', 'Tab', 9); // leaving the box is when Workday keeps it
      } else {
        // a search-and-pick list: the full name, then shorter searches, then "Other" (a person's way when it's not listed)
        const words = t.v.split(/\s+/).filter(w => w.length > 3 && !/^(university|college|institute|engineering|technology|and|the)$/i.test(w));
        const queries = [...new Set([t.v, words.slice(0, 2).join(' '), words[0], 'Other'].filter(Boolean))];
        let picked = false, seen = '';
        for (const q of queries) {
          const at = await readOne(tabId, workdayFocus, [t.field, t.sel]);
          if (!at) break;
          // a real click into the box, clear it, then real key presses letter by letter: Workday's search only
          // listens to genuine typing (text put in by script, or pasted in one go, never ran it)
          for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
            await chrome.debugger.sendCommand(target, 'Input.dispatchMouseEvent', { type, x: at.x, y: at.y, button: 'left', clickCount: 1 });
          }
          await sleep(400);
          await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyDown', key: 'a', code: 'KeyA', windowsVirtualKeyCode: 65, modifiers: 2 });
          await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyUp', key: 'a', code: 'KeyA', windowsVirtualKeyCode: 65, modifiers: 2 });
          await key('Backspace', 'Backspace', 8);
          for (const ch of q) {
            const up = ch.toUpperCase(), vk = /[A-Z0-9]/.test(up) ? up.charCodeAt(0) : ch === ' ' ? 32 : 0;
            const code = /[A-Z]/.test(up) ? 'Key' + up : /[0-9]/.test(ch) ? 'Digit' + ch : ch === ' ' ? 'Space' : '';
            await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyDown', key: ch, code, windowsVirtualKeyCode: vk, text: ch, unmodifiedText: ch });
            await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyUp', key: ch, code, windowsVirtualKeyCode: vk });
            await sleep(40);
          }
          await sleep(500);
          // a full Enter press (with its character): that's what runs Workday's search
          await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13, text: '\r', unmodifiedText: '\r' });
          await chrome.debugger.sendCommand(target, 'Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13 });
          await sleep(2200);
          for (let level = 0; level < 3; level++) {
            const o = await readOne(tabId, workdayPromptPick, [t.field, q === 'Other' ? 'Other' : t.v]);
            if (o && o.done) { picked = true; break; }
            if (!o || o.none) {
              seen = o ? `${o.seen}; typed into ${o.box}; popups ${o.pop || 'none'}` : '';
              break;
            }
            for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
              await chrome.debugger.sendCommand(target, 'Input.dispatchMouseEvent', { type, x: o.x, y: o.y, button: 'left', clickCount: 1 });
            }
            await sleep(1200);
          }
          if (!picked) picked = !!(await readOne(tabId, workdayPromptPick, [t.field, t.v]) || {}).done;
          if (picked) { await log(`Workday: ${t.field.replace('formField-', '')} set by searching "${q}".`); break; }
        }
        if (!picked) await log(`Workday: couldn't find "${t.v}" in ${t.field.replace('formField-', '')} (list showed: ${seen || 'nothing'}).`, 'warn');
        await key('Escape', 'Escape', 27);
      }
      done.push(t.field + t.sel + t.v);
      await sleep(300);
    }
    const left = await readOne(tabId, workdayExperience, [experienceCache]);
    await log(`Workday: typed your experience and education (${first.tasks.length - ((left && left.tasks.length) || 0)} of ${first.tasks.length} boxes)${left && left.tasks.length ? '; still empty: ' + left.tasks.map(t => t.field.replace('formField-', '')).join(', ') : ''}.`);
  } catch (e) {
    await log(`Workday: couldn't type your experience: ${e.message}`, 'warn');
  } finally {
    try { await chrome.debugger.detach(target); } catch (e) { /* detached */ }
  }
}

async function freshTab(old, url) {
  const t = await workTab(url);
  if (old) { try { await chrome.tabs.remove(old.id); } catch (e) { /* gone */ } }
  return t;
}

async function readOne(tabId, func, args, ms = 30000) {
  try {
    const [r] = await Promise.race([chrome.scripting.executeScript({ target: { tabId }, func, args }),
      sleep(ms).then(() => { throw new Error(`the page did not answer in ${ms / 1000} s`); })]);
    return r && r.result;
  } catch (e) {
    lastReadError = e.message;
    return null;
  }
}
let lastReadError = '';

/** What a page that read as empty looks like, for the log (so the reader can be fixed for it). */
function pageSummary() {
  const vis = e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const buttons = [...document.querySelectorAll('button, [role=button]')].filter(vis).map(b => (b.innerText || b.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim()).filter(Boolean);
  // a job card: the smallest element holding a "… ago" date or an Apply button
  const card = [...document.querySelectorAll('div, li, article')].filter(vis).filter(e => /\b\d+[hdwm]\b|ago|apply/i.test(e.innerText || '') && (e.innerText || '').length < 600)
    .sort((a, b) => (a.innerText || '').length - (b.innerText || '').length).find(e => (e.innerText || '').length > 60);
  return { url: location.href, title: document.title, text: (document.body ? document.body.innerText : '').replace(/\s+/g, ' ').slice(0, 300),
    links: document.querySelectorAll('a').length, buttons: [...new Set(buttons)].slice(0, 25),
    card: card ? card.outerHTML.replace(/\s(class|style|d|viewBox|fill|stroke[-a-z]*)="[^"]*"/g, '').replace(/\s+/g, ' ').slice(0, 900) : '' };
}

/**
 * Opens the search pages in a background tab, at a person's pace, and reads the jobs. One-click "Easy Apply" jobs
 * are left out; the rest go to JobPilot, which checks them like any job, tailors the good ones and sends them back.
 */
/** A company's sign-in page (where Apply sends you before the form). */
const SIGN_IN_PAGE = /\/\/(login|signin|auth|accounts|sso|idp|account)\.|\/(authsvc|signin|sign-in|login|oauth2?|saml2?)(\/|\?|$)|accounts\.google\.com|login\.microsoftonline\.com|login\.live\.com/i;

/** True while job-site search pages are being read (one background tab). Applying goes on at the same time. */
let reading = false;
async function readJobSites(plan) {
  if (reading) return;
  reading = true;
  readingSince = Date.now();
  const keepAlive = setInterval(() => chrome.runtime.getPlatformInfo(), 20000);
  const opened = {}, signedOut = new Set(), stats = {};
  const sites = [...new Set(plan.searches.map(x => x.board))];
  // one background tab per job site, all at the same time; each site is still read at a person's pace
  const oneSite = async (searches) => {
   let tab = await workTab('about:blank');
   try {
    for (const { board, url } of searches) {
      if (signedOut.has(board) || (opened[board] || 0) >= plan.pagesPerSite) continue;
      const st = stats[board] || (stats[board] = { seen: 0, easy: 0, sent: 0, skipped: 0 });
      await waitForInternet();
      tab = await freshTab(tab, url); // a new tab each time: a page's "leave this page?" prompt can't block the next
      await waitForLoad(tab.id, 25000);
      await pause(2500, 4000);
      if (board === 'hiringcafe') await pause(5000, 7000); // its results load after the page
      if (board === 'google') {
        // Google Jobs: every listing is read on the results page itself; only company-site links come back
        const g = await readOne(tab.id, readGoogleJobs, [25], 120000);
        if (!g || g.blocked) { signedOut.add(board); await log(`Google Jobs: ${g ? 'Google asked for a robot check, so I skipped it this round' : "couldn't read the page (" + lastReadError + ')'}.`, 'warn'); continue; }
        st.seen += g.seen || 0;
        st.easy += (g.seen || 0) - g.jobs.length;
        let fresh = g.jobs;
        try {
          const unknown = await (await api('/api/ext/boards/unknown', { method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(g.jobs.map(j => ({ board, id: j.id, title: j.title || null }))) })).json();
          fresh = g.jobs.filter(j => unknown.includes(j.id));
          if (fresh.length) {
            const r = await (await api('/api/ext/boards/jobs', { method: 'POST', headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify(fresh.map(j => ({ board, ...j }))) })).json();
            st.sent += r.applying;
          }
        } catch (e) { /* JobPilot not running */ }
        await log(`Google Jobs: ${g.seen || 0} listings, ${g.jobs.length} on the company's own site, ${fresh.length} new.`);
        await pause(4000, 7000); // a person's pace between searches
        continue;
      }
      await readOne(tab.id, scrollJobList, []);
      const list = await readOne(tab.id, readJobList, [board]);
      if (!list) { await log(`${SITE_NAMES[board]}: couldn't read the results page (${lastReadError}). [${url}]`, 'warn'); continue; }
      if (!list.jobs.length && !list.signIn) {
        const p = await readOne(tab.id, pageSummary, []);
        await log(`${SITE_NAMES[board]}: no jobs found on the page. It shows: ${p ? `"${p.title}" ${p.links} links: ${p.text}` : lastReadError} [${p ? p.url : url}]`, 'warn');
        if (p) await log(`${SITE_NAMES[board]}: page buttons: ${p.buttons.join(' | ')} || a card: ${p.card}`);
        // the site is down or blocking for now ("We'll be back"): don't spend the rest of this round on it
        if (p && /we.?ll be back|temporarily unavailable|access denied|too many requests|additional verification|just a moment|verify you are human/i.test(p.title + ' ' + p.text)) { signedOut.add(board); await log(`${SITE_NAMES[board]}: the site isn't answering right now; skipping it this round.`, 'warn'); }
      }
      if (list.signIn) {
        signedOut.add(board);
        await log(`${SITE_NAMES[board]}: you're not signed in. Sign in to ${SITE_NAMES[board]} once in this Chrome and I'll use it from then on. [${list.url}]`, 'warn');
        continue;
      }
      await log(`${SITE_NAMES[board]}: ${list.jobs.length} jobs on "${decodeURIComponent((url.match(/keywords=([^&]+)/) || url.match(/searchQuery%22%3A%22([^%]+(?:%20[^%]+)*)/) || url.match(/com\/([^?]+)/) || ['', url])[1]).replace(/\+/g, ' ')}".`);
      if (list.jobs.length < 3 && list.links) await log(`${SITE_NAMES[board]}: links on the page: ${list.links.join(' | ').slice(0, 900)}`);
      const fresh = list.jobs.filter(j => !j.applied);
      st.easy += fresh.filter(j => j.easy).length;
      const candidates = fresh.filter(j => !j.easy);
      let unknown = [];
      try {
        unknown = await (await api('/api/ext/boards/unknown', { method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(candidates.map(j => ({ board, id: j.id, title: j.title || null }))) })).json();
      } catch (e) { continue; }
      const found = [];
      for (const j of candidates.filter(c => unknown.includes(c.id))) {
        if ((opened[board] || 0) >= plan.pagesPerSite) break;
        opened[board] = (opened[board] || 0) + 1;
        await pause(2000, 4000); // a person's pace between pages
        tab = await freshTab(tab, j.url);
        await waitForLoad(tab.id, 25000);
        await pause(1000, 2000);
        if (board === 'hiringcafe' && /hiring\.cafe|hiringcafe\.com/.test(j.url)) {
          // hiring.cafe's own page for the job: go on to the company's posting it links to
          const out = await readOne(tab.id, () => {
            const a = [...document.querySelectorAll('a[href^="http"]')].find(x => !/hiring\.cafe|hiringcafe/.test(x.href)
              && /apply|view (the )?job|original|posting/i.test((x.innerText || '') + ' ' + (x.getAttribute('aria-label') || '')));
            return a ? a.href : null;
          }, []);
          if (!out) { st.skipped++; continue; }
          j.url = out.replace(/[?#].*$/, '') === out ? out : out;
          tab = await freshTab(tab, out);
          await waitForLoad(tab.id, 25000);
          await pause(1500, 3000);
        }
        const page = await readOne(tab.id, readJobPage, [board]);
        st.seen++;
        if (!page || !page.title || page.closed || page.applied) {
          st.skipped++;
          if (st.skipped === 1) {
            const p = await readOne(tab.id, pageSummary, []);
            await log(`${SITE_NAMES[board]}: skipped a job (${!page ? 'unreadable: ' + lastReadError : !page.title ? 'no title' : page.closed ? 'says closed' : 'already applied'}). It shows: ${p ? `"${p.title}": ${p.text.slice(0, 200)}` : '?'} [${j.url}]`, 'warn');
          }
          continue;
        }
        if (page.easy || !page.external) { st.easy++; continue; }
        found.push({ board, id: j.id, url: j.url, title: page.title, company: page.company, location: page.location, text: page.text, postedDays: page.postedDays });
      }
      if (found.length) {
        try {
          const r = await (await api('/api/ext/boards/jobs', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(found) })).json();
          st.sent += r.applying;
        } catch (e) { /* JobPilot not running */ }
      }
    }
   } finally {
    try { await chrome.tabs.remove(tab.id); } catch (e) { /* closed already */ }
   }
  };
  try {
    await log(`Reading ${sites.map(b => SITE_NAMES[b] || b).join(', ')} for new jobs (${plan.searches.length} searches, one background tab).`);
    for (const b of sites) await oneSite(plan.searches.filter(x => x.board === b)).catch(e => log(`${SITE_NAMES[b] || b}: ${e.message}`, 'warn')); // one tab, one site after another
    for (const [board, st] of Object.entries(stats)) {
      await log(`${SITE_NAMES[board]}: opened ${st.seen} new jobs, ${st.sent} fit you and will be applied to on the company's site; skipped ${st.easy} Easy Apply/one-click and ${st.skipped} closed or already applied.`);
    }
  } finally {
    clearInterval(keepAlive);
    reading = false;
    readingSince = 0;
  }
}

/** "Stop all" (JobPilot's board or the popup): forget the run, close every tab I opened, and restart myself clean. */
let stopping = false;
async function stopNow(tellJobPilot) {
  if (stopping) return;
  stopping = true;
  if (tellJobPilot) { try { await api('/api/ext/stop', { method: 'POST' }); } catch (e) { /* JobPilot not running */ } }
  await chrome.storage.local.remove('activeRun');
  await chrome.storage.local.set({ running: false });
  await log('Stopped by you: closed my tabs. Nothing new opens until you press Resume or Apply all in JobPilot.', 'warn');
  for (const id of ourTabs) { try { await chrome.tabs.remove(id); } catch (e) { /* closed already */ } }
  chrome.runtime.reload(); // ends every half-done form and page read at once
}
async function stopRequested() {
  try { return !!(await (await api('/api/ext/stop')).json()).stop; } catch (e) { return false; }
}
// while working, look every 3 s for a Stop
setInterval(async () => { if ((running || readingSince) && await stopRequested()) stopNow(false); }, 3000);

let polling = false;
async function pollRunRequest() {
  if (running || polling) return;
  polling = true;
  try { await pollOnce(); } finally { polling = false; }
  startWaiting();
}

async function pollOnce() {
  if (await stopRequested()) return;
  // jobs to apply to come first; the job-site searches are handed out in small chunks in between
  try {
    const { count, ids } = await (await api('/api/ext/run-request')).json();
    if (count > 0 || (ids && ids.length)) {
      const l = await lookup('');
      await chrome.storage.local.set({ runLog: [] });
      applyQueue(count, { useAi: true, submit: true, tickConsent: true, hasPhoto: l.hasPhoto, background: true }, ids);
      return;
    }
  } catch (e) { /* JobPilot not running */ }
  // job-site searches run beside applying (not awaited): jobs queued meanwhile start within seconds instead of
  // waiting up to 10 minutes for a round of searches to finish
  if (reading) return;
  try {
    const plan = await (await api('/api/ext/boards/plan')).json();
    if (plan.searches && plan.searches.length) readJobSites(plan).catch(e => log(`Reading job sites stopped: ${e.message}`, 'warn'));
  } catch (e) { /* JobPilot not running, or an older JobPilot */ }
}

let readingSince = 0;
// Chrome wakes the extension at most every 30 s; while it is awake, look for new jobs every 5 s so "Apply now" starts fast
setInterval(() => { if (!running) pollRunRequest(); }, 5000);
chrome.alarms.create('jobpilot-poll', { periodInMinutes: 0.5 });
chrome.alarms.onAlarm.addListener(a => { if (a.name === 'jobpilot-poll') resumeRun().then(pollRunRequest); });
chrome.runtime.onStartup.addListener(() => closeLeftoverWork().then(pollRunRequest));
resumeRun().then(pollRunRequest);

// ---- reload myself when the extension's files change on disk (so you never have to press reload) -----------

async function reloadIfChanged() {
  try {
    // a new version on disk: reload even mid-run (the run is saved and carries on, open jobs are redone)
    const onDisk = await (await fetch(chrome.runtime.getURL('manifest.json'), { cache: 'no-store' })).json();
    if (onDisk.version !== chrome.runtime.getManifest().version) {
      if (running) await log(`Updating myself to v${onDisk.version}; the run carries on.`, 'warn');
      await closeOurTabs();
      chrome.runtime.reload();
      return;
    }
  } catch (e) { /* ignore */ }
  if (running) {
    // a run with no news for 12 minutes is stuck (a page that froze): reload, and the run picks up where it was
    const { runLog = [] } = await chrome.storage.local.get('runLog');
    const last = runLog.length ? runLog[runLog.length - 1].at : Date.now();
    if (Date.now() - last < 12 * 60 * 1000) return;
    await log('A page stopped answering for 12 minutes; restarting myself and carrying on.', 'warn');
    await closeOurTabs();
    chrome.runtime.reload();
  }
}

/** Before restarting myself: close my job tabs (the run redoes unfinished jobs), so none are left behind. */
async function closeOurTabs() {
  for (const id of ourTabs) { try { await chrome.tabs.remove(id); } catch (e) { /* closed already */ } }
}
chrome.alarms.onAlarm.addListener(a => { if (a.name === 'jobpilot-poll') reloadIfChanged(); });


// ---- what only you can do: desktop notifications (sign in to a site, drafts ready to send) ----------------------

const NOTIFY_EVERY = 3 * 60 * 60 * 1000; // the same reminder at most every 3 hours
async function checkAttention() {
  try {
    const items = await (await api('/api/ext/attention')).json();
    const { notified = {} } = await chrome.storage.local.get('notified');
    const now = Date.now();
    for (const k of Object.keys(notified)) if (now - notified[k] >= NOTIFY_EVERY) delete notified[k]; // old ones can repeat anyway
    for (const it of items) {
      if (notified[it.key] && now - notified[it.key] < NOTIFY_EVERY) continue;
      notified[it.key] = now;
      chrome.notifications.create('jp|' + it.open + '|' + now, { type: 'basic', iconUrl: 'icon128.png', title: 'JobPilot: ' + it.title, message: it.message, priority: 2 });
    }
    await chrome.storage.local.set({ notified });
  } catch (e) { /* JobPilot not running */ }
}
chrome.notifications.onClicked.addListener(async id => {
  const url = id.split('|')[1];
  if (!url) return;
  const yours = (await chrome.windows.getAll({ windowTypes: ['normal'] })).filter(w => w.id !== workWindowId);
  if (yours.length) await chrome.tabs.create({ windowId: yours[0].id, url, active: true }); else await chrome.windows.create({ url, focused: true });
  chrome.notifications.clear(id);
});
chrome.alarms.create('attention', { periodInMinutes: 20 });
chrome.alarms.onAlarm.addListener(a => { if (a.name === 'attention') checkAttention(); });
setTimeout(checkAttention, 60 * 1000);

/** Rewrites filled phone boxes as the bare 10-digit Indian number (the form has its own country code). */
function tenDigitPhone() {
  let n = 0;
  for (const el of document.querySelectorAll('input[type=tel], input[name*=phone i], input[id*=phone i], input[name*=mobile i], input[id*=mobile i]')) {
    const digits = (el.value || '').replace(/\D/g, '');
    if (digits.length < 10) continue;
    const ten = digits.slice(-10);
    if (el.value === ten) continue;
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    set.call(el, ten);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.dispatchEvent(new Event('blur', { bubbles: true }));
    n++;
  }
  return n;
}

/** A Workday drop-down that ignores script clicks (Phone Device Type): opened and picked with real mouse clicks. */
async function workdayPickList(tabId, labelRe, wantRe) {
  const target = { tabId };
  let attached = false;
  try {
    for (let k = 0; k < 4; k++) {
      const t = await readOne(tabId, workdayListTarget, [labelRe, wantRe]);
      if (!t || t.done) return;
      if (!attached) { await chrome.debugger.attach(target, '1.3'); attached = true; }
      for (const type of ['mouseMoved', 'mousePressed', 'mouseReleased']) {
        await chrome.debugger.sendCommand(target, 'Input.dispatchMouseEvent', { type, x: t.x, y: t.y, button: 'left', clickCount: 1 });
      }
      await sleep(1200);
    }
  } catch (e) { /* the page moved on */ } finally {
    if (attached) { try { await chrome.debugger.detach(target); } catch (e) { /* detached */ } }
  }
}
