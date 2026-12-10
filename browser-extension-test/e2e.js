// End-to-end test of the JobPilot Autofill extension on fake application pages (never a real site).
// Needs JobPilot running on localhost:8080 and Playwright's Chromium. Uses job 659 and marks it Applied in
// the submit modes, so put its status back afterwards.
//   node browser-extension-test/e2e.js submit|noconsent|login|shadow|newtab|anypage|background|queue
// (queue fakes every https site and applies to the first 2 real queued jobs: put both back afterwards)
const path = require('path');
const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
const EXT = path.resolve(__dirname, '../browser-extension');
const CHROME = process.env.CHROMIUM;
const mode = process.argv[2] || 'submit';

const INNER = `<form id="f">
 <label for="fn">First name *</label><input id="fn" name="firstname" required>
 <label for="ln">Last name *</label><input id="ln" name="lastname" required>
 <label for="em">Email *</label><input id="em" type="email" name="email" required>
 <label for="ph">Phone *</label><input id="ph" name="phone" required>
 <div class="upload"><label for="cv">Resume / CV *</label><input id="cv" type="file" name="resume" accept=".pdf,.doc,.docx" required></div>
 <div class="upload"><label for="pic">Profile photo</label><input id="pic" type="file" name="photo" accept="image/*"></div>
 <label for="np">Notice period</label><select id="np" name="notice"><option value="">Select…</option><option>Immediate</option><option>15 days</option><option>30 days</option></select>
 <fieldset><legend>Are you willing to relocate? *</legend>
  <label><input type="radio" name="reloc" value="y" required> Yes</label><label><input type="radio" name="reloc" value="n"> No</label></fieldset>
 <label><input type="checkbox" id="agree" name="agree" required> I agree to the privacy policy *</label>
 <button type="submit">Submit application</button>
</form>`;
const HANDLER = `e => {
  e.preventDefault();
  const f = e.target;
  if (!f.checkValidity()) { const d = document.createElement('div'); d.setAttribute('role','alert'); d.textContent = 'Please fill in all required fields.'; f.prepend(d); return; }
  const sent = Object.fromEntries(new FormData(f));
  for (const k in sent) if (sent[k] instanceof File) sent[k] = sent[k].name + ' (' + sent[k].size + ' bytes)';
  localStorage.setItem('sent', JSON.stringify(sent));
  document.body.innerHTML = '<h2>Thank you for applying! Your application has been submitted.</h2>';
}`;
const FORM = `<!doctype html><html><body><h1>Software Engineer at Fake Co</h1><p>Thank you for your interest in Fake Co.</p><iframe src="about:blank" width="1" height="1"></iframe>${INNER}
<script>document.getElementById('f').addEventListener('submit', ${HANDLER});</script></body></html>`;
const SHADOW = `<!doctype html><html><body><h1>Software Engineer at Fake Co</h1><x-form></x-form><template id=t>${INNER}</template><script>
customElements.define('x-form', class extends HTMLElement { connectedCallback() { const r = this.attachShadow({mode:'open'});
 r.appendChild(document.getElementById('t').content.cloneNode(true)); r.getElementById('f').addEventListener('submit', ${HANDLER}); } });
</script></body></html>`;
const JOB_LINK = `<!doctype html><html><body><h1>Job at Fake Co</h1><a href="/signup">Apply now</a></body></html>`;
const SIGNUP = `<!doctype html><html><body><h1>Create your account</h1><form onsubmit="event.preventDefault(); localStorage.setItem('sent','SIGNUP PRESSED')">
 <label for=e>Email</label><input id=e type=email><label for=p>Password</label><input id=p type=password><button type=submit>Sign up</button></form></body></html>`;
const JOB_POPUP = `<!doctype html><html><body><h1>Job</h1><button onclick="window.open('https://fake-ats.test/form','_blank')">Apply now</button></body></html>`;

// the Himalayas path from real screenshots: Apply now -> pop-up "I'm ready to apply" -> company page in a new tab
// -> "Apply for Position" -> a Manatal-style form (agree box not marked required, button "Apply")
const HIMA_JOB = `<!doctype html><html><body><h1>Java Developer at Fake Co</h1><p>Remote (India)</p>
<button id=a onclick="document.getElementById('m').style.display='block'">Apply now</button>
<div id=m role=dialog style="display:none;position:fixed;top:20%;left:30%;background:#fff;padding:20px;border:1px solid">
 <p>Don't let your application get lost in the pile</p><button>Generate cover letter with AI</button>
 <button onclick="window.open('https://fake-ats.test/careers/job1?utm_source=himalayas.app','_blank')">I\u2019m ready to apply</button></div></body></html>`;
const CAREERS = `<!doctype html><html><body><h1>Web Developer Intern</h1><p>Hyderabad, Telangana, India</p><a href="/careers/job1/apply">Apply for Position</a><p>About the job</p></body></html>`;
const MANATAL = `<!doctype html><html><body><p>Job Openings > Web Developer Intern > Apply</p><a href="#top">Apply now</a><form id="f">
 <label>Full Name: *</label><input name="fullname" placeholder="Full Name" required>
 <label>Email: *</label><input name="email" placeholder="Email" required>
 <label>Phone: *</label><input name="phone" placeholder="Phone" required>
 <label>Cover Letter:</label><textarea name="cover" placeholder="Cover Letter"></textarea>
 <label>Expected Salary: *</label><div><input name="salary" type="number"><select name="currency"><option>Barbados dollar</option><option>Euro</option><option>Indian rupee</option></select><select name="period"><option>Hourly</option><option>Monthly</option><option>Yearly</option></select></div>
 <label>Resume: *</label><input type="file" name="file">
 <input type="checkbox" name="agree"> I agree to the <a href="#">terms and conditions</a> &amp; <a href="#">privacy policy</a>
 <button type="submit">Apply</button></form>
<script>document.getElementById('f').addEventListener('submit', e => { if (!e.target.agree.checked || !e.target.file.files.length) { e.preventDefault(); const d = document.createElement('div'); d.setAttribute('role','alert'); d.textContent='You must agree to the terms'; e.target.prepend(d); return; } (${HANDLER})(e); });</script></body></html>`;

function page(url) {
  if (mode === 'himalayas') return url.includes('/careers/job1/apply') ? MANATAL : url.includes('/careers/') ? CAREERS : HIMA_JOB;
  if (mode === 'login') return url.endsWith('/signup') ? SIGNUP : JOB_LINK;
  if (mode === 'shadow') return SHADOW;
  if (mode === 'newtab') return url.endsWith('/form') ? FORM : JOB_POPUP;
  return FORM;
}

(async () => {
  const ctx = await chromium.launchPersistentContext('', {
    executablePath: CHROME, headless: true,
    args: [`--disable-extensions-except=${EXT}`, `--load-extension=${EXT}`],
  });
  if (mode === 'queue' || mode === 'remote') await ctx.route(u => u.protocol === 'https:', r => r.fulfill({ contentType: 'text/html; charset=utf-8', body: FORM }));
  else await ctx.route('https://fake-ats.test/**', r => r.fulfill({ contentType: 'text/html; charset=utf-8', body: page(r.request().url()) }));
  let [sw] = ctx.serviceWorkers();
  if (!sw) sw = await ctx.waitForEvent('serviceworker');
  const id = sw.url().split('/')[2];
  const form = await ctx.newPage();
  await form.goto('https://fake-ats.test/apply');
  const ui = await ctx.newPage();
  await ui.goto(`chrome-extension://${id}/popup.html`);
  await form.bringToFront();
  const opts = { useAi: false, submit: true, tickConsent: mode !== 'noconsent', hasPhoto: true };
  if (mode === 'background') {
    // a queued job opened by the extension itself: it should work in a background tab while 'your' tab stays in front
    // (needs a local page at http://127.0.0.1:8765/form.html and its job id in JOB_ID)
    await form.bringToFront();
    await ui.evaluate(async ([o, id]) => {
      await chrome.runtime.sendMessage({ type: 'applyQueue', count: 0, ids: [id], opts: { ...o, background: true } });
    }, [opts, Number(process.env.JOB_ID)]);
  } else if (mode === 'anypage') {
    // a page JobPilot doesn't know: "This page (add it as a new job)" + "Do this tab"
    await ui.evaluate(async o => {
      const [t] = await chrome.tabs.query({ url: 'https://fake-ats.test/*' });
      await chrome.runtime.sendMessage({ type: 'runPage', tabId: t.id, opts: o });
    }, opts);
  } else if (mode === 'remote') {
    // ask JobPilot for a run, like you would from the command line; the extension should pick it up by itself
    await fetch('http://localhost:8080/api/ext/run-request', { method: 'POST', headers: { 'X-JobPilot': 'extension', 'Content-Type': 'application/json' }, body: JSON.stringify({ count: 1 }) });
  } else if (mode === 'queue') await ui.evaluate(o => chrome.runtime.sendMessage({ type: 'applyQueue', count: 2, opts: o }), opts);
  else await ui.evaluate(async o => {
    const [t] = await chrome.tabs.query({ url: 'https://fake-ats.test/*' });
    await chrome.runtime.sendMessage({ type: 'run', tabId: t.id, jobId: 659, name: 'FakeCo', opts: o });
  }, opts);
  let log = [];
  for (let i = 0; i < 90; i++) {
    await new Promise(r => setTimeout(r, 1000));
    const s = await ui.evaluate(() => chrome.storage.local.get(['runLog', 'running']));
    log = s.runLog || [];
    if (!s.running && log.some(l => /^Done:/.test(l.line))) break;
  }
  for (const p of ctx.pages()) console.log('PAGE', p.url().slice(0, 80), JSON.stringify(await p.title()), (await p.content()).length);
  if (process.env.DEBUG_SW) console.log('SW', await sw.evaluate(async () => {
    const tabs = await chrome.tabs.query({});
    const out = [];
    for (const t of tabs) {
      if (!/^https:/.test(t.url)) continue;
      try {
        const [r] = await chrome.scripting.executeScript({ target: { tabId: t.id }, func: () => {
          const d = document.querySelector('[role=dialog]');
          return { url: location.href, dialog: d ? [d.style.display, JSON.stringify(d.getBoundingClientRect()), getComputedStyle(d).visibility] : null,
            btns: [...document.querySelectorAll('button')].map(b => b.innerText) };
        } });
        out.push(r.result);
      } catch (e) { out.push('ERR ' + e.message); }
    }
    return JSON.stringify(out);
  }));
  console.log('LOG:\n' + log.map(l => ' ' + l.line).join('\n'));
  const sent = [];
  for (const p of ctx.pages()) if (p.url().startsWith('https://fake-ats.test') || p.url().startsWith('http://127.0.0.1:8765')) sent.push(await p.evaluate(() => localStorage.getItem('sent')));
  console.log('SENT:', sent.filter(Boolean).join(' | ') || 'nothing');
  if (mode === 'background') {
    const front = await ui.evaluate(async () => (await chrome.tabs.query({ active: true, currentWindow: true }))[0].url);
    console.log('TAB IN FRONT AT THE END:', front);
  }
  await ctx.close();
})().catch(e => { console.error(e); process.exit(1); });
