package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment

import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.common.TimeSlot
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payment
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PaymentRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.SpecialPaymentDayRepository
import java.time.LocalDate

class PaymentIssuerTest {
  private val repository: PaymentRepository = mock()
  private val specialPaymentDayRepository: SpecialPaymentDayRepository = mock()
  private val calculator: SpecialPaymentsService = mock()
  private val issuer = PaymentIssuer(repository, specialPaymentDayRepository, calculator)
  private val date = LocalDate.of(2026, 1, 20)
  private val am = payment(eventDate = date, eventPeriod = TimeSlot.AM)
  private val pm = payment(id = null, eventDate = date, eventPeriod = TimeSlot.PM)

  @Test
  fun `issues both payments when the day is claimed`() {
    whenever(calculator.calcPayments(date, emptyList(), emptyMap())).thenReturn(listOf(am, pm))
    whenever(specialPaymentDayRepository.claim("A1111AA", date)).thenReturn(1)

    issuer.issueSpecialPayments("A1111AA", date, emptyList(), emptyMap())

    verify(repository).save(am)
    verify(repository).save(pm)
  }

  @Test
  fun `skips payments when the day is already claimed`() {
    whenever(calculator.calcPayments(date, emptyList(), emptyMap())).thenReturn(listOf(am, pm))
    whenever(specialPaymentDayRepository.claim("A1111AA", date)).thenReturn(0)

    issuer.issueSpecialPayments("A1111AA", date, emptyList(), emptyMap())

    verify(repository, never()).save(any())
  }

  @Test
  fun `does not claim the day when there are no payments`() {
    whenever(calculator.calcPayments(date, emptyList(), emptyMap())).thenReturn(emptyList())

    issuer.issueSpecialPayments("A1111AA", date, emptyList(), emptyMap())

    verify(specialPaymentDayRepository, never()).claim(any(), any())
    verify(repository, never()).save(any())
  }
}
