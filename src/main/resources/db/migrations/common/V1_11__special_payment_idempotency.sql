create table special_payment_day (
    prisoner_number varchar(7) not null,
    event_date date not null,
    primary key (prisoner_number, event_date)
);

create unique index payment__special_session_idx
    on payment (prisoner_number, event_date, time_slot) nulls not distinct
    where payment_type in ('LONG_TERM_SICK', 'SHORT_TERM_SICK', 'RETIRED');
