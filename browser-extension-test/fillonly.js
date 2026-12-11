// Fills a real form with the extension WITHOUT submitting (Submit for me off), then prints what some boxes show.
//   JOB_ID=1006 node browser-extension-test/fillonly.js URL
const path = require('path');
const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
const EXT = path.resolve(__dirname, '../browser-extension');
(async () => {
  const ctx = await chromium.launchPersistentContext('', { executablePath: process.env.CHROMIUM, headless: true,
    args: [`--disable-extensions-except=${EXT}`, `--load-extension=${EXT}`] });
  let [sw] = ctx.serviceWorkers(); if (!sw) sw = await ctx.waitForEvent('serviceworker');
  const id = sw.url().split('/')[2];
  const form = await ctx.newPage();
  await form.goto(process.argv[2], { waitUntil: 'domcontentloaded' });
  await form.waitForTimeout(4000);
  const ui = await ctx.newPage();
  await ui.goto(`chrome-extension://${id}/popup.html`);
  if (process.env.BG) await ui.bringToFront(); else await form.bringToFront();
  await ui.evaluate(async ([jobId, url, sub, bg]) => {
    const [t] = await chrome.tabs.query({ url: url.split('?')[0] + '*' });
    await chrome.runtime.sendMessage({ type: 'run', tabId: t.id, jobId, name: 'test', opts: { useAi: false, submit: sub, tickConsent: sub, hasPhoto: true, background: bg } });
  }, [Number(process.env.JOB_ID), process.argv[2], !!process.env.SUBMIT, !!process.env.BG]);
  for (let i = 0; i < 140; i++) {
    await new Promise(r => setTimeout(r, 2000));
    const s = await ui.evaluate(() => chrome.storage.local.get(['runLog', 'running']));
    if (!s.running && (s.runLog || []).some(l => /^Done:/.test(l.line))) { console.log((s.runLog || []).map(l => ' ' + l.line).join('\n')); break; }
  }
  console.log('ERRORS:', await form.evaluate(() => [...document.querySelectorAll('[class*=error], [class*=invalid], [role=alert]')].map(e => e.innerText.trim()).filter(Boolean).slice(0, 12).join(' | ')).catch(e => e.message));
  console.log('COUNTRY SHOWS:', await form.evaluate(() => [...document.querySelectorAll('[class*="singleValue"], [class*="single-value"]')].map(e => e.innerText).join(' | ')));
  await ctx.close();
})();
