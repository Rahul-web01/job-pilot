// Read-only: lists the form boxes a page shows (in every frame) and how they are labelled. Presses nothing.
//   node browser-extension-test/fields.js URL [text of a button to press first, e.g. "I'm interested"]
const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
(async () => {
  const b = await chromium.launch({ executablePath: process.env.CHROMIUM, headless: true });
  const p = await b.newPage();
  await p.goto(process.argv[2], { waitUntil: 'domcontentloaded', timeout: 45000 });
  await p.waitForTimeout(9000);
  if (process.argv[3]) { await p.getByText(new RegExp(process.argv[3], 'i')).first().click().catch(e => console.log('CLICK ERR', e.message.slice(0, 60))); await p.waitForTimeout(5000); }
  console.log('TITLE', await p.title(), 'URL', p.url());
  for (const f of p.frames()) {
    const rows = await f.evaluate(() => [...document.querySelectorAll('input, textarea, select, button, [role=button], [contenteditable=true]')].map(e => {
      const r = e.getBoundingClientRect();
      return [e.tagName, e.type || e.getAttribute('role') || '', 'id=' + e.id, 'name=' + e.name, 'ph=' + (e.placeholder || ''), 'aria=' + (e.getAttribute('aria-label') || e.getAttribute('aria-labelledby') || ''),
        'lbl=' + (e.labels && e.labels[0] ? e.labels[0].innerText.trim() : ''), 'up=' + ((e.closest('[class*=field i], [class*=form-group i], [class*=row i]') || e.parentElement.parentElement || {}).innerText || '').trim().replace(/\s+/g, ' ').slice(0, 40), 'cls=' + (e.parentElement.className || '').toString().slice(0, 30), 'txt=' + (e.innerText || '').trim().slice(0, 30), Math.round(r.width) + 'x' + Math.round(r.height)].join(' ');
    })).catch(e => ['ERR ' + e.message.slice(0, 60)]);
    console.log('FRAME', f.url().slice(0, 100), rows.length);
    rows.slice(0, 45).forEach(r => console.log('  ' + r));
  }
  await b.close();
})();
