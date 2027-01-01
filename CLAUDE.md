# JobPilot: working notes for Claude

Keep replies short and tool output small (grep, tail, cut). Don't re-explore the codebase; use this file.

## Stack
- Spring Boot 4 (Java 21, runs on JDK 25), H2 database in `data/` (git-ignored, personal data, never commit), local Ollama.
- Chrome MV3 extension in `browser-extension/` (background.js = the run loop, page-scripts.js = functions injected into pages).

## Everyday commands
- Test: `./mvnw -B -q -o verify`
- Deploy: `bash scripts/install-autostart.sh`, then wait until `curl -s -o /dev/null -w '%{http_code}' localhost:8080/apply` returns 200,
  then run SQL `update job set tailor_state=null where tailor_state='RUNNING'`.
- Extension update: edit it, then bump `"version"` in browser-extension/manifest.json (it reloads itself when the version changes).
- SQL: `java -cp ~/.m2/repository/com/h2database/h2/2.4.240/h2-2.4.240.jar org.h2.tools.Shell -url "jdbc:h2:file:./data/jobpilot;AUTO_SERVER=TRUE" -user sa -password "" -sql "..."`
- Extension log: `curl -s -H 'X-JobPilot: extension' localhost:8080/api/ext/log | tail -40`
- Status: `curl -s localhost:8080/api/status`
- POST actions need a session cookie and an Origin header:
  `CJ=/tmp/cj; curl -s -c $CJ -b $CJ localhost:8080/apply -o /dev/null; curl -s -c $CJ -b $CJ -X POST -H 'Origin: http://localhost:8080' localhost:8080/apply/all`
  (others: /autopilot/run?withSearch=true, /outreach/find-all, /outreach/draft-all)

## Useful tables
- `job` (status: FOUND, SHORTLISTED, TAILORED, APPLIED, NEEDS_YOU, SKIPPED, NOT_FIT, EMAILED; extension_tried_at, apply_message)
- `profile.custom_answers`: lines of `words = answer`; every word must appear in the form's question.
- `contact` (confidence 20/40 = guessed address, never drafted), `outreach_email` (DRAFT/SENT/REPLIED).
- Re-queue jobs that need you: `update job set status='TAILORED', extension_tried_at=null, apply_message=null where ...`

## Rules
- Never bypass CAPTCHAs or robot checks, create accounts, type passwords or government IDs, or answer legal questions.
- Emails are sent only when the user presses Send all. Drafts go only to published or verified hiring inboxes.
- Never apply on Shine or Apna. Skip Mumbai. Fresher roles only.
- Commit with a message ending `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`, then push.

## Known open issues
- Workday "Phone Device Type" (Cisco, Equifax) isn't picked even with real clicks.
- IBM: reaches the last steps but has not submitted yet (extension 3.12.67 presses Continue on prefilled steps).
- Qualcomm asks a legal right-to-work question; Workable shows a robot check.
