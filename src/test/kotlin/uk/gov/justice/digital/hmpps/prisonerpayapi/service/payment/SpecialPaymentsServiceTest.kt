package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import uk.gov.justice.digital.hmpps.prisonerpayapi.common.TimeSlot
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SpecialPaymentsServiceTest {
  val clock: Clock = Clock.fixed(Instant.parse("2025-07-23T12:34:56Z"), ZoneId.of("Europe/London"))

  val specialPaymentsService = SpecialPaymentsService(clock)

  @ParameterizedTest
  @CsvSource(
    "2025-01-13, true",
    "2025-01-14, true",
    "2025-01-15, true",
    "2025-01-16, true",
    "2025-01-17, true",
    "2025-01-18, false",
    "2025-01-19, false",
  )
  fun `retirement pays a daily rate only on weekdays`(date: LocalDate, payable: Boolean) {
    val retired = payStatusPeriod(type = PayStatusType.RETIRED, startDate = LocalDate.of(2025, 1, 13), endDate = LocalDate.of(2025, 1, 19))
    val rate = payRate(type = PayStatusType.RETIRED, rate = 65)
    val result = specialPaymentsService.calcPayments(date, listOf(retired), mapOf(retired.type to rate))

    if (payable) {
      assertThat(result).hasSize(1)
      with(result.single()) {
        assertThat(timeSlot).isNull()
        assertThat(paymentType).isEqualTo(retired.type.paymentType)
        assertThat(eventDate).isEqualTo(date)
        assertThat(paymentAmount).isEqualTo(65)
        assertThat(prisonerNumber).isEqualTo(retired.prisonerNumber)
        assertThat(prisonCode).isEqualTo(retired.prisonCode)
        assertThat(paymentDateTime).isEqualTo(LocalDateTime.now(clock))
      }
    } else {
      assertThat(result).isEmpty()
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = [false, true])
  fun `retirement pay stops the day after the inclusive end date`(sameDayPeriod: Boolean) {
    val endDate = LocalDate.of(2026, 1, 15)
    val retired = payStatusPeriod(
      type = PayStatusType.RETIRED,
      startDate = if (sameDayPeriod) endDate else endDate.minusDays(1),
      endDate = endDate,
    )
    val rates = mapOf(retired.type to payRate(type = retired.type, rate = 65))

    val paymentsOnEndDate = specialPaymentsService.calcPayments(endDate, listOf(retired), rates)

    assertThat(paymentsOnEndDate).hasSize(1)
    with(paymentsOnEndDate.single()) {
      assertThat(paymentType).isEqualTo(retired.type.paymentType)
      assertThat(eventDate).isEqualTo(endDate)
      assertThat(paymentAmount).isEqualTo(65)
    }
    assertThat(specialPaymentsService.calcPayments(endDate.plusDays(1), listOf(retired), rates)).isEmpty()
  }

  @ParameterizedTest
  @CsvSource(
    "65, 40, LONG_TERM_SICK, 2",
    "85, 40, RETIRED, 1",
    "80, 40, RETIRED, 1",
    "2147483647, 2147483647, LONG_TERM_SICK, 2",
  )
  fun `highest daily total takes precedence regardless of period order`(
    retirementRate: Int,
    sickRate: Int,
    expected: PayStatusType,
    count: Int,
  ) {
    val date = LocalDate.of(2025, 1, 16)
    val retired = payStatusPeriod(type = PayStatusType.RETIRED, startDate = date, endDate = date)
    val sick = payStatusPeriod(startDate = date, endDate = null)
    val rates = mapOf(
      sick.type to payRate(startDate = date, rate = sickRate),
      retired.type to payRate(type = retired.type, startDate = date, rate = retirementRate),
    )
    listOf(listOf(retired, sick), listOf(sick, retired)).forEach { periods ->
      val payments = specialPaymentsService.calcPayments(date, periods, rates)
      assertThat(payments).hasSize(count)
      assertThat(payments).allSatisfy {
        assertThat(it.paymentType).isEqualTo(expected.paymentType)
        assertThat(it.paymentAmount).isEqualTo(if (expected == PayStatusType.RETIRED) retirementRate else sickRate)
      }
      assertThat(payments.map { it.timeSlot }).isEqualTo(if (expected == PayStatusType.RETIRED) listOf(null) else listOf(TimeSlot.AM, TimeSlot.PM))
    }
    assertThat(specialPaymentsService.calcPayments(date.plusDays(1), listOf(retired, sick), rates)).hasSize(2)
    assertThat(specialPaymentsService.calcPayments(date, listOf(sick, retired), rates - retired.type)).isEmpty()
    assertThat(specialPaymentsService.calcPayments(date, listOf(sick, retired), rates - sick.type)).isEmpty()
  }

  @Test
  fun `highest daily total is selected among overlapping sick statuses`() {
    val date = LocalDate.of(2025, 1, 16)
    val longTerm = payStatusPeriod(type = PayStatusType.LONG_TERM_SICK, startDate = date, endDate = null)
    val shortTerm = payStatusPeriod(type = PayStatusType.SHORT_TERM_SICK, startDate = date, endDate = null)
    val rates = mapOf(
      longTerm.type to payRate(type = longTerm.type, rate = 40),
      shortTerm.type to payRate(type = shortTerm.type, rate = 60),
    )
    listOf(listOf(longTerm, shortTerm), listOf(shortTerm, longTerm)).forEach { periods ->
      val payments = specialPaymentsService.calcPayments(date, periods, rates)
      assertThat(payments).hasSize(2).allSatisfy {
        assertThat(it.paymentType).isEqualTo(shortTerm.type.paymentType)
        assertThat(it.paymentAmount).isEqualTo(60)
      }
    }
  }

  @ParameterizedTest
  @EnumSource(value = PayStatusType::class, names = ["RETIRED"], mode = EnumSource.Mode.EXCLUDE)
  fun `should calculate special payments for a prisoner`(type: PayStatusType) {
    val eventDate = LocalDate.of(2025, 1, 16)

    val payStatusPeriod = payStatusPeriod(type = type, startDate = eventDate.minusDays(1), endDate = null)

    val payRate = payRate(type = type, startDate = eventDate.minusDays(1))

    val result = specialPaymentsService.calcPayments(eventDate, listOf(payStatusPeriod), mapOf(type to payRate))

    assertThat(result).hasSize(2)

    with(result[0]) {
      assertThat(prisonCode).isEqualTo(payStatusPeriod.prisonCode)
      assertThat(prisonerNumber).isEqualTo(payStatusPeriod.prisonerNumber)
      assertThat(this.eventDate).isEqualTo(eventDate)
      assertThat(timeSlot).isEqualTo(TimeSlot.AM)
      assertThat(paymentType).isEqualTo(payStatusPeriod.type.paymentType)
      assertThat(paymentDateTime).isEqualTo(LocalDateTime.now(clock))
      assertThat(paymentAmount).isEqualTo(99)
    }

    with(result[1]) {
      assertThat(prisonCode).isEqualTo(payStatusPeriod.prisonCode)
      assertThat(prisonerNumber).isEqualTo(payStatusPeriod.prisonerNumber)
      assertThat(this.eventDate).isEqualTo(eventDate)
      assertThat(timeSlot).isEqualTo(TimeSlot.PM)
      assertThat(paymentType).isEqualTo(type.paymentType)
      assertThat(paymentDateTime).isEqualTo(LocalDateTime.now(clock))
      assertThat(paymentAmount).isEqualTo(99)
    }
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should return no payments if there are no special payments for the prisoner`(type: PayStatusType) {
    val eventDate = LocalDate.of(2025, 1, 16)

    val payRate = payRate(startDate = eventDate.minusDays(1))

    val result = specialPaymentsService.calcPayments(eventDate, emptyList(), mapOf(type to payRate))

    assertThat(result).isEmpty()
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should use an active pay status period when an earlier period is inactive`(type: PayStatusType) {
    val eventDate = LocalDate.of(2025, 1, 16)

    val payStatusPeriod1 = payStatusPeriod(type = type, startDate = eventDate.plusDays(1), endDate = null)
    val payStatusPeriod2 = payStatusPeriod(type = type, startDate = eventDate.minusDays(1), endDate = null)

    val payRate = payRate(startDate = eventDate.minusDays(1))

    val result = specialPaymentsService.calcPayments(eventDate, listOf(payStatusPeriod1, payStatusPeriod2), mapOf(type to payRate))

    assertThat(result).hasSize(if (type == PayStatusType.RETIRED) 1 else 2)
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should be no payments if the special payment is not active on the date`(type: PayStatusType) {
    val eventDate = LocalDate.of(2025, 1, 18) // Weekend

    val payStatusPeriod = payStatusPeriod(type = type, startDate = eventDate.plusDays(1), endDate = null)

    val payRate = payRate(startDate = eventDate.minusDays(1))

    val result = specialPaymentsService.calcPayments(eventDate, listOf(payStatusPeriod), mapOf(type to payRate))

    assertThat(result).isEmpty()
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should be no payments if no pay rate exists`(type: PayStatusType) {
    val eventDate = LocalDate.of(2025, 1, 16)

    val payStatusPeriod = payStatusPeriod(type = type, startDate = eventDate.minusDays(1), endDate = null)

    val result = specialPaymentsService.calcPayments(eventDate, listOf(payStatusPeriod), emptyMap())

    assertThat(result).isEmpty()
  }
}
