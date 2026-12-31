package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment

import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayRateRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PaymentServiceTest {
  private val periods: PayStatusPeriodRepository = mock()
  private val rates: PayRateRepository = mock()
  private val issuer: PaymentIssuer = mock()
  private val clock = Clock.fixed(Instant.parse("2026-01-21T12:00:00Z"), ZoneId.of("Europe/London"))
  private val service = PaymentService(periods, rates, issuer, clock, 7)

  @Test
  fun `passes payable periods and rates to issuer for each prisoner and weekday`() {
    val today = LocalDate.now(clock)
    val retired = payStatusPeriod(prisonerNumber = "A1111AA", type = PayStatusType.RETIRED, startDate = today.minusDays(30), endDate = null)
    val sick = payStatusPeriod(prisonerNumber = "A1111AA", type = PayStatusType.LONG_TERM_SICK, startDate = today.minusDays(30), endDate = null)
    val rate = payRate(type = PayStatusType.RETIRED, startDate = today.minusDays(30), rate = 65)
    (1L..7L).forEach { day ->
      whenever(periods.findByPrisonCodeAndDate("RSI", today.minusDays(day))).thenReturn(listOf(retired, sick))
      whenever(rates.findActivePayRates("RSI", today.minusDays(day))).thenReturn(listOf(rate))
    }

    service.processPayments("RSI")

    (1L..7L).filter { today.minusDays(it).dayOfWeek.value <= 5 }.forEach { day ->
      verify(issuer).issueSpecialPayments("A1111AA", today.minusDays(day), listOf(retired, sick), mapOf(PayStatusType.RETIRED to rate))
    }
    verify(issuer, times(5)).issueSpecialPayments(org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.any())
  }
}
