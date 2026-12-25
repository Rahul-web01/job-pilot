-- Indexes for the queries the app runs most (board columns, duplicate checks, daily counters, outreach screens)
create index if not exists idx_job_status_score on job (status, score desc);
create index if not exists idx_job_fingerprint on job (fingerprint);
create index if not exists idx_job_found_at on job (found_at);
create index if not exists idx_job_form_applied_at on job (form_applied_at);
create index if not exists idx_contact_job on contact (job_id);
create index if not exists idx_contact_source_checked on contact (source, checked_at);
create index if not exists idx_outreach_status on outreach_email (status);
create index if not exists idx_outreach_job on outreach_email (job_id);
