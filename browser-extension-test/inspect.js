// Looks at what a page shows an automated Chromium (frames, titles, iframes); read-only, presses nothing.
//   node browser-extension-test/inspect.js URL
const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
(async () => {
  const b = await chromium.launch({ executablePath: process.env.CHROMIUM, headless: true });
  const p = await b.newPage();
  await p.goto(process.argv[2], { waitUntil: 'domcontentloaded', timeout: 45000 });
  await p.waitForTimeout(8000);
  for (const f of p.frames()) {
    console.log('FRAME', f.url().slice(0, 90));
    try {
      console.log(await f.evaluate(() => JSON.stringify({ title: document.title, text: document.body ? document.body.innerText.slice(0, 200) : null,
        iframes: [...document.querySelectorAll('iframe')].map(i => [i.src.slice(0, 60), i.getBoundingClientRect().height, getComputedStyle(i).display]) })));
    } catch (e) { console.log('ERR', e.message.slice(0, 100)); }
  }
  await b.close();
})();
