// Read-only look at what Himalayas' "Apply now" does (presses Apply now, never submits anything).
const { chromium } = require(process.env.PLAYWRIGHT_CORE || 'playwright-core');
(async () => {
  const ctx = await chromium.launchPersistentContext('', { executablePath: process.env.CHROMIUM, headless: true });
  const p = await ctx.newPage();
  await p.goto(process.argv[2], { waitUntil: 'domcontentloaded', timeout: 45000 });
  await p.waitForTimeout(6000);
  console.log('TITLE', await p.title());
  const btn = p.getByText(/^apply now$/i).first();
  console.log('APPLY', await btn.count(), await btn.evaluate(e => e.outerHTML.slice(0, 300)).catch(e => e.message.slice(0, 80)));
  await btn.click().catch(e => console.log('CLICK ERR', e.message.slice(0, 80)));
  await p.waitForTimeout(5000);
  for (const q of ctx.pages()) console.log('PAGE', q.url().slice(0, 120), JSON.stringify(await q.title()));
  console.log('DIALOG', await p.evaluate(() => { const d = document.querySelector('[role=dialog], dialog[open], [aria-modal=true]'); return d ? d.innerText.slice(0, 600) : 'none'; }));
  await ctx.close();
})();
