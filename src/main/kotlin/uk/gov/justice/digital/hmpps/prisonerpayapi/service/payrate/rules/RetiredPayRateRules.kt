package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.rules

import org.springframework.stereotype.Component
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayRateRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.PayRateRules
import java.time.LocalDate

@Component
class RetiredPayRateRules : PayRateRules {
  override fun payType() = PayStatusType.RETIRED

  override fun validateUpdateRequest(existing: PayRate, request: UpdatePayRateRequest, today: LocalDate): Unit = reject()
  override fun validateDeleteRequest(existing: PayRate, today: LocalDate): Unit = reject()

  private fun reject(): Nothing = throw IllegalArgumentException("RETIRED status does not support pay rates")
}
