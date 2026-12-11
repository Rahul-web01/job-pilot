#!/bin/bash
# Keeps handing tailored jobs to the JobPilot Autofill extension, a few at a time, until TARGET applications exist
# (Applied or later) since SINCE. Never sends more jobs at once than are still needed, so it can't overshoot.
# Needs JobPilot running, Chrome open with the extension, and Autopilot tailoring the shortlisted jobs.
#   bash scripts/apply-until.sh 54 '2026-12-06 09:00:00'
TARGET=${1:?how many applications in total}
SINCE=${2:-1970-01-01 00:00:00}
cd "$(dirname "$0")/.." || exit 1
H="X-JobPilot: extension"
H2=$(ls ~/.m2/repository/com/h2database/h2/*/h2-*.jar | tail -1)
sql() { java -cp "$H2" org.h2.tools.Shell -url "jdbc:h2:file:./data/jobpilot;AUTO_SERVER=TRUE" -user sa -password "" -sql "$1" 2>&1; }
TRIED=data/apply-until-tried.txt
# your Profile's 'Only jobs posted in the last (days)'
AGE=$(sql "select coalesce(max_job_age_days, 45) from profile" | sed -n 2p | tr -d ' ')
AGE=${AGE:-45}
touch "$TRIED"
for round in $(seq 1 120); do
  applied=$(sql "select count(*) from job where status in ('APPLIED','EMAILED','INTERVIEW','OFFER','REJECTED') and status_changed_at > TIMESTAMP '$SINCE'" | sed -n 2p | tr -d ' ')
  echo "$(date +%T) applied=$applied target=$TARGET"
  [ "$applied" -ge "$TARGET" ] && { echo "reached $TARGET"; exit 0; }
  need=$((TARGET - applied))
  batch=$(( need < 5 ? need : 5 ))
  ids=$(sql "select id from job where source in ('manatal','himalayas','link','lever','greenhouse','ashby','workable','smartrecruiters','recruitee','breezy','amazon','workday','pinpoint','rippling') and status in ('SHORTLISTED','TAILORED') and tailor_state='DONE'
      and (posted_at is null or posted_at > DATEADD('DAY', -$AGE, CURRENT_TIMESTAMP))
      and (lower(location) like '%india%' or lower(location) like '%worldwide%' or lower(location) like '%anywhere%')
      and not regexp_like(lower(title), '\\.net|dotnet|c#|php|laravel|magento|wordpress|abap|\\bsap\\b|salesforce|golang|senior|lead|architect|manager')
      order by case source when 'manatal' then 0 else 1 end, score desc" | grep -E '^[0-9]+ *$' | tr -d ' ' | grep -vxF -f "$TRIED" | head -$batch | paste -sd,)
  if [ -z "$ids" ]; then
    if curl -s localhost:8080/autopilot | grep -qE "Tailoring|Searching|Shortlisting"; then sleep 60; continue; fi
    echo "nothing left to send"; exit 0
  fi
  echo "$ids" | tr ',' '\n' >> "$TRIED"
  n=$(curl -s -H "$H" localhost:8080/api/ext/log | grep -c "Done:")
  curl -s -X POST -H "$H" -H "Content-Type: application/json" localhost:8080/api/ext/run-request -d "{\"count\":0,\"ids\":[$ids]}" > /dev/null
  for i in $(seq 1 180); do [ "$(curl -s -H "$H" localhost:8080/api/ext/log | grep -c "Done:")" -gt "$n" ] && break; sleep 5; done
  curl -s -H "$H" localhost:8080/api/ext/log | awk '/Applying to/{buf=""} {buf=buf"\n"$0} END{print buf}' | grep -E "SUBMITTED|Needs you|refused|Skipped|Done" | cut -c1-200
done
