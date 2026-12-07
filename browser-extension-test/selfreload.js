// Checks that the extension reloads itself after its files change on disk (bumps the version, waits for it).
const fs = require('fs'), path = require('path');
const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
const EXT = path.resolve(__dirname, '../browser-extension');
const MAN = path.join(EXT, 'manifest.json');
(async () => {
  const ctx = await chromium.launchPersistentContext('', { executablePath: process.env.CHROMIUM, headless: true,
    args: [`--disable-extensions-except=${EXT}`, `--load-extension=${EXT}`] });
  let [sw] = ctx.serviceWorkers(); if (!sw) sw = await ctx.waitForEvent('serviceworker');
  const id = sw.url().split('/')[2];
  const before = await sw.evaluate(() => chrome.runtime.getManifest().version);
  const m = JSON.parse(fs.readFileSync(MAN, 'utf8'));
  const original = m.version;
  m.version = original.replace(/\d+$/, d => String(Number(d) + 1));
  fs.writeFileSync(MAN, JSON.stringify(m, null, 2));
  console.log('fetched', await sw.evaluate(async () => (await (await fetch(chrome.runtime.getURL('manifest.json'), { cache: 'no-store' })).json()).version), 'alarms', JSON.stringify(await sw.evaluate(() => chrome.alarms.getAll())));
  let after = before;
  try {
    for (let i = 0; i < 40 && after === before; i++) {
      await new Promise(r => setTimeout(r, 2000));
      try {
        const pg = await ctx.newPage();
        await pg.goto(`chrome-extension://${id}/popup.html`);
        after = await pg.evaluate(() => chrome.runtime.getManifest().version);
        await pg.close();
      } catch (e) { /* reloading */ }
    }
  } finally {
    m.version = original;
    fs.writeFileSync(MAN, JSON.stringify(m, null, 2));
  }
  console.log('before', before, 'after', after, after !== before ? 'RELOADED' : 'NOT RELOADED');
  await ctx.close();
})();
