<div align="center">

[![CI](https://github.com/Rahul-web01/job-pilot/actions/workflows/ci.yml/badge.svg)](https://github.com/Rahul-web01/job-pilot/actions/workflows/ci.yml)

# JobPilot

**A free, private job-search assistant that runs on your own computer.**

Find jobs, score them against your profile, tailor a resume and cover letter with a local AI,
auto-fill applications and email HR. No accounts, no API keys, no paid services.

![Java](https://img.shields.io/badge/Java-21%2B-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1-6DB33F?logo=springboot&logoColor=white)
![Thymeleaf](https://img.shields.io/badge/Thymeleaf-005F0F?logo=thymeleaf&logoColor=white)
![H2](https://img.shields.io/badge/H2-Database-1E5B9B)
![Playwright](https://img.shields.io/badge/Playwright-1.63-2EAD33?logo=playwright&logoColor=white)
![Ollama](https://img.shields.io/badge/Ollama-local%20AI-000000?logo=ollama&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-C71A36?logo=apachemaven&logoColor=white)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

</div>

---

## Why

Applying to jobs means the same chores over and over: checking career pages, rewriting cover letters,
retyping your details into forms, hunting for a recruiter's email. JobPilot automates the repetitive parts
and leaves every decision (what to apply to, what to send, when to press Submit) to you.
Your resume and details stay on your machine except when you fill in an application.

## Features

- **Finds jobs** from company career boards (Greenhouse, Lever, Ashby, Keka, SmartRecruiters), Workable's job search, and
  the Remotive and Himalayas remote-jobs feeds, filtered to your niche. Every source is a free public feed: no login, no API key.
  Keka is used by many Indian startups; SmartRecruiters by large employers in India (only their India jobs are fetched).
  Search on demand, or let it run automatically every 6 hours while the app is open.
- **Scores** each job 0–100 against your target titles, skills and locations (with a list of places to skip, e.g. cities you don't want to move to), adjusted for your experience level
  (a fresher gets internships and new-grad roles boosted and senior roles dropped).
- **Manatal career pages** (careers-page.com): Indian startups and staffing firms; their one-page forms are the ones the Autofill extension finishes on its own
- **Autofill extension**: a small Chrome extension fills the application open in your own browser with your prepared
  answers, tailored resume and photo, so human checks pass. You press Submit.
- **Autopilot**: after every search it shortlists jobs scoring 70+ (your choice), tailors their resume and cover letter,
  and auto-fills their applications, one by one. It never presses Submit and pauses when too many filled forms are waiting.
- **Tailors** a resume summary and cover letter per job with a local AI (Ollama), exported as PDFs.
  If you uploaded your own resume PDF, that exact file is attached instead, so your layout stays intact;
  the cover letter is still tailored. Your phone number goes into application forms, never onto the PDFs.
- **Prepares your answers** for each application: it reads the real form (Greenhouse, Lever, Ashby, Workable, Keka) in a hidden browser and lists every question with its answer from your Profile, resume or the local AI, with **Copy** buttons. You apply in your own browser, because sites check that a real person submits (a browser JobPilot controls fails their "verify you're human" step). It can still fill a form in its own Chrome window if a site allows it.
- **Emails HR**: finds published hiring emails for a job, drafts a short note with your resume attached,
  and sends it from your own Gmail when you press Send. Follow-up reminders after 6 days.
- **Tracks** every job on a board: Found → Shortlisted → Resume tailored → Applied → HR emailed → Interview → Offer (or Rejected / Skipped).
- **ATS check** on each job page: reads your resume PDF's text the way a hiring system does (name, email, phone, broken glyphs,
  page count) and shows which of the job's keywords it has, which you can honestly add, and which are real gaps.
- **Interview prep**: likely questions with hints from your own resume, a practice mode, questions to ask, and topics to revise.
- **Skills tab**: the skills the jobs that fit you keep asking for that your resume doesn't show, with free places to learn them.
- **Results tab**: replies, interviews and rejections per job source and per way of applying (company form vs email to HR).
- **Still-open check**: Apply all loads each posting once first and skips closed ones, so no Chrome tab is wasted.
- **More companies**: weekly import of the open [career-ops](https://github.com/career-ops-hq/career-ops) employer registry;
  boards with openings in India join your searches.

## Screenshots

These are from a real run with a made-up demo profile. JobPilot uses your local AI and keeps your resume private,
so there is no public site to try.

**Board**: 507 real openings found in one search, scored against the profile and tracked through each stage.

![JobPilot board with scored jobs in pipeline columns](docs/board.png)

**Tailoring**: the local AI (Ollama, llama3.2) wrote this resume summary and cover letter, saved as PDFs.

![Job page with an AI-written resume summary and cover letter](docs/job.png)

**Apply**: shortlisted jobs ready to tailor and auto-fill, plus everything already applied to.

![Apply page listing jobs to apply to and applied jobs](docs/apply.png)

## How it works

```mermaid
flowchart LR
    P[Profile<br/>niche + resume] --> S
    A[Greenhouse / Lever / Ashby / Keka /<br/>SmartRecruiters / Workable /<br/>Remotive / Himalayas] --> S[JobSearchService]
    S --> M[JobMatcher<br/>score 0-100] --> DB[(H2 database)] --> B[Board]
    B -->|shortlisted| T[TailorService] --> O[Ollama] --> PDF[PdfService<br/>resume + cover letter]
    PDF --> AP[ApplyService<br/>Playwright + FormFiller] --> U1([you press Submit])
    B --> E[EmailFinderService<br/>job post + company site] --> OS[OutreachService<br/>Ollama draft] --> U2([you press Send]) --> G[Gmail SMTP]
```

**Design choices**

- **Score** = title match 30 + your skills found in the description (up to 50) + preferred location 20.
  Titles containing your "skip" words are dropped.
- **Tailoring is honest by design.** Only the summary and cover letter are AI-written. Experience, projects and
  education are copied from your resume word for word, so the AI can't invent a job or skill.
- **Cover letters are built, not free-written.** JobPilot splits your resume into roles and projects, picks the
  best-matching internship or job and project, and asks the AI to rewrite only those lines. If a paragraph adds a
  number, technology or cliché ("excited", "passion"…) that isn't in your resume, a plain version of your own
  lines is used instead. Still read every letter: a small local model can word a fact oddly.
- **Outreach is opt-in, one email at a time.** Nothing is sent without your click, there is a daily limit
  (20 by default, adjustable on the Profile tab), every email offers an easy opt-out, and guessed addresses are
  labelled as guesses. The email finder respects `robots.txt`.
- **Auto-fill never submits.** Screening questions and CAPTCHAs make automated submissions unreliable, so the final click is yours.

## Tech stack

| Layer | Technology |
|---|---|
| Language | Java 21+ |
| Framework | Spring Boot 4.1 (Web MVC, Data JPA, Validation, Mail, Scheduling) |
| UI | Thymeleaf server-rendered pages |
| Database | H2, file-based, stored in `./data` |
| AI | Ollama over its local HTTP API (default model `llama3.2`) |
| Browser automation | Playwright for Java |
| PDF | PDFBox (read resume), OpenHTMLtoPDF (generate resume and cover letter) |
| HTML parsing | jsoup |
| Testing | JUnit 5, AssertJ, GreenMail (fake SMTP server) |

## Getting started

### Prerequisites

| What | Why | How |
|---|---|---|
| **Java 21 or newer** | Runs the app | Linux: `sudo apt install openjdk-21-jdk` · Mac/Windows: [adoptium.net](https://adoptium.net) |
| **Ollama** | Local AI for resume and cover letter | [ollama.com/download](https://ollama.com/download), then `ollama pull llama3.2` |
| **Google Chrome** | Auto-filling forms | Optional. Without it, Playwright downloads its own Chromium the first time. |
| **Gmail App Password** | Sending outreach emails | Optional. Turn on 2-Step Verification, then create one at [myaccount.google.com/apppasswords](https://myaccount.google.com/apppasswords). |

You do **not** need Maven installed: the included `mvnw` wrapper downloads it.

### Run

```bash
git clone https://github.com/Rahul-web01/job-pilot.git
cd job-pilot
./mvnw spring-boot:run
```

On Windows, use `mvnw.cmd spring-boot:run` instead of the last line, or see below.

### Windows (easiest way, for friends)

JobPilot runs on **your own** laptop with your own resume and Gmail: the `http://localhost:8080` link only works on the
computer where JobPilot is running, so opening someone else's link shows nothing.

1. Install **Java 21**: [adoptium.net](https://adoptium.net/temurin/releases/?version=21&os=windows), choose the
   *JDK .msi* and tick **"Set JAVA_HOME"** during setup.
2. Install **Ollama** from [ollama.com/download](https://ollama.com/download). Then open *Command Prompt* and run
   `ollama pull llama3.2` once (about 2 GB).
3. On the [JobPilot GitHub page](https://github.com/Rahul-web01/job-pilot) click **Code → Download ZIP**, then
   right-click the ZIP → **Extract All**, for example into `Documents\job-pilot`.
4. Open that folder and double-click **`start-jobpilot.bat`**. If Windows shows "Windows protected your PC", click
   **More info → Run anyway**. The first start takes a few minutes; your browser then opens JobPilot by itself.
5. Go to the **Profile** tab: upload your resume, fill in your details and job niche, and press Save.

Keep the black window open while you use JobPilot; closing it stops JobPilot. Next time, just double-click
`start-jobpilot.bat` again. Your data stays in the `data` folder inside the JobPilot folder.

The first start takes a few minutes while dependencies download. When you see `Started JobPilotApplication`,
open **http://localhost:8080**. Stop it with **Ctrl+C**.

### Fill applications in your own Chrome (JobPilot Autofill extension)

Application sites check that a real person submits, so automated browsers get stuck on "verify you are human".
The **JobPilot Autofill** extension works inside *your* normal Chrome instead: it reads the form open in the tab,
asks your local JobPilot for the answers, types them in and attaches your tailored resume and your photo.
It can also press Submit for you, if you turn that on. No account or sign-in is needed, and nothing leaves your computer
except the application you send.

**Install it once:**
1. Open `chrome://extensions` in Chrome.
2. Turn on **Developer mode** (top right).
3. Click **Load unpacked** and choose the `browser-extension` folder of this project.
4. Pin it: click the puzzle-piece icon, then the pin next to **JobPilot Autofill**.
5. Optional: add a photo on the Profile tab, for forms that ask for one.

**Apply to many jobs in one go:**
1. Click the JobPilot icon, tick **Submit for me** (and, if you accept them, the "I agree / privacy" boxes option),
   then press **Apply to 25 jobs for me**.
2. It opens your best-scoring tailored jobs one at a time (India or worldwide, never Bangalore/Mumbai, no senior
   roles), follows the job board's buttons to the company's own form (Himalayas: *Apply now* → *I'm ready to apply*
   → *Apply for Position*), fills it, attaches the tailored resume and your photo, and submits it.
3. A job counts as **Applied** only when the site confirms it ("Thank you for applying", "Application received"…).
   JobPilot keeps what the site said and the page address on the job, and a screenshot in `data/ext-shots/`.
4. It only sends what it can finish on its own. When a site wants a CAPTCHA, a human check, a login, a code sent to
   your email or an answer it doesn't know, it closes that tab and moves on, and won't retry that job until the
   extension changes. If the company's own page says Bangalore or Mumbai, the job is marked Skipped.
5. Salary boxes get Indian Rupee and per-year, and city boxes get the matching suggestion picked.

You can also start a run without opening Chrome's popup (Chrome must be open; the extension checks every 30 s):

```bash
curl -X POST -H "X-JobPilot: extension" -H "Content-Type: application/json" -d '{"count":25}' localhost:8080/api/ext/run-request
```

or apply to particular jobs with `-d '{"count":0,"ids":[760,764]}'`, and follow it with:

```bash
curl -H "X-JobPilot: extension" localhost:8080/api/ext/log
```

**Apply to links you found yourself:** on JobPilot's **Apply** page, paste up to 20 links to job pages or application
forms and press **Apply to these**. JobPilot reads each page, tailors your resume and cover letter, and the extension
fills and submits it in Chrome (same rules: only what it can finish on its own).

**Only recent postings:** JobPilot keeps and applies to jobs posted in the last 45 days (change it on the Profile
page). Manatal pages show no date, so it's estimated from the job's number, which Manatal counts up across all
companies (about 100,000 a month); many staffing firms leave years-old postings open there.

**One job at a time:** open it from JobPilot with **Open the form ↗**, click the icon and press **Do this tab**.
With **Submit for me** off it only fills; you check and press Submit, then **I submitted it myself**.

The extension reloads itself when its files change, so after an update there's nothing to click.
It only talks to JobPilot on `localhost:8080`, and JobPilot only answers requests that carry the extension's
header, so other websites can't read your details. It never solves human checks.

### Start automatically on login (Linux with systemd)

```bash
./scripts/install-autostart.sh
```

This builds the jar and installs a user service, so http://localhost:8080 is available whenever you are logged in.
Re-run it after pulling new code. Check it with `systemctl --user status jobpilot` and follow logs with
`journalctl --user -u jobpilot -f`. To remove it, run `./scripts/uninstall-autostart.sh` (your data is kept).

### Run the tests

```bash
./mvnw test
```

`FormFillerTest` fills a local Greenhouse-style form with fake data and checks that it never submits
(skipped if Chrome is not installed). `MailServiceTest` sends through a fake local mail server, so nothing really goes out.

## Usage

1. **Profile**: upload your resume (PDF) and check the extracted text; fill in your details (name, email, phone, LinkedIn…);
   set your niche (job titles, skills, words to skip such as `senior`, preferred locations); add companies by their
   board name from `boards.greenhouse.io/<name>`, `jobs.lever.co/<name>`, `jobs.ashbyhq.com/<name>`, `<name>.keka.com/careers`
   or `jobs.smartrecruiters.com/<Name>`. The setup checklist turns green when everything is ready.
2. **Board**: press **Search jobs now**, filter by title, company, location, source and minimum score, and move jobs you like to **Shortlisted**.
3. **Apply**
   - **Tailor**: the AI writes a resume summary and cover letter for the job (30 seconds to a few minutes). Edit them on the job page; the PDFs rebuild when you save.
   - **Auto-fill**: Chrome opens the real application form, fills it, and answers the screening questions from
     **Profile → Application answers** (country, sponsorship, school, degree, graduation, CGPA, availability, open-source
     links, plus your own "question words = answer" lines). Open questions like "Why us?" are drafted by the local AI
     from your resume and flagged for you to read. Legal agreements, optional diversity questions and facts missing from
     your Profile are always left for you. **Check everything and press Submit yourself.**
   - **Submitted**: moves the job to Applied.
4. **Email HR** (bottom of each job page)
   - **Find emails** reads the job post and the company's public pages (careers, contact, about) and lists addresses with their source
     and how much to trust them. If nothing HR-like is published, it adds `careers@` / `hr@` / `recruiting@` as marked guesses.
   - **Add someone yourself** with a recruiter's name to get the usual address patterns (first.last@…) as guesses, or paste a known address.
   - **Write email**: the AI drafts a short note with your resume attached. Edit it, then press **Send**.
   - The **Outreach** tab lists drafts, sent emails and follow-ups due after 6 days. Press **They replied** when someone answers.
5. **Autopilot** (optional): pick Fresher or Experienced (and your years), switch on Shortlist / Tailor / Auto-fill, set the
   minimum score (default 70) and limits (jobs per run, forms waiting). After each search it does those steps for you;
   the tab lists filled forms waiting for your Submit and a log of what it did.
6. Back on the **Board**, move jobs to Interview / Offer / Rejected as replies come in.

## Project structure

```
job-pilot/
├── src/main/java/com/jobpilot/
│   ├── source/     # One class per job platform (implement JobSource to add one)
│   ├── search/     # Runs all sources, scores, de-duplicates, saves
│   ├── profile/    # Profile and resume upload (PDF text extraction)
│   ├── tailor/     # Ollama client, prompts, PDF generation
│   ├── apply/      # Playwright form filling (Greenhouse, Lever, Ashby, Workable, Keka)
│   ├── autopilot/  # Shortlist → tailor → auto-fill after each search
│   ├── outreach/   # Email finder, drafting, Gmail sending, follow-ups
│   ├── job/        # Job entity and pipeline statuses
│   ├── config/     # App properties and HTTP client setup
│   └── web/        # Controllers for Board, Autopilot, Apply, Outreach, Profile and job pages
├── src/main/resources/
│   ├── templates/  # Thymeleaf pages, plus pdf/ templates for resume and cover letter
│   └── application.yml
├── scripts/        # Linux autostart install / uninstall
└── docs/           # Screenshots
```

## Privacy and your data

- The app listens only on `127.0.0.1`, so nobody else on your network can open it.
- Everything lives in the `data/` folder next to the app: the database (including your Gmail App Password, if saved),
  your uploaded resume and the generated PDFs. On Linux and Mac the folder is made readable only by your user account.
- `data/` is in `.gitignore`, so it is never pushed. Back it up to keep your history; delete it to start fresh.
- To share with friends, each person runs their own copy. That keeps it free and keeps everyone's data private.

## Limits

- Auto-fill covers Greenhouse, Lever, Ashby, Workable and Keka forms. For other sites, open the posting and use the PDFs.
- Keka forms end with a small captcha; JobPilot never solves it, you type it before Submit.
- SmartRecruiters and Himalayas are searched, but their bot protection blocks automated browsers, so you open those
  forms in your own browser ("Open form myself").
- Naukri, LinkedIn, Internshala, Wellfound, Instahyre and similar job sites need an account (and usually an OTP) to apply,
  so they aren't searched.
- LinkedIn, Naukri and Indeed are not scraped: their terms forbid it and accounts get banned.
- Many companies don't publish a hiring email, so you may only get guesses, which can bounce. A recruiter's name
  (looked up by you) plus **Add someone yourself** works better.
- Replies aren't read automatically yet.
- The default model (`llama3.2`) writes simply. Larger models (for example `ollama pull qwen2.5:7b`, then set it on
  the Profile tab) write better but need more RAM and time.
- The tailored resume uses a clean, plain layout built from your resume text. If you prefer your own design, use your original PDF.

## What I learned

- Putting several third-party job APIs behind one `JobSource` interface.
- Driving a real browser with Playwright and filling forms that differ from site to site.
- Using a small local LLM carefully: constraining what it writes and checking every fact against the source resume.
- Building a private, local-first app with Spring Boot, Thymeleaf and an embedded database.

## Roadmap

- [x] Job search, filters, scoring, status board
- [x] Profile tab with resume upload and niche settings
- [x] Tailored resume and cover letter with local AI
- [x] Auto-fill Greenhouse, Lever, Ashby, Workable and Keka applications
- [x] Answer screening questions from your Profile
- [x] Find HR emails, draft and send outreach, follow-up reminders
- [ ] Read Gmail replies and move jobs to Interview / Rejected automatically

## Author

**Rahul Singh**

[![GitHub](https://img.shields.io/badge/GitHub-Rahul--web01-181717?logo=github)](https://github.com/Rahul-web01)
[![LinkedIn](https://img.shields.io/badge/LinkedIn-rahul--singh--cs-0A66C2?logo=linkedin)](https://www.linkedin.com/in/rahul-singh-cs)

## License

MIT. See [LICENSE](LICENSE).

The company list imported at runtime comes from the career-ops employer registry
(https://github.com/career-ops-hq/career-ops, `employers/`), © career-ops contributors, licensed CC BY 4.0. It is
downloaded to your machine, not stored in this repository.

---

<div align="center">

If you found this useful, consider giving it a ⭐

</div>


## Engineering notes

- **CI:** every push runs `mvn verify`: unit tests, a PostgreSQL integration test (Testcontainers) and a JaCoCo coverage report.
- **Run with Docker:** `docker compose up --build` starts the app with PostgreSQL (schema owned by Flyway migrations in `src/main/resources/db/migration`) and Ollama.
- **Metrics:** Micrometer timers and counters per source (`/actuator/metrics/jobpilot.source.fetch`).
- **Ranking:** `RankingStrategy` has keyword, embedding (Ollama `nomic-embed-text`) and hybrid versions. Label jobs on `/ranking`, and each strategy is scored by precision@10.
- **Resilience:** sources run in parallel on virtual threads with a 4-minute timeout each; temporary HTTP failures (429/5xx/connection) are retried with exponential backoff; one `@ControllerAdvice` maps errors to HTTP answers.
