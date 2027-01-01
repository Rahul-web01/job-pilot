// Functions that run inside the job page (each frame). They must not use anything outside themselves.

function readFields() {
  // looks inside "shadow" components too (SmartRecruiters and others build forms from them)
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const labelFor = el => el.id ? el.getRootNode().querySelector(`label[for="${CSS.escape(el.id)}"]`) : null;
  const visible = el => {
    const r = el.getBoundingClientRect();
    const st = getComputedStyle(el);
    return st.visibility !== 'hidden' && st.display !== 'none' && (r.width > 0 || r.height > 0);
  };
  const clean = t => (t || '').replace(/\s+/g, ' ').trim().slice(0, 300);
  const textOf = (id, from) => { const r = from ? from.getRootNode() : document; const e = id && (r.getElementById ? r.getElementById(id) : document.getElementById(id)); return e ? e.innerText : ''; };
  const labelOf = el => {
    if (el.id) {
      const l = labelFor(el);
      if (l && clean(l.innerText)) return clean(l.innerText);
    }
    const lb = el.getAttribute('aria-labelledby');
    if (lb) { const t = clean(lb.split(/\s+/).map(id => textOf(id, el)).join(' ')); if (t) return t; }
    if (el.getAttribute('aria-label')) return clean(el.getAttribute('aria-label'));
    const wrap = el.closest('label');
    if (wrap && clean(wrap.innerText)) return clean(wrap.innerText);
    // nearest container with text before the field
    // a label right before the field, or before the row it sits in ("Expected Salary: *" above amount + currency + period)
    for (const x of el.tagName === 'SELECT' ? [el] : [el, el.parentElement]) {
      const prev = x && x.previousElementSibling;
      if (prev && prev.tagName === 'LABEL' && !prev.htmlFor && clean(prev.innerText)) return clean(prev.innerText);
    }
    const up = x => x.parentElement || (x.getRootNode() && x.getRootNode().host) || null;
    let n = up(el);
    for (let i = 0; i < 6 && n; i++, n = up(n)) {
      // stop once the box holds other fields too: their label isn't this field's
      // (the typing box of a drawn dropdown sitting over a hidden list is part of the same field, e.g. Pinpoint's Country)
      if ([...n.querySelectorAll('input:not([type=hidden]), textarea, select')]
          .filter(f => f === el || !(el.tagName === 'SELECT' && f.closest('[class*="react-select"], [class*="select__"]'))).length > 1) break;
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
    if (i.id) { const l = labelFor(i); if (l) return clean(l.innerText); }
    const w = i.closest('label');
    if (w) return clean(w.innerText);
    const sib = i.nextElementSibling || i.parentElement;
    return clean((sib && sib.innerText) || i.value);
  }
  const required = el => el.required || el.getAttribute('aria-required') === 'true' || /\*\s*$|^\*/.test(labelOf(el));

  const out = [];
  let n = 0;
  const tag = el => { if (!el.dataset.jobpilot) el.dataset.jobpilot = 'jp' + (n++) + '-' + Math.random().toString(36).slice(2, 7); return el.dataset.jobpilot; };

  for (const el of deepAll('input[type=file]')) {
    const hint = [el.id, el.name, el.accept, el.getAttribute('aria-label'), labelOf(el),
      (el.closest('fieldset,div[class*=field],div[class*=upload],div[class*=Upload],label,section') || {}).innerText]
      .filter(Boolean).join(' ').toLowerCase();
    out.push({ key: tag(el), kind: 'file', label: clean(hint).slice(0, 200), required: el.required, options: [] });
  }
  for (const el of deepAll('input:not([type=hidden]):not([type=file]):not([type=radio]):not([type=checkbox]):not([type=submit]):not([type=button]), textarea')) {
    if (!visible(el) || el.disabled || el.readOnly) continue;
    if (/search/i.test(el.name + ' ' + el.id)) continue;
    if (el.getAttribute('data-automation-id') === 'searchBox' || el.closest('[data-automation-id="multiSelectContainer"]')) continue; // Workday's multi-select: workdayPrepare picks it
    // a typed CAPTCHA ("Type below image text") is always yours: report it so the form is never submitted without it
    if (/captcha|image text|security code|characters (shown|above|below)|text in the image/i.test([el.name, el.id, el.placeholder, el.getAttribute('aria-label')].join(' '))) {
      out.push({ key: tag(el), kind: 'captcha', label: 'Type the CAPTCHA (the letters in the picture)', required: true, options: [] });
      continue;
    }
    const kind = el.tagName === 'TEXTAREA' ? 'textarea' : (el.type || 'text');
    const label = labelOf(el);
    // no label a person can see (only its code name): a helper box of some widget, e.g. an address picker's city
    if (!el.placeholder && label === clean(el.name || '')) continue;
    out.push({ key: tag(el), kind, label, required: required(el), options: [], value: el.value });
  }
  for (const el of deepAll('select')) {
    if (el.disabled) continue;
    if (!visible(el) && !visible(el.parentElement)) continue;
    const options = [...el.options].filter(o => o.value !== '' && !/^(select|choose|--)/i.test(o.text.trim())).map(o => clean(o.text));
    out.push({ key: tag(el), kind: 'select', label: labelOf(el), required: required(el), options, value: el.value });
  }
  // Workday's drop-downs are buttons that open a list (their options were read by workdayPrepare)
  for (const el of deepAll('button[aria-haspopup="listbox"][data-jp-options]')) {
    if (!visible(el) || el.disabled) continue;
    let options = [];
    try { options = JSON.parse(el.dataset.jpOptions); } catch (e) { /* none */ }
    if (!options.length) continue;
    const label = labelOf(el).replace(/\s*select one\s*/i, ' ').replace(/\brequired\b/i, '').trim();
    const now = clean(el.innerText);
    out.push({ key: tag(el), kind: 'select', label, required: /\*|required/i.test(labelOf(el) + ' ' + (el.getAttribute('aria-label') || '')) || el.getAttribute('aria-required') === 'true', options, value: /^select one$/i.test(now) ? '' : now });
  }
  const groups = new Map();
  for (const el of deepAll('input[type=radio], input[type=checkbox]')) {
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

async function fillFields(plan, files, opts) {
  // looks inside "shadow" components too (SmartRecruiters and others build forms from them)
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const labelFor = el => el.id ? el.getRootNode().querySelector(`label[for="${CSS.escape(el.id)}"]`) : null;
  opts = opts || {};
  const report = { filled: 0, attached: [], ai: [], needs: [], blocking: 0, ticked: [] };
  const byKey = k => deepAll(`[data-jobpilot="${k}"]`)[0];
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
  // "8LPA" among "Below 5 LPA" / "5-10 LPA" / "Above 10 LPA": the range that contains it (in lakhs)
  const lakhs = t => { const m = String(t).replace(/,/g, '').match(/(\d+(?:\.\d+)?)/); if (!m) return null; const n = parseFloat(m[1]); return n >= 1000 ? n / 100000 : n; };
  const rangePick = (options, answer) => {
    if (!/\d/.test(answer || '') || !/lpa|lakh|ctc|salary|\d\s*l\b|\d{5,}/i.test(answer)) return -1;
    const v = lakhs(answer);
    if (v == null) return -1;
    return options.findIndex(o => {
      const nums = (o.replace(/,/g, '').match(/\d+(?:\.\d+)?/g) || []).map(Number).map(n => n >= 1000 ? n / 100000 : n);
      if (nums.length >= 2) return v >= Math.min(nums[0], nums[1]) && v <= Math.max(nums[0], nums[1]);
      if (nums.length === 1 && /above|more than|greater|over|\+|>/i.test(o)) return v >= nums[0];
      if (nums.length === 1 && /below|less than|under|upto|up to|</i.test(o)) return v < nums[0];
      return false;
    });
  };
  const pick = (options, answer) => {
    const wanted = (answer || '').split(/\s*,\s*/).map(norm).filter(Boolean);
    const out = [];
    const ranged = rangePick(options, answer);
    if (ranged >= 0) return [ranged];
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
  const suggestBoxes = [];
  const dropdowns = [];
  const customDropdownFor = sel => {
    const r = sel.getBoundingClientRect();
    if (r.width > 2 && r.height > 2) return null; // a normal, visible list
    for (let n = sel.parentElement, i = 0; n && i < 4; i++, n = n.parentElement) {
      const input = n.querySelector('input[id*="react-select"], [class*="react-select"] input, [class*="select__input"] input, input[role=combobox]');
      if (input && input !== sel) return input;
    }
    return null;
  };
  const used = new Set();
  // a "fill the form from your resume" box (SmartRecruiters' Easy Apply) re-fills the form and invents entries it
  // can't complete; when the form has a plain resume box as well, use that one
  const autofillBox = el => { for (let n = el, i = 0; n && i < 7; i++, n = n.parentElement || (n.getRootNode() && n.getRootNode().host)) {
    if (/easy apply|autocomplete your application|autofill (your|the) application|apply with indeed/i.test((n.innerText || '').slice(0, 300))) return true; } return false; };
  const photoBox = (p, el) => /photo|picture|headshot|avatar|profile image/.test(p.label || '')
    || (/image|jpe?g|png/.test(el.accept || '') && !/pdf|doc/.test(el.accept || ''));
  // skip the autofill box only when another box can take the resume (a photo box can't)
  const skipAutofill = plan.filter(p => p.kind === 'file').some(p => { const e = byKey(p.key); return e && !autofillBox(e) && !photoBox(p, e); });
  for (const f of plan.filter(p => p.kind === 'file')) {
    const el = byKey(f.key);
    if (!el || (el.files && el.files.length)) continue;
    if (skipAutofill && autofillBox(el)) continue;
    const h = f.label;
    const imageOnly = /image|jpe?g|png/.test(el.accept || '') && !/pdf|doc/.test(el.accept || '');
    let which = /photo|picture|headshot|avatar|profile image/.test(h) || imageOnly ? 'photo'
      : /cover/.test(h) ? 'cover' : /resume|cv|curriculum/.test(h) ? 'resume' : null;
    // an upload box that doesn't say what it wants (Manatal's is just "Choose file"): the resume, unless it only takes images
    if (!which && !used.has('resume') && !imageOnly) which = 'resume';
    const file = which && files[which];
    if (!file || used.has(which)) {
      if (f.required) { report.blocking++; report.needs.push(which === 'photo' ? 'Photo (add one on JobPilot\'s Profile tab)' : 'File upload'); mark(el.closest('div') || el, 'orange'); }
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

  for (const f of plan.filter(p => p.kind === 'captcha')) {
    report.blocking++;
    report.needs.push(f.label);
    mark(byKey(f.key), 'orange');
  }
  for (const f of plan.filter(p => p.kind !== 'file' && p.kind !== 'captcha')) {
    const a = f.answer;
    const keys = f.key.split('|');
    const first = byKey(keys[0]);
    if (!first) continue;
    const text = a && a.answer;
    const usable = a && text && (a.kind === 'PROFILE' || a.kind === 'AI');
    if (!usable) {
      if (f.required || (a && (a.kind === 'LEGAL' || a.kind === 'YOU'))) {
        if (!(f.value && String(f.value).trim())) {
          if (f.kind === 'checkbox' && keys.length === 1 && opts.tickConsent
              && /agree|consent|privacy|terms|acknowledge|accurate|true and correct|confirm|process (my|your) personal (information|data)|data protection|gdpr/i.test(f.label)
              && !/newsletter|marketing|promotion|offers|updates by (sms|whatsapp)|subscribe/i.test(f.label)) {
            if (!first.checked) { ((first.id && labelFor(first)) || first).click(); if (!first.checked) first.click(); }
            if (first.checked) { report.ticked.push(short(f.label)); continue; }
          }
          if (f.required) report.blocking++;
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
        if (!hits.length) { if (f.required) { report.blocking++; report.needs.push(short(f.label)); mark(first.closest('fieldset,div') || first, 'orange'); } continue; }
        for (const i of (f.kind === 'radio' ? hits.slice(0, 1) : hits)) {
          const el = byKey(keys[i]);
          if (el && !el.checked) {
            const target = (el.id && labelFor(el)) || el.closest('label') || el;
            target.click();
            if (!el.checked) { el.click(); }
          }
        }
        report.filled++;
      } else if (f.kind === 'select') {
        const hits = pick(f.options, text);
        if (!hits.length) { if (f.required) { report.blocking++; report.needs.push(short(f.label)); mark(first, 'orange'); } continue; }
        const wanted = f.options[hits[0]];
        if (first.tagName === 'BUTTON') { // Workday: open the list and click the option, as a person would
          if (first.innerText.replace(/\s+/g, ' ').trim() === wanted) { report.filled++; continue; }
          first.click();
          let opt = null;
          for (let w = 0; w < 10 && !opt; w++) {
            await new Promise(r => setTimeout(r, 300));
            opt = [...document.querySelectorAll('[role=listbox] [role=option]')].find(o => o.getBoundingClientRect().width > 0 && o.innerText.replace(/\s+/g, ' ').trim() === wanted);
          }
          if (opt) {
            opt.scrollIntoView({ block: 'center' });
            // some Workday lists (Phone Device Type) act on the press, not the click
            for (const t of ['pointerdown', 'mousedown', 'pointerup', 'mouseup']) opt.dispatchEvent(new MouseEvent(t, { bubbles: true, cancelable: true, view: window }));
            opt.click();
            await new Promise(r => setTimeout(r, 700));
            if (first.innerText.replace(/\s+/g, ' ').trim() === wanted) report.filled++;
            else if (f.required) { report.blocking++; report.needs.push(short(f.label)); mark(first, 'orange'); }
          }
          else if (f.required) { report.blocking++; report.needs.push(short(f.label)); mark(first, 'orange'); }
          continue;
        }
        const opt = [...first.options].find(o => o.text.replace(/\s+/g, ' ').trim() === wanted);
        if (opt) { setValue(first, opt.value); report.filled++; }
        // a custom dropdown drawn over this hidden list (react-select: Pinpoint's Country): it ignores the hidden list,
        // so it gets typed into and its option picked, like a person would
        const box = customDropdownFor(first);
        if (box) dropdowns.push([box, wanted]);
      } else {
        if (first.value && first.value.trim()) continue; // never overwrite what's already there
        let v = text;
        if (f.kind === 'number') v = toNumber(v);
        if (f.kind === 'date' && /^\d{2}\/\d{2}\/\d{4}$/.test(v)) v = `${v.slice(6)}-${v.slice(3, 5)}-${v.slice(0, 2)}`;
        setValue(first, v);
        // a box that offers suggestions (SmartRecruiters' City): remember it, a suggestion gets picked below
        if (first.getAttribute('role') === 'combobox' || first.getAttribute('aria-autocomplete') || first.getAttribute('aria-controls')
            || first.getAttribute('list') || /city|location|town|institution|university|college|school/i.test(f.label)) suggestBoxes.push([first, v]);
        report.filled++;
        if (a.kind === 'AI') { report.ai.push(short(f.label)); mark(first, '#2563eb'); }
      }
    } catch (e) {
      if (f.required) report.blocking++;
      report.needs.push(short(f.label));
    }
  }
  // custom dropdowns: type the answer, then pick the option that matches
  for (const [input, text] of dropdowns) {
    try {
      input.focus();
      // in a background tab focus() does nothing, so the dropdown is opened the way a mouse press on it does
      input.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
      input.dispatchEvent(new FocusEvent('focus'));
      const control = input.closest('[class*="__control"], [class*="-control"]') || input;
      control.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, button: 0 }));
      input.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, button: 0 }));
      setValue(input, ''); // the box may already hold the text (typed as a plain box): it only reacts to a change
      await new Promise(r => setTimeout(r, 150));
      setValue(input, text);
      await new Promise(r => setTimeout(r, 900));
      const want = norm(text);
      const options = deepAll('[class*="option"], [role=option]').filter(o => { const b = o.getBoundingClientRect(); return b.width > 0 && b.height > 0; });
      const hit = options.find(o => norm(o.innerText) === want) || options.find(o => norm(o.innerText).startsWith(want));
      if (hit) {
        hit.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
        hit.click();
      } else {
        input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, bubbles: true }));
      }
      await new Promise(r => setTimeout(r, 400));
    } catch (e) { /* leave it */ }
  }
  // pick the matching suggestion for boxes that want one ("Lucknow" -> "Lucknow, Uttar Pradesh, India")
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  for (const [el, v] of suggestBoxes) {
    el.focus();
    el.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    await sleep(1200);
    const want = norm(v);
    // the suggestion list: proper options if the site marks them, otherwise any small visible item starting with the text
    let options = deepAll('[role=option], [role=listbox] li, ul[class*=suggest i] li, ul[class*=autocomplete i] li, [class*=dropdown i] li').filter(shown);
    if (!options.some(o => norm(o.innerText).startsWith(want))) {
      options = deepAll('li, div, span, a, button').filter(o => shown(o) && o !== el && !o.contains(el)
        && norm(o.innerText).startsWith(want) && norm(o.innerText) !== want && (o.innerText || '').length < 80 && !o.querySelector('li, div'));
    }
    const hit = options.find(o => norm(o.innerText).startsWith(want) && /india/i.test(o.innerText))
      || options.find(o => norm(o.innerText).startsWith(want))
      || deepAll('[role=option], li, a, button, span').filter(shown).find(o => /fill (it )?in manually|enter (it )?manually|use .{0,60}as (typed|is)|add ["“]|can'?t find|cannot find/i.test(o.innerText || ''));
    if (hit) { hit.click(); report.filled++; await sleep(500); continue; }
    // no suggestion for the full name (e.g. a college listed as "BBD University, Lucknow"): type its first two words
    // and take only a suggestion that contains them all, so it's never someone else's institution
    const words = want.split(' ').filter(w => w.length > 2).slice(0, 2);
    if (words.length === 2 && /institution|university|college|school/i.test((el.getAttribute('aria-label') || '') + ' ' + (el.name || '') + ' ' + (el.id || '') + ' ' + v)) {
      setValue(el, '');
      await sleep(200);
      setValue(el, v.split(/\s+/).slice(0, 2).join(' '));
      el.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
      await sleep(1500);
      const near = deepAll('[role=option], [role=listbox] li, li, div, span').filter(o => shown(o) && o !== el && !o.contains(el) && (o.innerText || '').length < 120 && !o.querySelector('li, div')
        && words.every(w => norm(o.innerText).includes(w)));
      if (near[0]) { near[0].click(); report.filled++; await sleep(500); }
      else { setValue(el, v); } // put the full name back
    }
  }
  // boxes the site still calls invalid although they hold text, where it wants a suggestion picked (Institution, Company)
  for (const el of deepAll('input[aria-invalid=true]').filter(e => shown(e) && e.value && e.value.trim())) {
    const host = el.getRootNode().host;
    if (!(el.getAttribute('role') === 'combobox' || el.getAttribute('aria-autocomplete') || (host && /autocomplete|combo/i.test(host.tagName)))) continue;
    const v = el.value;
    el.focus();
    setValue(el, '');
    setValue(el, v);
    await sleep(1500);
    const want = norm(v);
    const items = deepAll('[role=option], li').filter(o => shown(o) && !o.contains(el));
    const hit = items.find(o => norm(o.innerText) === want) || items.find(o => norm(o.innerText).startsWith(want))
      || items.find(o => /fill (it )?in manually|enter (it )?manually|use .{0,40}as (typed|is)|can'?t find|cannot find|add ["“]?/i.test(o.innerText || ''));
    if (hit) { hit.click(); report.filled++; await sleep(800); }
  }
  // a phone country-code picker left empty (SmartRecruiters empties it after reading the resume): pick India +91
  for (const cc of deepAll('[aria-label="Country code" i], [aria-label*="country code" i]').filter(shown)) {
    const txt = (cc.innerText || cc.value || '').trim();
    if (/\+91|india/i.test(txt)) continue;
    cc.click();
    await sleep(800);
    const opt = deepAll('[role=option], li, [class*=option i]').filter(shown).find(o => /\bindia\b.*\+91|\+91.*\bindia\b|^\+91$/i.test((o.innerText || '').replace(/\s+/g, ' ').trim()));
    if (opt) { opt.click(); report.filled++; await sleep(500); }
    else document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  }
  // money boxes next to a salary: Indian Rupee and per year, never the list's first entry (that was "Barbados dollar, Hourly")
  for (const sel of deepAll('select')) {
    const opts = [...sel.options];
    const rupee = opts.find(o => /indian rupee|^inr\b|\binr$|₹/i.test(o.text.trim()));
    if (rupee && sel.value !== rupee.value) { setValue(sel, rupee.value); report.filled++; }
    const yearly = opts.find(o => /^(yearly|annually|annual|per year|per annum|year)$/i.test(o.text.trim()));
    if (yearly && opts.some(o => /^hourly$|^per hour$/i.test(o.text.trim())) && sel.value !== yearly.value) { setValue(sel, yearly.value); report.filled++; }
  }
  return report;
}


/** What the page looks like now: success message, errors, a human check waiting, how many form fields. */
function pageState(successBefore) {
  // looks inside "shadow" components too (SmartRecruiters and others build forms from them)
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const labelFor = el => el.id ? el.getRootNode().querySelector(`label[for="${CSS.escape(el.id)}"]`) : null;
  const visible = el => { const r = el.getBoundingClientRect(); const st = getComputedStyle(el); return st.visibility !== 'hidden' && st.display !== 'none' && r.width > 0 && r.height > 0; };
  const text = (document.body && document.body.innerText) || '';
  const success = /thank(s| you) for (applying|your application|submitting|your interest in joining)|application (successfully )?(submitted|received|sent)|we('ll| will) be in touch|your application is (on its way|in)|applied successfully|application (was |has been )?(successfully )?(submitted|received|sent|complete)|we('ve| have) received your application|successfully (submitted|applied)|you('ve| have) (successfully )?applied/i;
  const errors = [...deepAll('[role=alert], [aria-live=assertive], .error, .errors, [class*=error i], [class*=invalid i]')]
    .filter(e => visible(e) && !e.querySelector('input,textarea,select'))
    .map(e => e.innerText.replace(/\s+/g, ' ').trim()).filter(t => t && t.length < 200)
    // live regions also announce good news (Workday: "resume.pdf: Successfully Uploaded!"): not a refusal
    .filter(t => !/^[^]*\b(successfully|uploaded|saved)\b[^]*$/i.test(t) || /\b(error|fail|invalid|required|not|couldn)/i.test(t));
  // inside a CAPTCHA widget's own frame (the small "I am human" box): that frame alone never means a check is waiting
  const widgetFrame = window !== window.top && /hcaptcha\.com|recaptcha|google\.com|challenges\.cloudflare\.com/.test(location.hostname + location.pathname);
  const challenge = !widgetFrame && ([...deepAll('iframe')].some(f => visible(f) && f.getBoundingClientRect().height > 120
    && /recaptcha\/api2\/bframe|recaptcha\/enterprise\/bframe|hcaptcha\.com.*challenge|challenges\.cloudflare\.com/.test(f.src || ''))
    || [...deepAll('iframe')].some(f => /captcha-delivery\.com/.test(f.src || ''))
    || !!document.querySelector('script[src*="captcha-delivery.com"]')
    // a whole page that is a bot check (DataDome). Not hCaptcha/Turnstile boxes embedded in a form: they stay on the page
    // after you tick them (Lever's), so they don't mean a check is still waiting
    || /captcha-delivery\.com$/.test(location.hostname)
    || /^(just a moment|attention required|security check|access denied)/i.test(document.title)
    || /verify(ing)? you are (a )?human|are you a robot|complete the security check|checking your browser|performing security verification|press (&|and) hold|enable js and disable any ad blocker|you have been blocked/i.test(text.slice(0, 3000)));
  const fields = [...deepAll('input:not([type=hidden]):not([type=submit]):not([type=button]), textarea, select')].filter(visible).length;
  const login = [...deepAll('input[type=password]')].some(visible)
    || /\/(log-?in|sign-?in|sign-?up|register|auth|oauth|account\/create)\b/i.test(location.pathname)
    // job sites that want you signed in before applying (Shine's "Sign in to Apply", Apna's phone number + OTP)
    || /sign ?in to apply|log ?in to apply|register to apply|sign ?in to continue|login to continue|enter (your )?mobile number|get otp|send otp|verify (your )?(mobile|phone)/i.test(text.slice(0, 3000));
  const said = (text.match(new RegExp('[^.!\\n]{0,80}(' + success.source + ')[^.!\\n]{0,80}', 'i')) || [''])[0].replace(/\s+/g, ' ').trim();
  // Wellfound, Shine and Apna turn their Apply button into "Applied" once the application is in
  const wellfoundApplied = /(wellfound\.com|shine\.com|apna\.co)$/.test(location.hostname)
    && [...deepAll('button, [role=button], [data-apply-trigger], span, div')].some(b => visible(b) && b.children.length < 3
      && /^\W*(applied|already applied|application sent|applied successfully)\W*$/i.test((b.innerText || b.textContent || '').trim()) && !b.closest('nav, header'));
  return { said: said || (wellfoundApplied ? location.hostname.replace(/^www\./, '') + ' shows this job as Applied' : ''), textLen: text.trim().length, login, success: (success.test(text) || wellfoundApplied) && !successBefore, successText: success.test(text), urlDone: window === window.top && /thank|success|confirm|submitted|complete/i.test(location.pathname + location.hash)
    // Naukri's "applied" page (its company-site link can apply through Naukri): multiApplyResp 200/202 = sent
    || /naukri\.com\/myapply\/showAcp/.test(location.href) && /multiApplyResp=.*(%22|")\d+(%22|"):20[02]/i.test(location.href),
    errors: [...new Set(errors)].slice(0, 5), challenge, fields, url: location.href };
}

/** On a job page without the form yet: press its Apply button. Returns what it pressed, or null. */
function clickApply() {
  // looks inside "shadow" components too
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const visible = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden'; };
  // "Apply Now →": arrows and icons around the words don't count
  const label = el => (el.innerText || el.getAttribute('aria-label') || el.textContent || '').replace(/[‘’]/g, "'").replace(/[^\w\s'&.-]+/g, ' ').replace(/\s+/g, ' ').trim();
  // Shine marks its Apply button; it's switched off ("inert") until the page has finished loading
  const marked = deepAll('[data-apply-trigger="true"]').find(visible);
  if (marked) {
    if (marked.closest('[inert]') || marked.disabled) return null; // not ready yet: asked again in a few seconds
    marked.scrollIntoView({ block: 'center' });
    marked.click();
    return label(marked) || 'Apply Now';
  }
  // most specific first: a pop-up's "I'm ready to apply" beats the page's own "Apply now" behind it
  const ranked = [
    /^i'?m ready to apply$|^continue to apply(lication)?$|^proceed to apply(lication)?$|^continue (your |my )?application$/i,
    /^apply (for|to) (this |the )?(job|position|role|opening)$|^apply on (the )?company('?s)? (site|website)$/i,
    /^(easy|quick) apply$|^i'?m interested$/i,
    /^apply( now| here| online)?$/i,
  ];
  // Wellfound: "Apply now" opens the application (a plain "Apply" there is a heading/tab)
  if (/wellfound\.com$/.test(location.hostname)) ranked.unshift(/^apply now$/i);
  // on LinkedIn and Naukri, never their own one-click apply: only the button to the company's own site
  if (/(^|\.)(linkedin\.com|naukri\.com)$/.test(location.hostname)) {
    ranked.splice(0, ranked.length, /^continue( to apply)?$/i, /^apply on (the )?company('?s)? (site|website)$/i, ...(/linkedin/.test(location.hostname) ? [/^apply$/i] : []));
  }
  const all = deepAll('a, button, [role=button]').filter(visible).filter(el => !/easy apply/i.test(label(el) + ' ' + (el.getAttribute('aria-label') || ''))
    || !/(linkedin|naukri)\./.test(location.hostname));
  let hit = null;
  for (const re of ranked) { hit = all.find(el => re.test(label(el))); if (hit) break; }
  // LinkedIn's company-site button: its words can carry hidden text ("Apply Apply to … on company website"), so
  // also find it by its description or its own marks, never the Easy Apply one
  if (!hit && /(^|\.)linkedin\.com$/.test(location.hostname)) {
    hit = all.find(el => /on (the )?company('?s)? (site|website)/i.test((el.getAttribute('aria-label') || '') + ' ' + label(el))
      || (/jobs-apply-button|job-apply-button|externalApply/i.test((el.className && el.className.baseVal === undefined ? el.className : '') + ' ' + (el.getAttribute('data-view-name') || '') + ' ' + (el.href || ''))
        && !/easy apply/i.test(label(el) + ' ' + (el.getAttribute('aria-label') || ''))));
  }
  if (!hit) return null;
  if (hit.tagName === 'A' && hit.target === '_blank' && hit.href) { location.href = hit.href; return label(hit); }
  // a full mouse press (some sites, e.g. Wellfound, open their form on pointer events, not a bare click)
  const r = hit.getBoundingClientRect();
  const at = { bubbles: true, cancelable: true, view: window, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2, button: 0 };
  hit.scrollIntoView({ block: 'center' });
  for (const type of ['pointerover', 'pointerenter', 'mouseover', 'pointerdown', 'mousedown', 'pointerup', 'mouseup']) {
    hit.dispatchEvent(type.startsWith('pointer') ? new PointerEvent(type, { ...at, pointerType: 'mouse', isPrimary: true }) : new MouseEvent(type, at));
  }
  hit.click();
  return label(hit);
}

/** Where the job's own page says it is, if that's a place you skip (Bangalore, Mumbai). */
function skippedPlace(places) {
  const top = ((document.body && document.body.innerText) || '').slice(0, 1500);
  const list = (places || []).filter(Boolean).map(p => p.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  if (!list.length) return null;
  const m = top.match(new RegExp('\\b(' + list.join('|') + ')\\b', 'i'));
  return m ? m[1] : null;
}

/** Press the Upload/Save button of a "crop your photo" box, if one opened. */
function confirmDialogs() {
  // looks inside "shadow" components too (SmartRecruiters and others build forms from them)
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const labelFor = el => el.id ? el.getRootNode().querySelector(`label[for="${CSS.escape(el.id)}"]`) : null;
  const dialogs = [...deepAll('[role=dialog], [aria-modal=true], .modal')].filter(d => d.getBoundingClientRect().height > 0);
  for (const d of dialogs) {
    if (!/crop|photo|image|picture/i.test(d.innerText || '')) continue;
    const b = [...d.querySelectorAll('button')].find(b => /^(upload|save|crop|done|ok|confirm|apply)$/i.test(b.innerText.trim()));
    if (b) { b.click(); return true; }
  }
  return false;
}

/** Press the form's Submit (or Next) button. Returns {pressed, final} or null when there is none. */
function pressSubmit() {
  // looks inside "shadow" components too (SmartRecruiters and others build forms from them)
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const labelFor = el => el.id ? el.getRootNode().querySelector(`label[for="${CSS.escape(el.id)}"]`) : null;
  const visible = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden'; };
  const label = el => [el.innerText, el.value, el.getAttribute('aria-label'), el.textContent, el.getRootNode().host && el.getRootNode().host.innerText]
    .map(t => (t || '').replace(/\s+/g, ' ').trim()).find(Boolean) || '';
  const account = /sign ?up|sign ?in|log ?in|register|create (an )?account|subscribe|search|google|linkedin|continue with/i;
  const buttons = [...deepAll('button, input[type=submit], [role=button], [class*=submit i], [data-test*=submit i], [data-testid*=submit i]')]
    .filter(b => visible(b) && !b.disabled && b.getAttribute('aria-disabled') !== 'true' && !account.test(label(b)));
  const nextRe = /^(next( step)?|continue|save (and|&) (continue|next)|submit profile( (and|&) continue)?|continue to (the )?(next( step)?|review)|review( (and|&) apply| application)?|proceed|verify|send (new )?code)$/i;
  const finalRe = /^(submit( (your |my )?application)?|send( (my )?application)?|apply( now)?|finish|complete( application)?)$/i;
  // the button of the form being filled beats the page's own "Apply now" at the top (Workable has both)
  const inForm = b => !!(b.closest('form') && b.closest('form').querySelector('input:not([type=hidden]), textarea, select'));
  const ranked = [
    b => /^submit( (your |my |the )?application)?$|^send( (my )?application)?$/i.test(label(b)),
    b => inForm(b) && finalRe.test(label(b)),
    b => inForm(b) && b.type === 'submit',
    b => finalRe.test(label(b)),
  ];
  let b = null;
  for (const test of ranked) { b = buttons.find(b => test(b) && !nextRe.test(label(b))); if (b) break; }
  let final = true;
  if (!b) { b = buttons.find(b => nextRe.test(label(b))); final = false; }
  if (!b) return null;
  b.scrollIntoView({ block: 'center' });
  b.click();
  return { pressed: label(b), final };
}


/** The buttons and links a person can see, for the log when something gets stuck. */
function visibleButtons() {
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  return deepAll('a, button, [role=button], input[type=submit]').filter(e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; })
    .map(e => ([e.innerText, e.value, e.getAttribute('aria-label'), e.textContent, e.getRootNode().host && e.getRootNode().host.innerText]
      .map(t => (t || '').replace(/\s+/g, ' ').trim()).find(Boolean) || '').slice(0, 40)).filter(Boolean)
    .filter((t, i, a) => a.indexOf(t) === i).slice(0, 60);
}


/** Why a form can't be submitted: every button (also disabled or hidden ones) and the boxes the site marks invalid. */
function submitDiagnostics() {
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const text = e => ([e.innerText, e.value, e.getAttribute('aria-label'), e.textContent, e.getRootNode().host && e.getRootNode().host.innerText]
    .map(t => (t || '').replace(/\s+/g, ' ').trim()).find(Boolean) || '').slice(0, 30);
  const buttons = deepAll('button, input[type=submit], [role=button]').map(b => {
    const r = b.getBoundingClientRect();
    return text(b) + (b.disabled || b.getAttribute('aria-disabled') === 'true' ? ' (disabled)' : '') + (r.width === 0 ? ' (hidden)' : '') + ' <' + (b.getRootNode().host ? b.getRootNode().host.tagName.toLowerCase() + '>' : b.tagName.toLowerCase() + '>');
  }).filter(t => !/^ ?</.test(t) && !/^(edit|delete) /i.test(t) && !/\(hidden\)|date-picker|^clear value/i.test(t)).slice(-25);
  const invalid = deepAll('[aria-invalid=true], :invalid').filter(e => e.tagName !== 'FORM' && e.tagName !== 'FIELDSET')
    .map(e => {
      const host = e.getRootNode().host;
      const name = e.getAttribute('aria-label') || (host && (host.getAttribute('label') || host.getAttribute('aria-label'))) || e.name || e.id || e.placeholder || e.tagName;
      const box = e.closest('[class*=field i], [class*=element i]') || (host && host.parentElement);
      return (name + ' / ' + (e.value ? 'has value' : 'EMPTY') + ' / ' + ((box && box.innerText) || '').replace(/\s+/g, ' ').trim().slice(0, 50)).slice(0, 110);
    }).slice(0, 15);
  window.scrollTo(0, document.documentElement.scrollHeight);
  return { buttons, invalid };
}


/** Press Save/Done in an entry the site opened inline (SmartRecruiters' education box). */
function pressSaveInline() {
  const deepAll = sel => { const out = []; const walk = root => { out.push(...root.querySelectorAll(sel)); for (const e of root.querySelectorAll('*')) if (e.shadowRoot) walk(e.shadowRoot); }; walk(document); return out; };
  const label = el => [el.innerText, el.value, el.getAttribute('aria-label'), el.textContent, el.getRootNode().host && el.getRootNode().host.innerText]
    .map(t => (t || '').replace(/\s+/g, ' ').trim()).find(Boolean) || '';
  const b = deepAll('button, [role=button]').find(x => { const r = x.getBoundingClientRect(); return r.width > 0 && /^(save|done)$/i.test(label(x)) && !x.disabled; });
  if (!b) return null;
  b.click();
  return label(b);
}

// ---- job sites read in your own Chrome (LinkedIn, Naukri, Wellfound) -----------------------------------------

/** On a search results page: scrolls the list so more jobs load. */
async function scrollJobList() {
  for (let round = 0; round < 6; round++) {
    for (const el of document.querySelectorAll('div, ul, section, main')) {
      if (el.scrollHeight > el.clientHeight + 200 && el.clientHeight > 200 && /(auto|scroll)/.test(getComputedStyle(el).overflowY)) el.scrollTop += 1200;
    }
    window.scrollBy(0, 1500);
    await new Promise(r => setTimeout(r, 900));
  }
  return true;
}

/** On a search results page: the jobs it lists, as {id, url, easy} (easy = a one-click "Easy Apply" job). */
function readJobList(board) {
  const out = new Map();
  const add = (id, url, card) => {
    if (!id || out.has(id)) return;
    const t = (card && card.innerText) || '';
    const title = (t.split('\n').map(x => x.trim()).find(x => x.length > 3) || '').slice(0, 150);
    out.set(id, { id, url, title, easy: /easy apply/i.test(t), applied: /\bapplied\b/i.test(t) });
  };
  if (board === 'linkedin') {
    for (const el of document.querySelectorAll('[data-job-id], [data-occludable-job-id]')) {
      const id = el.getAttribute('data-job-id') || el.getAttribute('data-occludable-job-id');
      if (/^\d+$/.test(id || '')) add(id, `https://www.linkedin.com/jobs/view/${id}/`, el.closest('li') || el);
    }
    // LinkedIn's newer pages link cards as ...?currentJobId=123 and name jobs urn:li:fsd_jobPosting:123 / jobPosting:123
    for (const a of document.querySelectorAll('a[href*="currentJobId="]')) {
      const m = String(a.href).match(/currentJobId=(\d{6,})/);
      if (m) add(m[1], `https://www.linkedin.com/jobs/view/${m[1]}/`, a.closest('li') || a);
    }
    for (const el of document.querySelectorAll('[data-entity-urn*="jobPosting"], [data-urn*="jobPosting"], [componentkey*="jobPosting"], [data-view-tracking-scope]')) {
      const m = (el.getAttribute('data-entity-urn') || el.getAttribute('data-urn') || el.getAttribute('componentkey') || '').match(/jobPosting:(\d{6,})/);
      if (m) add(m[1], `https://www.linkedin.com/jobs/view/${m[1]}/`, el.closest('li') || el);
    }
    if (out.size < 5) { // the list didn't match any known shape: every job id the page mentions
      for (const m of (document.body.innerHTML.match(/(?:jobPosting(?:%3A|:)|currentJobId=|\/jobs\/view\/)(\d{8,})/g) || [])) {
        const id = m.match(/(\d{8,})$/)[1];
        add(id, `https://www.linkedin.com/jobs/view/${id}/`, null);
      }
    }
    for (const a of document.querySelectorAll('a[href*="/jobs/view/"]')) {
      const m = String(a.href).match(/\/jobs\/view\/(?:[^/?]*-)?(\d{6,})/);
      if (m) add(m[1], `https://www.linkedin.com/jobs/view/${m[1]}/`, a.closest('li') || a);
    }
  } else if (board === 'naukri') {
    for (const a of document.querySelectorAll('a[href*="job-listings-"]')) {
      const m = String(a.href).match(/job-listings-[^?#]*?-(\d{6,})(?:[?#]|$)/);
      if (m) add(m[1], a.href.split(/[?#]/)[0], a.closest('[class*="srp-jobtuple"], [class*="jobTuple"], article, li') || a);
    }
  } else if (board === 'wellfound') {
    for (const a of document.querySelectorAll('a[href*="/jobs/"]')) {
      const m = String(a.href).match(/wellfound\.com\/jobs\/(\d+)(-[^?#]*)?/);
      if (m) add(m[1], `https://wellfound.com/jobs/${m[1]}${m[2] || ''}`, a.closest('[class*="styles_component"], [data-test*="Startup"], li, article') || a);
    }
  }
  if (board === 'indeed') {
    for (const el of document.querySelectorAll('[data-jk], a[href*="jk="]')) {
      const id = el.getAttribute('data-jk') || (String(el.href || '').match(/[?&]jk=([a-f0-9]{8,})/) || [])[1];
      if (id) add(id, `https://in.indeed.com/viewjob?jk=${id}`, el.closest('li, [class*="job_seen_beacon"], [class*="cardOutline"]') || el);
    }
  }
  if (board === 'hiringcafe') {
    // hiring.cafe's own job pages (opened later; each has the link to the company's posting)
    for (const a of document.querySelectorAll('a[href*="/job/"], a[href*="/viewjob/"], a[href*="/jobs/"]')) {
      const m = String(a.href).match(/(?:hiring\.cafe|hiringcafe\.com)\/(?:view)?jobs?\/([^/?#]+)/);
      if (m) add(m[1], String(a.href).replace(/[?#].*$/, ''), a.closest('article, li, [class*="card"], [class*="Card"]') || a.parentElement);
    }
    // each job links straight to the company's own posting (Greenhouse, Lever, Workday…): that link is the job
    for (const a of document.querySelectorAll('a[href^="http"]')) {
      const href = String(a.href);
      if (/hiring\.cafe|hiringcafe|employers|tally\.so|forms|typeform|cloudflare|google\.|apple\.com|twitter\.|x\.com|linkedin\.com\/(company|in)\/|facebook|instagram|discord|reddit|youtube|mailto:/i.test(href)) continue;
      const id = href.replace(/^https?:\/\//, '').replace(/[?#].*$/, '').replace(/\/$/, '').slice(0, 180);
      if (id.split('/').length < 2) continue; // a company's home page, not a job
      add(id, href.replace(/[?#].*$/, ''), a.closest('article, li, [class*="card"], [class*="Card"]') || a.parentElement);
    }
  }
  // Foundit: its result cards have no links; each card's id is the job's number (foundit.in/job/<id> opens it)
  if (board === 'foundit') {
    for (const c of document.querySelectorAll('div.cardContainer[id]')) {
      if (/^\d{5,}$/.test(c.id)) add(c.id, 'https://www.foundit.in/job/' + c.id, c);
    }
  }
  // other job sites (Foundit, TimesJobs, Hirist, Freshersworld, Instahyre, Glassdoor…): links on the same site that
  // look like one job's page (a job word in the address and an id or a long name at the end)
  if (!['linkedin', 'naukri', 'wellfound', 'indeed', 'hiringcafe'].includes(board)) {
    const host = location.hostname.replace(/^www\./, '');
    for (const a of document.querySelectorAll('a[href]')) {
      const href = String(a.href).replace(/#.*$/, '');
      let u; try { u = new URL(href); } catch (e) { continue; }
      if (u.hostname.replace(/^www\./, '') !== host) continue;
      const path = u.pathname;
      if (!/job|vacanc|opening|position|career/i.test(path) || /search|srch_|srp|results|login|register|signup|companies|category|location|jobs-in-|\/jobs\/?$/i.test(path)) continue;
      const last = path.replace(/\/$/, '').split('/').pop();
      if (!/\d{5,}/.test(last + u.search) && last.split('-').length < 4) continue;
      const id = (path + (/(jobid|id|jk)=/i.test(u.search) ? u.search : '')).slice(0, 180);
      add(id, u.origin + id, a.closest('article, li, [class*="card"], [class*="Card"], [class*="tuple"], [class*="job"]') || a);
    }
  }
  const signIn = /authwall|\/login|\/signup|\/uas\/|checkpoint/i.test(location.href)
    || (board !== 'naukri' && out.size === 0 && /sign in|log in|join now|sign up/i.test((document.body.innerText || '').slice(0, 3000)));
  // a sample of the page's links, for the log when a list reads thin (so the reader can be fixed for that site)
  const links = [...new Set([...document.querySelectorAll('a[href]')].map(a => String(a.href).replace(/[?#].*$/, '')))].slice(0, 40);
  return { jobs: [...out.values()], signIn, url: location.href, links };
}

/**
 * Google Jobs: opens each listing on the results page in turn and keeps the ones with an "Apply on …" link to the
 * company's own hiring site (job aggregators like Shine, Cutshort or Adzuna are left out). Nothing is clicked but the
 * listings themselves.
 */
async function readGoogleJobs(max) {
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const vis = e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const AGGREGATOR = /google\.|gstatic|cutshort|adzuna|jobleads|shine\.com|naukri|linkedin|indeed|jooble|bebee|jobrapido|foundit|monster|glassdoor|rozgar|applyx|fundocareer|growasengineers|timesjobs|internshala|instahyre|wellfound|simplyhired|ziprecruiter|talent\.com|jobsora|whatjobs|careerjet|freshersworld|apna\.co|workindia|hirist|iimjobs|expertini|learn4good|sarkari|teamlease|placementindia|quikr|unstop|dice\.com|builtin|remoterocketship|himalayas|workingnomads|jobicy|weworkremotely|remoteok|levels\.fyi|lensa|jobgether|startup\.jobs|bayt|kitjob|jobsearch|hirect|careesma|jobted|jora|recruit\.net|joblum|grabjobs|hiringcafe|hiring\.cafe|ycombinator|workable\.com\/j|jobs\.workable|jobvertise|trabajo|jobisjob|mitula|neuvoo|jobtome|getwork|myjobmag|joinrise|tealhq|wizbii|resume|clickindia|olx/i;
  const ATS = /greenhouse\.io|lever\.co|ashbyhq\.com|smartrecruiters\.com|apply\.workable\.com|recruitee\.com|breezy\.hr|pinpointhq\.com|rippling\.com|keka\.com|darwinbox\.|zohorecruit\.|freshteam\.com|myworkdayjobs\.com|bamboohr\.com|teamtailor\.com|personio\.|jobvite\.com|icims\.com|successfactors\.|taleo\.net|oraclecloud\.com|applytojob\.com|turbohire\.co|careers-page\.com|kekahire|hirehive|jazzhr|comeet|eightfold\.ai|phenompeople|avature\.net/i;
  if (/sorry|unusual traffic|captcha/i.test(document.title + ' ' + (document.body.innerText || '').slice(0, 500))) return { jobs: [], blocked: true };
  for (let i = 0; i < 3; i++) { window.scrollBy(0, 3000); await sleep(800); } // more listings load as the list scrolls
  const cards = [...document.querySelectorAll('div[role=button]')].filter(e => / via [A-Z]/.test(e.innerText || '') && (e.innerText || '').length < 400);
  const jobs = [];
  let seen = 0;
  for (const c of cards.slice(0, max)) {
    c.scrollIntoView({ block: 'center' });
    c.click();
    await sleep(1500 + Math.random() * 800);
    const g = [...document.querySelectorAll('[aria-label^="Job details for"]')].filter(vis).pop();
    if (!g) continue;
    seen++;
    const title = (g.getAttribute('aria-label') || '').replace(/^Job details for\s*/, '').trim();
    const head = (g.innerText || '').split('\n').map(x => x.trim()).filter(Boolean);
    const line = head.find(x => / · /.test(x) && /via /.test(x)) || '';
    const [company, place] = line.split(' · ').map(x => x.trim());
    const links = [...g.querySelectorAll('a[href^="http"]')].filter(a => /apply/i.test(a.innerText || a.getAttribute('aria-label') || ''));
    // the company's own hiring site: a hiring tool companies use, or a site with the company's name in its address
    const name = (company || '').toLowerCase().replace(/\b(private|pvt|limited|ltd|inc|llp|technologies|technology|solutions|software|services|india|the)\b/g, '').replace(/[^a-z0-9]/g, '');
    const own = links.find(a => !AGGREGATOR.test(a.href) && (ATS.test(a.href)
      || (name.length >= 4 && new URL(a.href).hostname.replace(/[^a-z0-9]/g, '').includes(name.slice(0, 8)))));
    if (!own) continue;
    const more = [...g.querySelectorAll('[role=button], button')].find(b => /show full description/i.test(b.innerText || ''));
    if (more) { more.click(); await sleep(400); }
    const body = g.innerText || '';
    const desc = body.includes('Job description') ? body.slice(body.indexOf('Job description') + 15) : body;
    const pm = body.match(/(\d+)\+?\s*(hour|day|week|month)s?\s+ago/i);
    const u = new URL(own.href);
    [...u.searchParams.keys()].filter(k => /^utm_/.test(k)).forEach(k => u.searchParams.delete(k));
    const url = u.toString().replace(/\?$/, '');
    jobs.push({ id: url.replace(/^https?:\/\//, '').slice(0, 180), url, title, company: company || '', location: place || '',
      text: desc.slice(0, 20000), postedDays: pm ? Math.round(Number(pm[1]) * ({ hour: 0, day: 1, week: 7, month: 30 })[pm[2].toLowerCase()]) : null });
  }
  return { jobs, seen };
}

/** On one job's page: what it says, and how you apply (easy = the site's own one-click apply; external = the company's site). */
function readJobPage(board) {
  const visible = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const txt = sel => { for (const e of document.querySelectorAll(sel)) { const t = (e.innerText || '').replace(/\s+/g, ' ').trim(); if (t) return t; } return ''; };
  const labels = [...document.querySelectorAll('button, a, [role=button]')].filter(visible)
    .map(e => ((e.innerText || '') + ' ' + (e.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim());
  const body = (document.body.innerText || '');
  let title = txt('h1');
  let company = '', place = '', text = '', easy = false, external = false;
  const closed = /not accepting applications|no longer accepting applications|this job is no longer available|job (has )?expired|position (has been )?filled/i.test(body.slice(0, 6000));
  // "Applied" on a button (not the site's own "Applied" menu tab, which is a link)
  const applied = [...document.querySelectorAll('button, [role=button]')].filter(visible)
    .some(e => /^\W*applied\b/i.test((e.innerText || '').trim()) && !e.closest('nav, header'));
  if (board === 'linkedin') {
    company = txt('.job-details-jobs-unified-top-card__company-name, .topcard__org-name-link, [class*="top-card"] a[href*="/company/"]');
    const line = txt('.job-details-jobs-unified-top-card__primary-description-container, .job-details-jobs-unified-top-card__tertiary-description-container, .topcard__flavor-row');
    place = line.split('·')[0].trim();
    text = txt('#job-details, .jobs-description, .description__text, article') || body;
    easy = labels.some(l => /easy apply/i.test(l));
    external = !easy && labels.some(l => /^apply\b|on company website/i.test(l));
    const parts = document.title.replace(/^\(\d+\)\s*/, '').split(' | ');
    if (parts.length >= 3) { if (!company) company = parts[1]; if (!title || /^(jobs?|linkedin)$/i.test(title)) title = parts[0]; }
    if (!place) place = (body.slice(0, 3000).match(/([A-Z][a-zA-Z]+(?:, [A-Z][a-zA-Z ]+)*, India|Remote)/) || [])[1] || '';
  } else if (board === 'naukri') {
    company = txt('[class*="comp-name"] a, [class*="comp-name"]').replace(/\s*\d(\.\d)?\s*[\d.,kK]*\s*Reviews?.*$/i, '').trim();
    place = [...document.querySelectorAll('[class*="location"] a')].map(a => a.innerText.trim()).filter(Boolean).join(', ') || txt('[class*="location"]');
    const exp = txt('[class*="exp"] span, [class*="exp"]');
    text = (exp ? `Experience: ${exp}\n\n` : '') + (txt('[class*="job-desc"], [class*="dang-inner-html"], section[class*="JDC"]') || body);
    external = labels.some(l => /apply on company (site|website)/i.test(l));
    easy = !external && labels.some(l => /^(apply|i am interested)\b/i.test(l));
  } else if (board === 'wellfound') {
    company = txt('a[href^="/company/"] h2, a[href*="/company/"]');
    text = txt('[class*="description"], main') || body;
    place = (body.match(/(?:Location|Locations?)\s*[:\n]\s*([^\n]{2,80})/i) || [])[1] || (/(remote)/i.test(body.slice(0, 3000)) ? 'Remote' : '');
    external = labels.some(l => /^apply\b/i.test(l)); // Wellfound's own form, with a written note: not one-click
  }
  if (board === 'indeed') {
    title = title || txt('[data-testid="jobsearch-JobInfoHeader-title"], .jobsearch-JobInfoHeader-title');
    // the heading's test ids change; the tab title always reads "<title> - <place> - Indeed.com"
    if (!title && /indeed\.com$/i.test(document.title)) title = document.title.split(' - ')[0].trim();
    title = title.replace(/\s*-\s*job post$/i, '').trim();
    company = txt('[data-testid="inlineHeader-companyName"], [data-company-name], .jobsearch-CompanyInfoContainer a');
    place = txt('[data-testid="inlineHeader-companyLocation"], [data-testid="job-location"], .jobsearch-JobInfoHeader-subtitle > div:last-child');
    text = txt('#jobDescriptionText') || body;
    external = labels.some(l => /apply on company (site|website)/i.test(l));
    easy = !external && labels.some(l => /^(apply now|easily apply)/i.test(l));
  }
  if (board === 'hiringcafe') {
    // the company's own posting page (any hiring site)
    if (!title) title = document.title.split(/ [|\-–] /)[0].trim();
    title = title.replace(/^(job application for|apply for)\s+/i, '').replace(/\s+at\s+[^@]+$/i, '').trim();
    text = txt('main, article, [class*="description"], #content') || body;
    place = (body.slice(0, 4000).match(/(?:Location|Locations?)\s*[:\n]\s*([^\n]{2,80})/i) || [])[1]
      || (body.slice(0, 4000).match(/([A-Z][a-zA-Z]+(?:, [A-Z][a-zA-Z ]+)*, India|Remote[^\n]{0,30})/) || [])[1] || '';
    external = true;
  }
  if (!['linkedin', 'naukri', 'wellfound', 'indeed', 'hiringcafe'].includes(board)) {
    if (!title) title = document.title.split(/ [|\-–] /)[0].trim();
    company = company || txt('[class*="company-name"], [class*="companyName"], [class*="comp-name"], [class*="company"] a, [class*="employer"]');
    place = (txt('[class*="location"], [class*="Location"]') || (body.slice(0, 4000).match(/([A-Z][a-zA-Z]+(?:, [A-Z][a-zA-Z ]+)*, India|Remote[^\n]{0,30})/) || [])[1] || '').slice(0, 120);
    text = txt('[class*="description"], [class*="job-desc"], [class*="jd"], main, article') || body;
    // a site of its own: its apply button (after you've signed in there once) or the company's site
    external = labels.some(l => /^(apply|apply now|apply on company|apply on company site|apply on company website|apply externally|easy apply|quick apply|i.?m interested)\b/i.test(l));
  }
  // "3 days ago", "2 weeks ago", "Just now", "Today", "30+ days ago"
  let postedDays = null;
  const pm = body.slice(0, 8000).match(/(\d+)\+?\s*(minute|hour|day|week|month)s?\s+ago/i);
  if (pm) postedDays = Math.round(Number(pm[1]) * ({ minute: 0, hour: 0, day: 1, week: 7, month: 30 })[pm[2].toLowerCase()]);
  else if (/posted:?\s*(just now|today|few hours ago)/i.test(body)) postedDays = 0;
  return { title, company, location: place, text: text.slice(0, 20000), easy, external, closed, applied, postedDays, url: location.href };
}


/** A cookie banner covering the page (Workable's blocks its Apply button): decline the optional cookies. */
function dismissCookies() {
  const re = /^(decline all|reject all|decline|reject|reject optional cookies|decline optional cookies|only necessary|necessary only|use necessary cookies only|only essential|essential only|reject non-essential)$/i;
  for (const b of document.querySelectorAll('button, [role=button], a')) {
    const t = (b.innerText || '').trim();
    if (!re.test(t) || !b.getBoundingClientRect().width) continue;
    for (let n = b.parentElement, i = 0; n && i < 6; i++, n = n.parentElement) {
      const txt = n.innerText || '';
      if (txt.length > 3000) break;
      if (/cookie/i.test(txt)) { b.click(); return t; }
    }
  }
  return null;
}


/**
 * Workday draws its drop-downs as buttons and "How Did You Hear About Us?" as a search-and-pick list, neither of which
 * is a form field: read each drop-down's options (so JobPilot can answer it like a normal list) and pick the source.
 */
async function workdayPrepare() {
  if (!/myworkday(jobs|site)\.com$/.test(location.hostname)) return { done: 0 };
  const wait = ms => new Promise(r => setTimeout(r, ms));
  const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const text = el => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
  const closeLists = async () => {
    document.activeElement && document.activeElement.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
    await wait(300);
  };
  let done = 0;
  for (const b of [...document.querySelectorAll('button[aria-haspopup="listbox"]')].filter(shown)) {
    if ((b.dataset.jpOptions && b.dataset.jpOptions !== '[]') || !/^select one$/i.test(text(b))) continue;
    b.click();
    let opts = [];
    for (let w = 0; w < 16 && !opts.length; w++) { // some lists (Degree) load from the server first
      await wait(250);
      opts = [...document.querySelectorAll('[role=listbox] [role=option]')].filter(shown).map(text).filter(t => t && !/^select one$/i.test(t));
    }
    b.dataset.jpOptions = JSON.stringify(opts.slice(0, 200));
    // close it without choosing: Escape on the open list (pressing the drop-down again would choose its highlighted first item)
    for (const l of [...document.querySelectorAll('[role=listbox]')].filter(shown)) l.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
    await closeLists();
    if ([...document.querySelectorAll('[role=listbox] [role=option]')].some(shown)) {
      for (const t of ['mousedown', 'mouseup', 'click']) document.body.dispatchEvent(new MouseEvent(t, { bubbles: true, clientX: 2, clientY: 2 }));
      await wait(300);
    }
    done++;
  }
  // still nothing chosen there: say what the box looks like, so the log shows why
  const lab = [...document.querySelectorAll('label, legend')].find(l => /hear about|how did you hear/i.test(text(l)));
  if (lab) {
    const f = lab.closest('[data-automation-id^="formField"]') || lab.parentElement.parentElement;
    if (!f.querySelector('[data-automation-id="selectedItem"], [data-automation-id="selectedItemList"] li')) {
      const pop = [...document.querySelectorAll('[data-automation-id="promptLeafNode"], [data-automation-id="promptOption"], [data-automation-id="activeListContainer"] [role=option]')].filter(shown).map(text).slice(0, 12).join(' | ');
      const parts = [...f.querySelectorAll('*')].filter(e => e.getAttribute('data-automation-id') || e.getAttribute('role') || /^(INPUT|BUTTON|UL|LI)$/.test(e.tagName))
        .map(e => `${e.tagName.toLowerCase()}${e.getAttribute('data-automation-id') ? '#' + e.getAttribute('data-automation-id') : ''}${e.getAttribute('role') ? '@' + e.getAttribute('role') : ''}${shown(e) ? '' : '(hidden)'}`).slice(0, 30).join(' ');
      return { done, hear: parts, options: pop };
    }
  }
  return { done };
}


/** Workday's "How Did You Hear About Us?" box: where to click next (the box, or the best source option), or null when done. */
function workdaySourceTarget() {
  const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const text = el => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
  const lab = [...document.querySelectorAll('label')].find(l => /hear about|how did you hear|referral source/i.test(text(l)) && l.closest('[data-automation-id^="formField"]'));
  if (!lab) return null;
  const field = lab.closest('[data-automation-id^="formField"]');
  const box = field.querySelector('[data-automation-id="multiselectInputContainer"] input, input[data-automation-id="searchBox"]');
  if (!box) return null;
  const sel = field.querySelector('[data-automation-id="promptSelectionLabel"]');
  const picked = !!field.querySelector('[data-automation-id="selectedItem"], [data-automation-id="selectedItemList"] li') || !!(sel && shown(sel) && text(sel));
  if (picked) return { done: true };
  const at = el => { el.scrollIntoView({ block: 'center', behavior: 'instant' }); const r = el.getBoundingClientRect(); return { x: r.left + Math.min(r.width / 2, 60), y: r.top + r.height / 2 }; };
  const options = [...document.querySelectorAll('[data-automation-id="promptLeafNode"], [data-automation-id="promptOption"], [data-automation-id="activeListContainer"] [role=option]')].filter(shown)
    // only the open list (drawn outside every field); chosen values of other fields (phone code "India (+91)") sit inside theirs
    .filter(o => !o.closest('[data-automation-id^="formField"]'));
  if (!options.length) return { ...at(box), what: 'the box' };
  for (const re of [/linked ?in/i, /job (board|site|portal)|naukri|indeed/i, /career(s)? (site|page|website)|company (web)?site|website/i, /internet|online|social/i, /other/i]) {
    const hits = options.filter(o => re.test(text(o)));
    const o = hits.find(h => !hits.some(k => k !== h && h.contains(k)));
    if (o) return { ...at(o), what: text(o).slice(0, 60) };
  }
  return null;
}


/**
 * Workday's My Experience page: what to type where (your first job/internship from your resume, your education).
 * Workday only keeps what is really typed, so this only lists the boxes; the extension types into them.
 */
function workdayExperience(exp) {
  const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const fields = [...document.querySelectorAll('[data-automation-id^="formField"]')].filter(shown);
  const byId = id => fields.filter(f => f.getAttribute('data-automation-id') === 'formField-' + id);
  const tasks = [];
  const text = (id, v, sel) => {
    if (!v) return;
    for (const f of byId(id).slice(0, 1)) {
      const el = f.querySelector(sel || 'input[type=text], input:not([type]), textarea');
      // typed again when it differs, or when Workday flagged it (text put in without typing looks right but isn't kept)
      if (el && ((el.value || '').trim() !== String(v).trim() || el.getAttribute('aria-invalid') === 'true')) tasks.push({ field: 'formField-' + id, sel: sel || 'input[type=text], input:not([type]), textarea', v: String(v), mode: 'text' });
    }
  };
  if (exp.title) {
    text('jobTitle', exp.title); text('companyName', exp.company); text('roleDescription', exp.description, 'textarea');
    const cur = byId('currentlyWorkHere')[0], box = cur && cur.querySelector('input[type=checkbox]');
    if (box && box.checked !== !!exp.current) box.click();
    const date = (id, m, y) => {
      for (const f of byId(id).slice(0, 1)) {
        const mm = f.querySelector('[data-automation-id="dateSectionMonth-input"]'), yy = f.querySelector('[data-automation-id="dateSectionYear-input"]');
        if (mm && m && Number(mm.value) !== Number(m)) tasks.push({ field: 'formField-' + id, sel: '[data-automation-id="dateSectionMonth-input"]', v: String(m).padStart(2, '0'), mode: 'date' });
        if (yy && y && Number(yy.value) !== Number(y)) tasks.push({ field: 'formField-' + id, sel: '[data-automation-id="dateSectionYear-input"]', v: String(y), mode: 'date' });
      }
    };
    date('startDate', exp.fromMonth, exp.fromYear);
    if (!exp.current) date('endDate', exp.toMonth, exp.toYear);
  }
  if (exp.gradYear) {
    for (const [id, y] of [['firstYearAttended', exp.gradYear - 4], ['lastYearAttended', exp.gradYear]]) {
      const f = byId(id)[0], yy = f && f.querySelector('[data-automation-id="dateSectionYear-input"]');
      if (yy && Number(yy.value) !== y) tasks.push({ field: 'formField-' + id, sel: '[data-automation-id="dateSectionYear-input"]', v: String(y), mode: 'date' });
    }
  }
  // School and Field of Study are search-and-pick lists: picked only while nothing is chosen
  const chosen = f => !!f.querySelector('[data-automation-id="selectedItem"], [data-automation-id="selectedItemList"] li') || (() => { const l = f.querySelector('[data-automation-id="promptSelectionLabel"]'); return !!(l && shown(l) && (l.innerText || '').trim()); })();
  const byLabel = re => fields.find(f => { const l = f.querySelector('label, legend'); return l && re.test((l.innerText || '').trim()); });
  for (let [id, re, v] of [['schoolItem', /^school|university/i, exp.school], ['fieldOfStudy', /^field of study|^major/i, exp.fieldOfStudy]]) {
    const f = byId(id)[0] || byLabel(re);
    if (f) id = f.getAttribute('data-automation-id').replace('formField-', '');
    if (!f || !v || chosen(f) || !f.querySelector('[data-automation-id="multiselectInputContainer"] input, input[data-automation-id="searchBox"]')) continue;
    tasks.push({ field: f.getAttribute('data-automation-id'), sel: '[data-automation-id="multiselectInputContainer"] input, input[data-automation-id="searchBox"]', v, mode: 'prompt' });
  }
  return { tasks };
}

/** Focuses (and selects the text of) one Workday box, so what's typed next replaces it. */
function workdayFocus(field, sel) {
  const f = [...document.querySelectorAll(`[data-automation-id="${field}"]`)].find(x => x.getBoundingClientRect().width > 0);
  const el = f && f.querySelector(sel);
  if (!el) return false;
  el.scrollIntoView({ block: 'center', behavior: 'instant' });
  el.focus(); el.click();
  if (el.select) el.select();
  const r = el.getBoundingClientRect();
  return { x: r.left + Math.min(40, r.width / 2), y: r.top + r.height / 2 };
}

/** A Workday search-and-pick list that is open now: where to click the option that best matches (or "Other"). */
function workdayPromptPick(field, want) {
  const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const text = el => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
  const f = document.querySelector(`[data-automation-id="${field}"]`);
  if (f && (f.querySelector('[data-automation-id="selectedItem"], [data-automation-id="selectedItemList"] li') || (() => { const l = f.querySelector('[data-automation-id="promptSelectionLabel"]'); return !!(l && shown(l) && text(l)); })())) return { done: true };
  const options = [...document.querySelectorAll('[data-automation-id="promptLeafNode"], [data-automation-id="promptOption"], [data-automation-id="activeListContainer"] [role=option]')]
    .filter(shown).filter(o => !o.closest('[data-automation-id^="formField"]'));
  const words = want.toLowerCase().split(/[^a-z0-9]+/).filter(w => w.length > 2 && !/^(and|the|of|university|college|institute)$/.test(w));
  const score = o => { const t = text(o).toLowerCase(); return words.filter(w => t.includes(w)).length; };
  const inner = list => list.find(h => !list.some(k => k !== h && h.contains(k)));
  const best = Math.max(0, ...options.map(score));
  const o = best > 0 ? inner(options.filter(x => score(x) === best)) : inner(options.filter(x => /^other\b/i.test(text(x))));
  if (!o) {
    // what the box and its popup really are, so a site that differs can be fixed from the log
    const ae = document.activeElement;
    const tag = el => el ? el.tagName.toLowerCase() + [...el.attributes].filter(a => /^(id|type|role|aria-|data-automation-id|data-uxi)/.test(a.name)).map(a => `[${a.name}=${a.value.slice(0, 30)}]`).join('') : 'none';
    const pop = [...document.querySelectorAll('[data-automation-id="activeListContainer"], [role=listbox], [data-automation-id*="prompt" i]')].filter(shown).filter(x => !x.closest('[data-automation-id^="formField"]'));
    return { none: true, seen: [...new Set(options.map(text))].slice(0, 15).join(' | ') || 'no list',
      box: ae ? `${tag(ae)}="${(ae.value || '').slice(0, 40)}" inField=${!!(f && f.contains(ae))}` : '',
      pop: pop.slice(0, 3).map(x => tag(x) + ':' + text(x).slice(0, 60)).join(' || ') };
  }
  o.scrollIntoView({ block: 'center', behavior: 'instant' });
  const r = o.getBoundingClientRect();
  return { x: r.left + Math.min(r.width / 2, 80), y: r.top + r.height / 2, what: text(o).slice(0, 80) };
}

/**
 * IBM's "How would you like to apply?" page (careers.ibm.com …/ApplicationMethods): "From Device" with the tailored
 * resume (its file box gets the file), else "Without Resume". Returns what was done, or null when it isn't that page.
 */
async function ibmApplicationMethod(resume) {
  if (!/careers\.ibm\.com$/.test(location.hostname) || !/ApplicationMethods|JobApplication/i.test(location.pathname)) return null;
  if (/JobApplication/i.test(location.pathname)) {
    // a step with nothing to fill (your IBM profile is already there): its "Continue" goes on
    await new Promise(r => setTimeout(r, 2000));
    const c = [...document.querySelectorAll('button, a, [role=button]')].find(el => el.getBoundingClientRect().width > 0 && /^continue$/i.test((el.innerText || '').trim()) && !el.disabled);
    if (c) { c.click(); return 'Continue'; }
    return null;
  }
  const wait = ms => new Promise(r => setTimeout(r, ms));
  const shown = el => el.getBoundingClientRect().width > 0;
  const byText = re => [...document.querySelectorAll('a, button, [role=button], label')].find(el => shown(el) && re.test((el.innerText || '').trim()));
  for (let i = 0; i < 10 && !byText(/^from device$/i) && !byText(/^without resume$/i); i++) await wait(1000);
  if (resume) {
    let box = document.querySelector('input[type=file]');
    if (!box) { const d = byText(/^from device$/i); if (d) { d.click(); await wait(1500); box = document.querySelector('input[type=file]'); } }
    if (box) {
      const bin = atob(resume.data);
      const bytes = new Uint8Array(bin.length);
      for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
      const dt = new DataTransfer();
      dt.items.add(new File([bytes], resume.name, { type: resume.type }));
      box.files = dt.files;
      box.dispatchEvent(new Event('input', { bubbles: true }));
      box.dispatchEvent(new Event('change', { bubbles: true }));
      return 'From Device (resume attached)';
    }
  }
  const w = byText(/^without resume$/i);
  if (w) { w.click(); return 'Without Resume'; }
  return null;
}

/** A Workday drop-down (button "Select One") found by its label: where to click next, the button or the wanted option. */
function workdayListTarget(labelRe, wantRe) {
  const text = el => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
  const shown = el => { const r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const at = el => { el.scrollIntoView({ block: 'center', behavior: 'instant' }); const r = el.getBoundingClientRect(); return { x: r.left + Math.min(r.width / 2, 60), y: r.top + r.height / 2 }; };
  const lab = [...document.querySelectorAll('label, legend')].find(l => new RegExp(labelRe, 'i').test(text(l)));
  const field = lab && lab.closest('[data-automation-id^="formField"]');
  const btn = field && field.querySelector('button[aria-haspopup="listbox"]');
  if (!btn) return null;
  if (new RegExp(wantRe, 'i').test(text(btn))) return { done: true };
  const opt = [...document.querySelectorAll('[role=listbox] [role=option], [data-automation-id="promptOption"]')].filter(shown).find(o => new RegExp(wantRe, 'i').test(text(o)));
  return opt ? { ...at(opt), what: text(opt) } : { ...at(btn), what: 'the list' };
}
