# 6. Retirement transition rules

The retirement job uses the UK [State Pension age timetable](https://www.gov.uk/government/publications/state-pension-age-timetable/state-pension-age-timetable)
to calculate the latest date of birth eligible on its run date. This document describes the
implemented rules, not a guarantee of future legislation or a complete historic pension calculator.

## How the cutoff is used

`latestRetiredDob(asOf)` returns an **inclusive** date-of-birth cutoff. The job passes it as `toDob`
to Prisoner Search for each prison enabled for retirement processing; a person born on or before that
date is age-eligible. The client also checks that returned dates of birth are not later than the
cutoff.

The run date is taken from the application's clock in its configured time zone. The calculation
supports dates from **6 October 2020** onwards; earlier dates are rejected rather than applying the
historical pension schedules.

Age eligibility does not itself guarantee a new period: the job skips a prisoner with a `RETIRED`
period covering the run date. The payment job pays eligible retirement periods once per weekday
at the daily rate. See the
[retirement job](../README.md#retirement-job) for configuration and processing details.

## Transition from 66 to 67

People born from 6 October 1954 to 5 April 1960 reach State Pension age on their 66th birthday.
For the following birth cohorts, pension age increases by one month for each cohort:

| Date of birth, inclusive | State Pension age |
| --- | --- |
| 6 April 1960 – 5 May 1960 | 66 years and 1 month |
| 6 May 1960 – 5 June 1960 | 66 years and 2 months |
| 6 June 1960 – 5 July 1960 | 66 years and 3 months |
| 6 July 1960 – 5 August 1960 | 66 years and 4 months |
| 6 August 1960 – 5 September 1960 | 66 years and 5 months |
| 6 September 1960 – 5 October 1960 | 66 years and 6 months |
| 6 October 1960 – 5 November 1960 | 66 years and 7 months |
| 6 November 1960 – 5 December 1960 | 66 years and 8 months |
| 6 December 1960 – 5 January 1961 | 66 years and 9 months |
| 6 January 1961 – 5 February 1961 | 66 years and 10 months |
| 6 February 1961 – 5 March 1961 | 66 years and 11 months |
| 6 March 1961 – 5 April 1977 | 67th birthday |

Within each transition cohort, a person becomes eligible when their own date of birth plus the
applicable age is reached. The cutoff is capped at the end of that cohort until the next cohort
starts reaching pension age. For example:

| Run date | Inclusive cutoff | Explanation |
| --- | --- | --- |
| 5 May 2026 | 5 April 1960 | The first transition cohort has not yet reached pension age. |
| 6 May 2026 | 6 April 1960 | The first person in the 66 years and 1 month cohort becomes eligible. |
| 5 July 2026 | 5 May 1960 | The preceding cohort remains the cutoff before the next cohort starts. |
| 6 July 2026 | 6 May 1960 | The 66 years and 2 months cohort starts becoming eligible. |
| 7 December 2026 | 5 August 1960 | The preceding cohort is complete; the next cohort starts on 6 January 2027. |
| 6 March 2028 | 6 March 1961 | The first person in the 67th-birthday cohort becomes eligible. |

### Month ends and leap days

When adding the applicable age in calendar months, a day that does not exist in the target month
is clamped to that month's last day. The cutoff includes **all** birthdays that reach pension age
on that day. For example, someone born on 31 July 1960 reaches 66 years and 4 months on
30 November 2026, so the cutoff that day is 31 July 1960. Similarly, 31 December 1960 and
31 January 1961 reach their transition ages on 30 September and 30 November 2027 respectively.

## Transition from 67 to 68

Unlike the preceding transition, each cohort below reaches pension age on a **fixed date**, not
on an individual birthday plus months. On that date the entire cohort becomes eligible:

| Date of birth, inclusive | State Pension age reached |
| --- | --- |
| 6 April 1977 – 5 May 1977 | 6 May 2044 |
| 6 May 1977 – 5 June 1977 | 6 July 2044 |
| 6 June 1977 – 5 July 1977 | 6 September 2044 |
| 6 July 1977 – 5 August 1977 | 6 November 2044 |
| 6 August 1977 – 5 September 1977 | 6 January 2045 |
| 6 September 1977 – 5 October 1977 | 6 March 2045 |
| 6 October 1977 – 5 November 1977 | 6 May 2045 |
| 6 November 1977 – 5 December 1977 | 6 July 2045 |
| 6 December 1977 – 5 January 1978 | 6 September 2045 |
| 6 January 1978 – 5 February 1978 | 6 November 2045 |
| 6 February 1978 – 5 March 1978 | 6 January 2046 |
| 6 March 1978 – 5 April 1978 | 6 March 2046 |
| 6 April 1978 onwards | 68th birthday |

For example, the cutoff is 5 April 1977 on 5 May 2044, then advances to 5 May 1977 on
6 May 2044. It remains at 5 May 1977 until 6 July 2044. After the final fixed-date cohort,
the cutoff remains 5 April 1978 until 6 April 2046, when people born from 6 April 1978 begin
reaching their 68th birthdays.

## Maintenance and sources

The transition dates are currently maintained in code, not in configuration or a database.
Changes to legislation require reviewing the calculation, tests and this document. The timetable
for the increase to 68 may change following a future government review. A database-managed
timetable and admin screen are a future consideration, not implemented functionality.

- [GOV.UK State Pension age timetable](https://www.gov.uk/government/publications/state-pension-age-timetable/state-pension-age-timetable)
- [Retirement transition calculation](../src/main/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/util/RetirementTransition.kt)
- [Transition boundary tests](../src/test/kotlin/uk/gov/justice/digital/hmpps/prisonerpayapi/util/RetirementTransitionTest.kt)

[Index](README.md) | [Retirement job](../README.md#retirement-job)
