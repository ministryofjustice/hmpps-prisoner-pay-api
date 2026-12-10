insert into pay_rate (prison_code, type, start_date, rate, created_date_time, created_by)
select prison_id, 'RETIRED', date '2026-12-10', 65, now(), 'PRISONER_PAY_API'
from prison_configuration
on conflict (prison_code, type, start_date) do nothing;
