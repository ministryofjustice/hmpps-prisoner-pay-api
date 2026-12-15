insert into pay_rate(prison_code, type, start_date, rate, created_date_time, created_by)
values ('RSI', 'RETIRED', '2026-01-01', 65, now(), 'USER1'),
       ('RSI', 'RETIRED', '2026-01-19', 75, now(), 'USER1'),
       ('RSI', 'LONG_TERM_SICK', '2026-01-01', 40, now(), 'USER1'),
       ('RSI', 'LONG_TERM_SICK', '2026-01-19', 35, now(), 'USER1');

insert into pay_status_period(prisoner_number, type, start_date, end_date, created_date_time, created_by, prison_code)
values ('A1111AA', 'RETIRED', '2026-01-14', '2026-01-20', now(), 'USER1', 'RSI'),
       ('A1111AA', 'LONG_TERM_SICK', '2026-01-14', '2026-01-20', now(), 'USER1', 'RSI'),
       ('B2222BB', 'RETIRED', '2026-01-16', '2026-01-19', now(), 'USER1', 'RSI');
