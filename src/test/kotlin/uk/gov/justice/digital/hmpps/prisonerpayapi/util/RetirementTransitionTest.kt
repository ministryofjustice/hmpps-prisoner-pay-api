package uk.gov.justice.digital.hmpps.prisonerpayapi.util

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate

class RetirementTransitionTest {
  @ParameterizedTest
  @CsvSource(
    "2020-10-06, 1954-10-06",
    "2026-03-31, 1960-03-31",
    "2026-04-05, 1960-04-05",
    "2026-04-06, 1960-04-05",
    "2026-05-05, 1960-04-05",
    "2026-05-06, 1960-04-06",
    "2026-06-05, 1960-05-05",
    "2026-07-05, 1960-05-05",
    "2026-07-06, 1960-05-06",
    "2026-11-30, 1960-07-31",
    "2026-12-07, 1960-08-05",
    "2027-09-30, 1960-12-31",
    "2027-11-30, 1961-01-31",
    "2028-02-05, 1961-03-05",
    "2028-03-05, 1961-03-05",
    "2028-03-06, 1961-03-06",
    "2044-02-28, 1977-02-28",
    "2044-04-05, 1977-04-05",
    "2044-04-06, 1977-04-05",
    "2044-05-05, 1977-04-05",
    "2044-05-06, 1977-05-05",
    "2044-07-05, 1977-05-05",
    "2044-07-06, 1977-06-05",
    "2046-01-06, 1978-03-05",
    "2046-03-05, 1978-03-05",
    "2046-03-06, 1978-04-05",
    "2046-04-05, 1978-04-05",
    "2046-04-06, 1978-04-06",
    "2048-02-29, 1980-02-29",
  )
  fun `calculates inclusive cutoff at timetable boundaries`(date: LocalDate, expected: LocalDate) {
    assertThat(latestRetiredDob(date)).isEqualTo(expected)
  }

  @Test
  fun `checks every birth date in age 67 transition`() {
    val first = LocalDate.of(1960, 4, 6)
    for (cohort in 0..10) {
      val start = first.plusMonths(cohort.toLong())
      val end = first.plusMonths(cohort + 1L).minusDays(1)
      var dob = start
      while (!dob.isAfter(end)) {
        val pensionDate = dob.plusMonths(66L * 12 + cohort + 1)
        assertThat(latestRetiredDob(pensionDate.minusDays(1))).`as`("day before %s reaches pension age", dob).isBefore(dob)
        assertThat(latestRetiredDob(pensionDate)).`as`("day %s reaches pension age", dob).isAfterOrEqualTo(dob)
        dob = dob.plusDays(1)
      }
    }
  }

  @Test
  fun `checks every fixed date cohort in age 68 transition`() {
    val firstCohort = LocalDate.of(1977, 4, 6)
    val firstPensionDate = LocalDate.of(2044, 5, 6)
    for (cohort in 0..11) {
      val firstDob = firstCohort.plusMonths(cohort.toLong())
      val lastDob = firstCohort.plusMonths(cohort + 1L).minusDays(1)
      val pensionDate = firstPensionDate.plusMonths(cohort * 2L)
      assertThat(latestRetiredDob(pensionDate.minusDays(1))).`as`("before cohort %s", cohort).isEqualTo(firstDob.minusDays(1))
      assertThat(latestRetiredDob(pensionDate)).`as`("on cohort %s", cohort).isEqualTo(lastDob)
    }
  }

  @Test
  fun `rejects dates before the supported timetable`() {
    assertThatThrownBy { latestRetiredDob(LocalDate.of(2020, 10, 5)) }
      .isInstanceOf(IllegalArgumentException::class.java)
  }
}
