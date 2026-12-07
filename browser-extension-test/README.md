# Browser extension tests

End-to-end checks for the JobPilot Autofill extension. They run Playwright's Chromium with the extension loaded
and use fake application pages, so no real site is touched (`queue` and `remote` are the exception: they open
real job pages read-only to check bot-check detection, and never get as far as a form).

```bash
PLAYWRIGHT_CORE=/path/to/node_modules/playwright-core CHROMIUM=/path/to/chromium node browser-extension-test/e2e.js himalayas
```

Modes: `submit`, `noconsent`, `login`, `shadow`, `newtab`, `himalayas`, `queue`, `remote`.
JobPilot must be running on localhost:8080. The submit modes mark job 659 Applied, so put it back afterwards.
