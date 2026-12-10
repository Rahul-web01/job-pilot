#!/usr/bin/env python3
"""Checks which companies have fresher tech jobs in India on Greenhouse, Lever or Ashby (free public APIs).
   python3 scripts/probe-boards.py razorpay zeta hevodata ...
Prints, per board: total jobs, Indian jobs, and fresher-level tech jobs in India posted in the last 45 days
(with the pay when the posting states it)."""
import concurrent.futures as cf, datetime, json, re, sys, urllib.request

FRESHER = re.compile(r'\b(intern|internship|new grad|graduate|campus|trainee|apprentice|fresher|early career|junior|jr\.?|'
                     r'entry[- ]level|associate)\b|\b(engineer|developer|sde|swe)\s*-?\s*(i|1)\b', re.I)
SENIOR = re.compile(r'\b(senior|sr\.?|staff|principal|lead|manager|architect|director|head)\b', re.I)
TECH = re.compile(r'engineer|developer|sde|software|backend|full ?stack|web|java|programmer', re.I)
INDIA = re.compile(r'india|\bIN\b|hyderabad|pune|chennai|noida|gurugram|gurgaon|delhi|bangalore|bengaluru|mumbai|kolkata|'
                   r'ahmedabad|jaipur|indore|lucknow|kochi|coimbatore|chandigarh|remote', re.I)
NOW = datetime.datetime.now(datetime.timezone.utc)

def get(u):
    return json.load(urllib.request.urlopen(urllib.request.Request(u, headers={'User-Agent': 'Mozilla/5.0'}), timeout=20))

def recent(ts):
    try:
        d = (datetime.datetime.fromtimestamp(ts / 1000, datetime.timezone.utc) if isinstance(ts, (int, float))
             else datetime.datetime.fromisoformat(str(ts).replace('Z', '+00:00')))
        return (NOW - d).days <= 45
    except Exception:
        return True

def fit(title, loc):
    return INDIA.search(loc or '') and FRESHER.search(title) and not SENIOR.search(title) and TECH.search(title)

def boards(s):
    out = []
    try:
        jobs = get(f'https://boards-api.greenhouse.io/v1/boards/{s}/jobs').get('jobs', [])
        out.append(('greenhouse', len(jobs), [(j['title'], (j.get('location') or {}).get('name', ''), '') for j in jobs
                                              if fit(j['title'], (j.get('location') or {}).get('name', '')) and recent(j.get('updated_at'))]))
    except Exception:
        pass
    try:
        jobs = get(f'https://api.lever.co/v0/postings/{s}?mode=json')
        out.append(('lever', len(jobs), [(j['text'], (j.get('categories') or {}).get('location', ''), str(j.get('salaryRange') or ''))
                                         for j in jobs if fit(j['text'], (j.get('categories') or {}).get('location', '') + ' ' + (j.get('country') or ''))
                                         and recent(j.get('createdAt'))]))
    except Exception:
        pass
    try:
        jobs = get(f'https://api.ashbyhq.com/posting-api/job-board/{s}?includeCompensation=true').get('jobs', [])
        out.append(('ashby', len(jobs), [(j['title'], j.get('location', ''), ((j.get('compensation') or {}).get('compensationTierSummary') or ''))
                                         for j in jobs if fit(j['title'], j.get('location', '')) and recent(j.get('publishedAt'))]))
    except Exception:
        pass
    return s, [b for b in out if b[1]]

with cf.ThreadPoolExecutor(12) as ex:
    for slug, found in ex.map(boards, sorted(set(sys.argv[1:]))):
        for name, n, hits in found:
            if hits:
                print(f'{name:10} {slug:18} jobs={n:4} fresher-in-India={len(hits)}')
                for t, loc, pay in hits[:6]:
                    print(f'      {t[:50]:52} {loc[:28]:30} {pay[:40]}')
