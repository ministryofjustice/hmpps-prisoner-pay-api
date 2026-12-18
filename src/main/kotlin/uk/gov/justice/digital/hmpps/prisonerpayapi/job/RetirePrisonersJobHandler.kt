package uk.gov.justice.digital.hmpps.prisonerpayapi.job

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.PrisonerSearchClient
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.RetirementService
import uk.gov.justice.digital.hmpps.prisonerpayapi.util.latestRetiredDob
import java.time.Clock
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

@Service
class RetirePrisonersJobHandler(
  private val prisonConfigurationRepository: PrisonConfigurationRepository,
  private val prisonerSearchClient: PrisonerSearchClient,
  private val retirementService: RetirementService,
  private val clock: Clock,
) : JobHandler {
  override fun jobType() = JobType.RETIRE_PRISONERS

  override fun execute() {
    val startTime = System.nanoTime()
    var completed = false
    try {
      val runAt = LocalDateTime.now(clock)
      val toDateOfBirth = latestRetiredDob(runAt.toLocalDate())
      val prisons = prisonConfigurationRepository.findByRetirementActiveTrueOrderByPrisonId()
      log.info("Retirement job processing {} active prisons with toDob {}", prisons.size, toDateOfBirth)
      prisons.forEach { prison ->
        handleRetirementForPrison(prison.prisonId, runAt)
      }
      completed = true
    } finally {
      val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime)
      if (completed) {
        log.info("Retirement job completed in {} ms", elapsedMillis)
      } else {
        log.warn("Retirement job failed after {} ms", elapsedMillis)
      }
    }
  }

  fun handleRetirementForPrison(prisonId: String, runAt: LocalDateTime) {
    val toDateOfBirth = latestRetiredDob(runAt.toLocalDate())
    val prisoners = prisonerSearchClient.findPrisoners(prisonId, toDateOfBirth)
    val inserted = retirementService.recordRetirements(prisonId, prisoners, runAt)
    log.info("Retirement job inserted {} periods for prison {}", inserted, prisonId)
  }

  companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
  }
}
