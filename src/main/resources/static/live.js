// Live lines under the buttons (Apply all, Scrape Email, Draft all): what is running right now, so a press visibly
// starts something. Reads /api/status every 3 seconds while the page is open.
(function () {
  const boxes = () => document.querySelectorAll('[data-live]');
  if (!boxes().length) return;
  const mins = s => s < 90 ? s + ' s' : Math.round(s / 60) + ' min';
  const text = {
    apply(s) {
      if (s.stopped) return { t: 'Stopped. Press Resume (or Apply all) to start again.', warn: true };
      const seen = s.extensionSeenSecondsAgo;
      if (seen < 0 || seen > 120) {
        return { t: `${s.applyQueued} jobs waiting, ${s.appliedToday} applied today. The Chrome extension hasn't checked in`
          + (seen < 0 ? ' since JobPilot started' : ` for ${mins(seen)}`) + ': open Chrome so it can apply.', warn: true };
      }
      const last = s.extensionLast ? ' Latest: ' + s.extensionLast.replace(/^\d\d:\d\d(:\d\d)? /, '') : '';
      const closed = s.closedSkippedToday ? ` ${s.closedSkippedToday} closed postings skipped (checked first, no tab wasted).` : '';
      return { t: `Applying: ${s.applyQueued} jobs waiting for Chrome, ${s.appliedToday} applied today.${closed}${last}` };
    },
    emails(s) {
      return { t: (s.scraping ? 'Scraping emails now: ' : 'Scraping runs every minute: ')
        + `${s.companiesLeft} companies left to check, ${s.emailsFoundToday} addresses found today.` };
    },
    drafts(s) {
      return { t: s.drafting > 0 ? `Writing ${s.drafting} drafts… ${s.draftsReady} ready to read.` : `${s.draftsReady} drafts ready to read.` };
    },
    search(s) {
      return { t: s.searching ? 'Searching job sites now…' : 'Not searching right now (it runs every hour).' };
    },
  };
  async function tick() {
    try {
      const s = await (await fetch('/api/status', { cache: 'no-store' })).json();
      for (const el of boxes()) {
        const r = (text[el.dataset.live] || (() => ({ t: '' })))(s);
        el.textContent = r.t;
        el.classList.toggle('warn', !!r.warn);
      }
    } catch (e) {
      for (const el of boxes()) { el.textContent = 'JobPilot is not answering (restarting?).'; el.classList.add('warn'); }
    }
  }
  tick();
  setInterval(tick, 3000);
})();
