package uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity

import uk.gov.justice.digital.hmpps.prisonerpayapi.common.PaymentType

// TODO: should we capture a paymentType of Retired with an extra flag when manually creating a pay status period for a retired prisoner?
enum class PayStatusType(val paymentType: PaymentType?) {
  LONG_TERM_SICK(PaymentType.LONG_TERM_SICK),
  SHORT_TERM_SICK(PaymentType.SHORT_TERM_SICK),
  RETIRED(null),
}
