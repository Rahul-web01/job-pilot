// JobPilot Autofill: reads the application form in the current tab, asks your local JobPilot for the answers,
// fills them in and attaches your resume and photo. It never presses Submit and never ticks agreements.

const API = 'http://localhost:8080';
const HEADERS = { 'X-JobPilot': 'extension' };
const $ = id => document.getElementById(id);

let tab;

async function api(path, options = {}) {
  const r = await fetch(API + path, { ...options, headers: { ...HEADERS, ...(options.headers || {}) } });
  if (!r.ok) throw new Error(`JobPilot answered ${r.status}`);
  return r;
}

function status(text, cls = '') {
  $('status').className = cls;
  $('status').textContent = text;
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
  const select = $('job');
  const jobs = lookup.jobs.slice();
  if (lookup.match && !jobs.some(j => j.id === lookup.match.id)) jobs.unshift(lookup.match);
  if (!jobs.length) {
    status('No tailored jobs waiting in JobPilot. Tailor a job first.', 'warn');
    return;
  }
  const saved = (await chrome.storage.local.get('lastJob')).lastJob;
  for (const j of jobs) {
    const o = document.createElement('option');
    o.value = j.id;
    o.textContent = `${j.company}: ${j.title}`;
    select.appendChild(o);
  }
  select.value = String(lookup.match ? lookup.match.id : (saved || jobs[0].id));
  select.onchange = () => chrome.storage.local.set({ lastJob: select.value });
  $('ui').hidden = false;
  $('aiRow').hidden = false;
  $('buttons').hidden = false;
  if (!lookup.match) {
    status('Pick the job this form is for. (Opening forms with "Open the form" in JobPilot picks it for you.)', 'warn');
  }
  window.hasPhoto = lookup.hasPhoto;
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

async function fill() {
  const jobId = $('job').value;
  $('fill').disabled = true;
  try {
    status('Reading the form…');
    const frames = await chrome.scripting.executeScript({ target: { tabId: tab.id, allFrames: true }, func: readFields });
    const all = [];
    for (const f of frames) for (const field of (f.result || [])) all.push({ frameId: f.frameId, ...field });
    const questions = all.filter(f => f.kind !== 'file');
    if (!all.length) {
      status('No form found on this page. Open the application form first (press Apply on the job page), then try again.', 'warn');
      return;
    }
    status(`Found ${questions.length} questions. Getting your answers${$('useAi').checked ? ' (the AI may take up to a minute)' : ''}…`);
    const answers = questions.length ? await (await api(`/api/ext/jobs/${jobId}/answers`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        useAi: $('useAi').checked,
        fields: questions.map(q => ({ label: q.label, kind: q.kind, required: q.required, options: q.options })),
      }),
    })).json() : [];
    const byKey = new Map();
    questions.forEach((q, i) => byKey.set(q.frameId + ':' + q.key, answers[i]));

    status('Getting your resume and photo…');
    const files = {
      resume: await file(jobId, 'resume'),
      cover: await file(jobId, 'cover-letter'),
      photo: window.hasPhoto ? await file(jobId, 'photo') : null,
    };

    status('Filling…');
    const report = { filled: 0, attached: [], ai: [], needs: [] };
    const frameIds = [...new Set(all.map(f => f.frameId))];
    for (const frameId of frameIds) {
      const plan = all.filter(f => f.frameId === frameId).map(f => ({ ...f, answer: byKey.get(frameId + ':' + f.key) || null }));
      const [res] = await chrome.scripting.executeScript({
        target: { tabId: tab.id, frameIds: [frameId] }, func: fillFields, args: [plan, files],
      });
      const r = res.result || {};
      report.filled += r.filled || 0;
      report.attached.push(...(r.attached || []));
      report.ai.push(...(r.ai || []));
      report.needs.push(...(r.needs || []));
    }
    let text = `Filled ${report.filled} answers.`;
    if (report.attached.length) text += `\nAttached: ${report.attached.join(', ')}.`;
    if (report.attached.includes('photo')) text += '\nIf a "crop your photo" box opened, press its Upload/Save button.';
    if (report.ai.length) text += `\nWritten by the AI, read them first (blue outline): ${report.ai.join('; ')}.`;
    if (report.needs.length) text += `\nStill needs you (orange outline):\n• ${[...new Set(report.needs)].join('\n• ')}`;
    text += '\nCheck the form, then press Submit yourself.';
    status(text, report.needs.length ? 'warn' : 'ok');
  } catch (e) {
    status('Could not fill this page: ' + e.message, 'bad');
  } finally {
    $('fill').disabled = false;
  }
}

async function applied() {
  const jobId = $('job').value;
  try {
    await api(`/api/ext/jobs/${jobId}/applied`, { method: 'POST' });
    status('Marked Applied in JobPilot. Good luck!', 'ok');
  } catch (e) {
    status('Could not mark it: ' + e.message, 'bad');
  }
}

$('fill').onclick = fill;
$('applied').onclick = applied;
init();

// ---------------------------------------------------------------------------------------------------------------
// The two functions below run inside the job page (each frame). They must not use anything from this file.

function readFields() {
  const visible = el => {
    const r = el.getBoundingClientRect();
    const st = getComputedStyle(el);
    return st.visibility !== 'hidden' && st.display !== 'none' && (r.width > 0 || r.height > 0);
  };
  const clean = t => (t || '').replace(/\s+/g, ' ').trim().slice(0, 300);
  const textOf = id => { const e = id && document.getElementById(id); return e ? e.innerText : ''; };
  const labelOf = el => {
    if (el.id) {
      const l = document.querySelector(`label[for="${CSS.escape(el.id)}"]`);
      if (l && clean(l.innerText)) return clean(l.innerText);
    }
    const lb = el.getAttribute('aria-labelledby');
    if (lb) { const t = clean(lb.split(/\s+/).map(textOf).join(' ')); if (t) return t; }
    if (el.getAttribute('aria-label')) return clean(el.getAttribute('aria-label'));
    const wrap = el.closest('label');
    if (wrap && clean(wrap.innerText)) return clean(wrap.innerText);
    // nearest container with text before the field
    let n = el.parentElement;
    for (let i = 0; i < 5 && n; i++, n = n.parentElement) {
      // stop once the box holds other fields too: their label isn't this field's
      if (n.querySelectorAll('input:not([type=hidden]), textarea, select').length > 1) break;
      const lab = n.querySelector('label, legend, [class*=label], [class*=Label], [class*=question], h3, h4');
      if (lab && !lab.contains(el) && clean(lab.innerText)) return clean(lab.innerText);
    }
    return clean(el.placeholder || el.name || '');
  };
  const groupLabel = (inputs) => {
    const first = inputs[0];
    const fs = first.closest('fieldset');
    if (fs) { const lg = fs.querySelector('legend'); if (lg && clean(lg.innerText)) return clean(lg.innerText); }
    const lb = first.closest('[role=radiogroup],[role=group]');
    if (lb) {
      const t = lb.getAttribute('aria-label') || textOf(lb.getAttribute('aria-labelledby'));
      if (clean(t)) return clean(t);
    }
    // climb until the container holds every option, then take its text before the first option
    let n = first.parentElement;
    while (n && !inputs.every(i => n.contains(i))) n = n.parentElement;
    for (let i = 0; i < 4 && n; i++, n = n.parentElement) {
      const optionText = new Set(inputs.map(optionLabel));
      const all = (n.innerText || '').split('\n').map(clean);
      const lines = all.filter(t => t && !optionText.has(t) && t !== '*');
      if (lines.length) {
        if (all.includes('*') || /^\*|\*$/.test(lines[0])) inputs[0].dataset.jobpilotRequired = '1';
        return lines.join(' ').replace(/^\*\s*|\s*\*$/g, '').slice(0, 300);
      }
    }
    return clean(first.name);
  };
  function optionLabel(i) {
    if (i.id) { const l = document.querySelector(`label[for="${CSS.escape(i.id)}"]`); if (l) return clean(l.innerText); }
    const w = i.closest('label');
    if (w) return clean(w.innerText);
    const sib = i.nextElementSibling || i.parentElement;
    return clean((sib && sib.innerText) || i.value);
  }
  const required = el => el.required || el.getAttribute('aria-required') === 'true' || /\*\s*$|^\*/.test(labelOf(el));

  const out = [];
  let n = 0;
  const tag = el => { if (!el.dataset.jobpilot) el.dataset.jobpilot = 'jp' + (n++) + '-' + Math.random().toString(36).slice(2, 7); return el.dataset.jobpilot; };

  for (const el of document.querySelectorAll('input[type=file]')) {
    const hint = [el.id, el.name, el.accept, el.getAttribute('aria-label'), labelOf(el),
      (el.closest('fieldset,div[class*=field],div[class*=upload],div[class*=Upload],label,section') || {}).innerText]
      .filter(Boolean).join(' ').toLowerCase();
    out.push({ key: tag(el), kind: 'file', label: clean(hint).slice(0, 200), required: el.required, options: [] });
  }
  for (const el of document.querySelectorAll('input:not([type=hidden]):not([type=file]):not([type=radio]):not([type=checkbox]):not([type=submit]):not([type=button]), textarea')) {
    if (!visible(el) || el.disabled || el.readOnly) continue;
    if (/captcha|recaptcha|g-recaptcha|search/i.test(el.name + ' ' + el.id)) continue;
    const kind = el.tagName === 'TEXTAREA' ? 'textarea' : (el.type || 'text');
    const label = labelOf(el);
    // no label a person can see (only its code name): a helper box of some widget, e.g. an address picker's city
    if (!el.placeholder && label === clean(el.name || '')) continue;
    out.push({ key: tag(el), kind, label, required: required(el), options: [], value: el.value });
  }
  for (const el of document.querySelectorAll('select')) {
    if (el.disabled) continue;
    if (!visible(el) && !visible(el.parentElement)) continue;
    const options = [...el.options].filter(o => o.value !== '' && !/^(select|choose|--)/i.test(o.text.trim())).map(o => clean(o.text));
    out.push({ key: tag(el), kind: 'select', label: labelOf(el), required: required(el), options, value: el.value });
  }
  const groups = new Map();
  for (const el of document.querySelectorAll('input[type=radio], input[type=checkbox]')) {
    if (el.disabled) continue;
    const name = el.name || el.id || tag(el);
    if (!groups.has(name)) groups.set(name, []);
    groups.get(name).push(el);
  }
  for (const [, inputs] of groups) {
    const shown = inputs.filter(i => visible(i) || visible(i.parentElement) || (i.closest('label') && visible(i.closest('label'))));
    if (!shown.length) continue;
    const kind = inputs[0].type;
    if (inputs.every(i => !optionLabel(i))) continue; // icons only (rating widgets): not a question
    if (kind === 'checkbox' && inputs.length === 1) {
      // a single tick box: usually an agreement; its own text is the question
      out.push({ key: inputs.map(tag).join('|'), kind: 'checkbox', label: optionLabel(inputs[0]) || labelOf(inputs[0]),
        required: inputs[0].required, options: ['Yes'] });
      continue;
    }
    const label = groupLabel(inputs);
    out.push({ key: inputs.map(tag).join('|'), kind, label,
      required: inputs.some(i => i.required || i.getAttribute('aria-required') === 'true') || inputs[0].dataset.jobpilotRequired === '1',
      options: inputs.map(optionLabel) });
  }
  return out;
}

function fillFields(plan, files) {
  const report = { filled: 0, attached: [], ai: [], needs: [] };
  const byKey = k => document.querySelector(`[data-jobpilot="${k}"]`);
  const mark = (el, color) => { if (el) { el.style.outline = `2px solid ${color}`; el.style.outlineOffset = '2px'; } };
  const setValue = (el, v) => {
    const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype
      : el.tagName === 'SELECT' ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
    Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    el.dispatchEvent(new Event('blur', { bubbles: true }));
  };
  const short = t => (t || '').replace(/\s+/g, ' ').trim().slice(0, 70);
  const norm = t => (t || '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();
  const pick = (options, answer) => {
    const wanted = (answer || '').split(/\s*,\s*/).map(norm).filter(Boolean);
    const out = [];
    for (const w of wanted) {
      const hit = options.findIndex(o => norm(o) === w) >= 0 ? options.findIndex(o => norm(o) === w)
        : options.findIndex(o => norm(o).startsWith(w) || w.startsWith(norm(o)));
      if (hit >= 0 && !out.includes(hit)) out.push(hit);
    }
    return out;
  };
  const toNumber = v => {
    const s = String(v).trim();
    const lpa = s.match(/^(\d+(?:\.\d+)?)\s*(lpa|lakhs?|l)\b/i);
    if (lpa) return String(Math.round(parseFloat(lpa[1]) * 100000));
    if (/^immediate/i.test(s)) return '0';
    const d = s.replace(/[^\d.]/g, '');
    return d || s;
  };
  const b64ToFile = f => {
    const bin = atob(f.data);
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return new File([bytes], f.name, { type: f.type });
  };

  // Files: photo, cover letter or resume, decided by what the upload box says it wants
  const used = new Set();
  for (const f of plan.filter(p => p.kind === 'file')) {
    const el = byKey(f.key);
    if (!el || (el.files && el.files.length)) continue;
    const h = f.label;
    const imageOnly = /image|jpe?g|png/.test(el.accept || '') && !/pdf|doc/.test(el.accept || '');
    let which = /photo|picture|headshot|avatar|profile image/.test(h) || imageOnly ? 'photo'
      : /cover/.test(h) ? 'cover' : /resume|cv|curriculum/.test(h) ? 'resume' : null;
    if (!which && !used.has('resume') && /pdf/.test(el.accept || '')) which = 'resume';
    const file = which && files[which];
    if (!file || used.has(which)) {
      if (f.required) { report.needs.push(which === 'photo' ? 'Photo (add one on JobPilot\'s Profile tab)' : 'File upload'); mark(el.closest('div') || el, 'orange'); }
      continue;
    }
    try {
      const dt = new DataTransfer();
      dt.items.add(b64ToFile(file));
      el.files = dt.files;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      used.add(which);
      report.attached.push(which === 'photo' ? 'photo' : which === 'cover' ? 'cover letter' : 'resume');
    } catch (e) {
      report.needs.push('Attach your ' + which);
    }
  }

  for (const f of plan.filter(p => p.kind !== 'file')) {
    const a = f.answer;
    const keys = f.key.split('|');
    const first = byKey(keys[0]);
    if (!first) continue;
    const text = a && a.answer;
    const usable = a && text && (a.kind === 'PROFILE' || a.kind === 'AI');
    if (!usable) {
      if (f.required || (a && (a.kind === 'LEGAL' || a.kind === 'YOU'))) {
        if (!(f.value && String(f.value).trim())) {
          report.needs.push(short(f.label) + (a && a.kind === 'LEGAL' ? ' (agreement: your decision)' : ''));
          mark(first.closest('label') || first, 'orange');
        }
      }
      continue;
    }
    try {
      if (f.kind === 'radio' || f.kind === 'checkbox') {
        if (f.kind === 'checkbox' && keys.length === 1) continue; // single tick boxes are agreements: yours
        const hits = pick(f.options, text);
        if (!hits.length) { if (f.required) { report.needs.push(short(f.label)); mark(first.closest('fieldset,div') || first, 'orange'); } continue; }
        for (const i of (f.kind === 'radio' ? hits.slice(0, 1) : hits)) {
          const el = byKey(keys[i]);
          if (el && !el.checked) {
            const target = (el.id && document.querySelector(`label[for="${CSS.escape(el.id)}"]`)) || el.closest('label') || el;
            target.click();
            if (!el.checked) { el.click(); }
          }
        }
        report.filled++;
      } else if (f.kind === 'select') {
        const hits = pick(f.options, text);
        if (!hits.length) { if (f.required) { report.needs.push(short(f.label)); mark(first, 'orange'); } continue; }
        const wanted = f.options[hits[0]];
        const opt = [...first.options].find(o => o.text.replace(/\s+/g, ' ').trim() === wanted);
        if (opt) { setValue(first, opt.value); report.filled++; }
      } else {
        if (first.value && first.value.trim()) continue; // never overwrite what's already there
        let v = text;
        if (f.kind === 'number') v = toNumber(v);
        if (f.kind === 'date' && /^\d{2}\/\d{2}\/\d{4}$/.test(v)) v = `${v.slice(6)}-${v.slice(3, 5)}-${v.slice(0, 2)}`;
        setValue(first, v);
        report.filled++;
        if (a.kind === 'AI') { report.ai.push(short(f.label)); mark(first, '#2563eb'); }
      }
    } catch (e) {
      report.needs.push(short(f.label));
    }
  }
  return report;
}
