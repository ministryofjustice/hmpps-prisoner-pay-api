package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.common.TimeSlot
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payment
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.today
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.yesterday
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.Payment
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayRateRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PaymentRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class PaymentServiceTest {
  val payStatusPeriodRepository: PayStatusPeriodRepository = mock()
  val paymentRepository: PaymentRepository = mock()
  val payRateRepository: PayRateRepository = mock()
  val specialPaymentsService: SpecialPaymentsService = mock()
  val paymentIssuer: PaymentIssuer = mock()
  val clock = Clock.fixed(Instant.parse("2026-01-21T12:00:00Z"), ZoneId.of("Europe/London"))

  val paymentService = PaymentService(
    payStatusPeriodRepository,
    paymentRepository,
    payRateRepository,
    specialPaymentsService,
    paymentIssuer,
    clock,
    2,
  )

  val paymentCaptor = argumentCaptor<Payment>()

  @Test
  fun `should process special payments when there are no previous special payments`() {
    val payStatusPeriodA = payStatusPeriod(prisonerNumber = "A1111AA", startDate = today(clock).minusDays(10), endDate = null)
    val payStatusPeriodB = payStatusPeriod(prisonerNumber = "B2222BB", startDate = yesterday(clock), endDate = null)

    val yesterday = yesterday(clock)
    val twoDaysAgo = yesterday.minusDays(1)
    val now = LocalDateTime.now()

    whenever(payStatusPeriodRepository.findByPrisonCodeAndDate("RSI", twoDaysAgo)).thenReturn(listOf(payStatusPeriodA))
    whenever(payStatusPeriodRepository.findByPrisonCodeAndDate("RSI", yesterday)).thenReturn(listOf(payStatusPeriodA, payStatusPeriodB))

    val payRateA = payRate(startDate = twoDaysAgo, rate = 60)
    val payRateB = payRate(startDate = twoDaysAgo, rate = 70)

    whenever(payRateRepository.findActivePayRates("RSI", twoDaysAgo)).thenReturn(listOf(payRateA))
    whenever(payRateRepository.findActivePayRates("RSI", yesterday)).thenReturn(listOf(payRateB))

    val paymentsATwoDaysAgo = listOf(
      payment(
        prisonerNumber = "A1111AA",
        eventDate = twoDaysAgo,
        eventPeriod = TimeSlot.AM,
        paymentAmount = 60,
        reference = "aaa",
      ),
      payment(
        prisonerNumber = "A1111AA",
        eventDate = twoDaysAgo,
        eventPeriod = TimeSlot.PM,
        paymentDateTime = now,
        paymentAmount = 70,
        reference = "bbb",
      ),
    )

    whenever(specialPaymentsService.calcPayments(twoDaysAgo, listOf(payStatusPeriodA), mapOf(PayStatusType.LONG_TERM_SICK to payRateA))).thenReturn(paymentsATwoDaysAgo)

    val paymentsAYesterday = listOf(
      payment(
        prisonerNumber = "A1111AA",
        eventPeriod = TimeSlot.AM,
        paymentDateTime = now,
        paymentAmount = 50,
        reference = "ccc",
      ),
      payment(
        prisonerNumber = "A1111AA",
        eventPeriod = TimeSlot.PM,
        paymentDateTime = now,
        paymentAmount = 49,
        reference = "ddd",
      ),
    )

    whenever(specialPaymentsService.calcPayments(yesterday, listOf(payStatusPeriodA), mapOf(PayStatusType.LONG_TERM_SICK to payRateB))).thenReturn(paymentsAYesterday)

    val paymentsBYesterday = listOf(
      payment(
        prisonerNumber = "B2222BB",
        eventPeriod = TimeSlot.AM,
        paymentDateTime = now,
        paymentAmount = 50,
        reference = "eee",
      ),
      payment(
        prisonerNumber = "B2222BB",
        eventPeriod = TimeSlot.PM,
        paymentDateTime = now,
        paymentAmount = 49,
        reference = "fff",
      ),
    )

    whenever(specialPaymentsService.calcPayments(yesterday, listOf(payStatusPeriodB), mapOf(PayStatusType.LONG_TERM_SICK to payRateB))).thenReturn(paymentsBYesterday)

    paymentService.processPayments("RSI")

    verify(paymentIssuer, times(6)).issuePayment(paymentCaptor.capture())

    assertThat(paymentCaptor.allValues).containsExactlyInAnyOrderElementsOf(
      listOf(paymentsATwoDaysAgo + paymentsAYesterday + paymentsBYesterday).flatten(),
    )
  }

  @Test
  fun `should process any new special payments as there are previous special payments`() {
    val payStatusPeriod = payStatusPeriod(prisonerNumber = "A1111AA", startDate = today(clock).minusDays(10), endDate = null)

    val yesterday = yesterday(clock)

    whenever(payStatusPeriodRepository.findByPrisonCodeAndDate("RSI", yesterday)).thenReturn(listOf(payStatusPeriod))

    val oldPayments = listOf(payment())

    whenever(paymentRepository.findPayments("A1111AA", yesterday)).thenReturn(oldPayments)

    paymentService.processPayments("RSI")

    verifyNoInteractions(paymentIssuer)
  }

  @Test
  fun `retirement only periods are processed on weekdays`() {
    val fixedClock = Clock.fixed(Instant.parse("2026-01-21T12:00:00Z"), ZoneId.of("Europe/London"))
    val service = PaymentService(payStatusPeriodRepository, paymentRepository, payRateRepository, specialPaymentsService, paymentIssuer, fixedClock, 7)
    val today = today(fixedClock)
    val retired = payStatusPeriod(prisonerNumber = "A1111AA", type = PayStatusType.RETIRED, startDate = today.minusDays(30), endDate = null)
    (1L..7L).forEach { day ->
      whenever(payStatusPeriodRepository.findByPrisonCodeAndDate("RSI", today.minusDays(day))).thenReturn(listOf(retired))
    }

    val rate = payRate(type = PayStatusType.RETIRED, startDate = today.minusDays(30), rate = 65)
    whenever(payRateRepository.findActivePayRates("RSI", today.minusDays(1))).thenReturn(listOf(rate))

    service.processPayments("RSI")

    (1L..7L).filter { today.minusDays(it).dayOfWeek.value <= 5 }.forEach { day ->
      val date = today.minusDays(day)
      verify(paymentRepository).findPayments("A1111AA", date)
      verify(specialPaymentsService).calcPayments(date, listOf(retired), if (day == 1L) mapOf(PayStatusType.RETIRED to rate) else emptyMap())
    }
    verify(paymentRepository, times(5)).findPayments(org.mockito.kotlin.eq("A1111AA"), org.mockito.kotlin.any())
    verifyNoInteractions(paymentIssuer)
  }

  @Test
  fun `retirement and sick periods are passed together for precedence calculation`() {
    val fixedClock = Clock.fixed(Instant.parse("2026-01-21T12:00:00Z"), ZoneId.of("Europe/London"))
    val service = PaymentService(payStatusPeriodRepository, paymentRepository, payRateRepository, specialPaymentsService, paymentIssuer, fixedClock, 1)
    val date = yesterday(fixedClock)
    val retired = payStatusPeriod(prisonerNumber = "A1111AA", type = PayStatusType.RETIRED, startDate = date, endDate = null)
    val sick = payStatusPeriod(prisonerNumber = "A1111AA", type = PayStatusType.LONG_TERM_SICK, startDate = date, endDate = null)
    val rate = payRate(type = PayStatusType.RETIRED, startDate = date, rate = 65)
    val due = payment(prisonerNumber = "A1111AA", eventDate = date, paymentAmount = 65)
    whenever(payStatusPeriodRepository.findByPrisonCodeAndDate("RSI", date)).thenReturn(listOf(sick, retired))
    whenever(payRateRepository.findActivePayRates("RSI", date)).thenReturn(listOf(rate))
    whenever(specialPaymentsService.calcPayments(date, listOf(sick, retired), mapOf(PayStatusType.RETIRED to rate))).thenReturn(listOf(due))

    service.processPayments("RSI")

    verify(paymentRepository).findPayments("A1111AA", date)
    verify(specialPaymentsService).calcPayments(date, listOf(sick, retired), mapOf(PayStatusType.RETIRED to rate))
    verify(paymentIssuer).issuePayment(due)
  }
}
