package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.rules

import org.springframework.stereotype.Component
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayRateRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.BasePayRateRules
import java.time.LocalDate

@Component
class RetiredPayRateRules : BasePayRateRules() {
  override fun payType() = PayStatusType.RETIRED

  override fun validateUpdateRequest(existing: PayRate, request: UpdatePayRateRequest, today: LocalDate) {
    super.validateUpdateRequest(existing, request, today)
    require(request.rate >= MINIMUM_DAILY_RATE_PENCE) { "Retirement pay rate must be at least 65 pence per day" }
  }

  companion object {
    private const val MINIMUM_DAILY_RATE_PENCE = 65
  }
}
