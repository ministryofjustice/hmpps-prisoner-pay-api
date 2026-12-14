package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.Payment
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

@Component
class SpecialPaymentsService(
  private val clock: Clock,
) {
  companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
  }

  fun calcPayments(eventDate: LocalDate, payStatusPeriods: List<PayStatusPeriod>, payRates: Map<PayStatusType, PayRate>): List<Payment> {
    if (payStatusPeriods.isEmpty()) return emptyList()

    val payablePeriods = payStatusPeriods.filter { it.isPayableOn(eventDate) }
    val missingRatePeriod = payablePeriods.firstOrNull { it.type !in payRates }
    if (missingRatePeriod != null) {
      log.warn("No pay rate found for prisoner ${missingRatePeriod.prisonerNumber} and pay status type ${missingRatePeriod.type}; cannot determine the highest payment")
      return emptyList()
    }

    val (payStatusPeriod, payRate) = payablePeriods
      .map { it to payRates.getValue(it.type) }
      .maxWithOrNull(
        compareBy<Pair<PayStatusPeriod, PayRate>> { (period, rate) -> rate.rate.toLong() * period.applicablePaymentSlots().size }
          .thenBy { (period, _) -> period.type == PayStatusType.RETIRED },
      ) ?: return emptyList()
    val paymentType = requireNotNull(payStatusPeriod.type.paymentType)

    return payStatusPeriod
      .applicablePaymentSlots()
      .map { timeSlot ->
        Payment(
          prisonCode = payStatusPeriod.prisonCode,
          prisonerNumber = payStatusPeriod.prisonerNumber,
          eventDate = eventDate,
          timeSlot = timeSlot,
          paymentType = paymentType,
          paymentDateTime = LocalDateTime.now(clock),
          paymentAmount = payRate.rate,
        )
      }
  }
}
