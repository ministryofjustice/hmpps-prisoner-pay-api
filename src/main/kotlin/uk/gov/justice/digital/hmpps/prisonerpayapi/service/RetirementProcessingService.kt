package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.PrisonerSearchClient
import uk.gov.justice.digital.hmpps.prisonerpayapi.util.latestRetiredDob
import java.time.LocalDateTime

@Service
class RetirementProcessingService(
  private val prisonerSearchClient: PrisonerSearchClient,
  private val retirementService: RetirementService,
) {
  fun processPrison(prisonCode: String, runAt: LocalDateTime): Int {
    val cutoff = latestRetiredDob(runAt.toLocalDate())
    val prisoners = prisonerSearchClient.findPrisoners(prisonCode, cutoff)
    return retirementService.recordRetirements(prisonCode, prisoners, runAt)
  }
}
