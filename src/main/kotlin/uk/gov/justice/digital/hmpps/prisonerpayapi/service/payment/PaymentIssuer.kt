package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment

import org.hibernate.exception.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.retry.annotation.Backoff
import org.springframework.retry.annotation.Retryable
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PaymentRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.SpecialPaymentDayRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.util.generateReference
import java.time.LocalDate

@Component
class PaymentIssuer(
  private val paymentRepository: PaymentRepository,
  private val specialPaymentDayRepository: SpecialPaymentDayRepository,
  private val specialPaymentsService: SpecialPaymentsService,
) {
  companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  @Retryable(
    retryFor = [ConstraintViolationException::class],
    maxAttempts = 3,
    backoff = Backoff(delay = 2, multiplier = 2.0),
  )
  fun issueSpecialPayments(prisonerNumber: String, eventDate: LocalDate, periods: List<PayStatusPeriod>, rates: Map<PayStatusType, PayRate>) {
    val payments = specialPaymentsService.calcPayments(eventDate, periods, rates)
    if (payments.isEmpty() || specialPaymentDayRepository.claim(prisonerNumber, eventDate) == 0) return

    payments.forEach { payment ->
      payment.reference = generateReference()
      log.info("Issuing payment: $payment")
      paymentRepository.save(payment)
    }
  }
}
