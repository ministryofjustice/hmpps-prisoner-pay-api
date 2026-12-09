package uk.gov.justice.digital.hmpps.prisonerpayapi.util

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
// TODO: Use a database managed table with admin screen to manage retirement transitions instead of hardcoding them in code.
// This will allow for easier updates and maintenance of retirement transition rules without requiring code changes and redeployment.
private data class RetirementTransition(
  val firstCohortStart: LocalDate,
  val firstPensionDate: LocalDate,
)

private val age67Transition = RetirementTransition(LocalDate.of(1960, 4, 6), LocalDate.of(2026, 5, 6))
private val age68Transition = RetirementTransition(LocalDate.of(1977, 4, 6), LocalDate.of(2044, 5, 6))
private val age68BirthdayStart = LocalDate.of(2046, 4, 6)
private val earliestSupportedDate = LocalDate.of(2020, 10, 6)

fun latestRetiredDob(asOf: LocalDate): LocalDate {
  require(!asOf.isBefore(earliestSupportedDate)) { "Retirement cutoff is supported from $earliestSupportedDate" }

  if (asOf.isBefore(age67Transition.firstPensionDate)) {
    return minOf(minusMonthsClamped(asOf, 66L * 12), age67Transition.firstCohortStart.minusDays(1))
  }
  if (asOf.isBefore(age68Transition.firstPensionDate)) {
    // The 2026 transition adds months to each cohort's pension age; the following cohort starts two months later.
    val step = (ChronoUnit.MONTHS.between(age67Transition.firstPensionDate, asOf) / 2)
      .coerceAtMost(11)
    if (step < 11) {
      val cutoff = minusMonthsClamped(asOf, 66L * 12 + step + 1)
      return minOf(cutoff, age67Transition.firstCohortStart.plusMonths(step + 1).minusDays(1))
    }
    return minOf(minusMonthsClamped(asOf, 67L * 12), age68Transition.firstCohortStart.minusDays(1))
  }
  if (asOf.isBefore(age68BirthdayStart)) {
    // The 2044 transition instead assigns a fixed pension date to each complete birth cohort.
    val step = (ChronoUnit.MONTHS.between(age68Transition.firstPensionDate, asOf) / 2)
      .coerceAtMost(11)
    return age68Transition.firstCohortStart.plusMonths(step + 1).minusDays(1)
  }
  return minusMonthsClamped(asOf, 68L * 12)
}

private fun minusMonthsClamped(asOf: LocalDate, months: Long): LocalDate {
  val birthMonth = YearMonth.from(asOf).minusMonths(months)
  val dob = birthMonth.atDay(minOf(asOf.dayOfMonth, birthMonth.lengthOfMonth()))

  // Several end-of-month birthdays can reach pension age on the same day.
  val nextDay = dob.plusDays(1)
  val targetMonth = YearMonth.from(nextDay).plusMonths(months)
  val nextDayQualifies = targetMonth.atDay(minOf(nextDay.dayOfMonth, targetMonth.lengthOfMonth()))

  return if (nextDay.month == dob.month && !nextDayQualifies.isAfter(asOf)) {
    birthMonth.atEndOfMonth()
  } else {
    dob
  }
}
