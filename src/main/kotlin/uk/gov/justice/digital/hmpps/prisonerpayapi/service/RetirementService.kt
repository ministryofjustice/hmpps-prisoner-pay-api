package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonerpayapi.SYSTEM_USERNAME
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.RetirementPrisoner
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import java.time.LocalDateTime

@Service
class RetirementService(
  private val prisonConfigurationRepository: PrisonConfigurationRepository,
  private val payStatusPeriodRepository: PayStatusPeriodRepository,
) {
  @Transactional
  fun recordRetirements(prisonId: String, prisoners: List<RetirementPrisoner>, runAt: LocalDateTime): Int {
    // Serialize concurrent job runs across replicas and prisons so their check-and-insert operations
    // cannot create duplicate retirements, including for prisoners who have transferred. This lock
    // does not prevent concurrent manual period creation.
    // TODO: Consider using a more granular lock, e.g. on the prisonId, to allow concurrent processing of different prisons.
    val configurations = prisonConfigurationRepository.lockConfigurations()
    check(configurations.any { it.prisonId == prisonId && it.retirementActive }) { "Prison $prisonId is no longer active for retirement processing" }
    val date = runAt.toLocalDate()
    val candidates = prisoners.distinctBy { it.prisonerNumber }
    if (candidates.isEmpty()) return 0

    val existingPrisonerNumbers = candidates.map { it.prisonerNumber }.chunked(1000).flatMap {
      // TODO: Consider if a prisoner is retired early. What happens when they officially retire?
      //  Should we remove the early retirement period and replace it with a retirement period?
      //  Or should we keep both periods? This is a business decision that needs to be made.
      payStatusPeriodRepository.findPrisonerNumbersOnDate(it, PayStatusType.RETIRED, date)
    }.toSet()
    val periods = candidates.filterNot { it.prisonerNumber in existingPrisonerNumbers }.map { prisoner ->
      PayStatusPeriod(
        prisonerNumber = prisoner.prisonerNumber,
        type = PayStatusType.RETIRED,
        startDate = date,
        createdDateTime = runAt,
        createdBy = SYSTEM_USERNAME,
        prisonCode = prisonId,
      )
    }
    if (periods.isNotEmpty()) {
      payStatusPeriodRepository.saveAllAndFlush(periods)
    }
    return periods.size
  }
}
