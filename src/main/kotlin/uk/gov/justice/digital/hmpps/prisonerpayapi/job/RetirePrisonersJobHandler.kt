package uk.gov.justice.digital.hmpps.prisonerpayapi.job

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.PrisonerSearchClient
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.RetirementService
import uk.gov.justice.digital.hmpps.prisonerpayapi.util.latestRetiredDob
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

@Service
class RetirePrisonersJobHandler(
  private val prisonConfigurationRepository: PrisonConfigurationRepository,
  private val prisonerSearchClient: PrisonerSearchClient,
  private val retirementService: RetirementService,
  private val clock: Clock,
  private val jobsSqsService: JobsSqsService,
) : JobHandler {
  override fun jobType() = JobType.RETIRE_PRISONERS

  override fun execute() {
    val startTime = System.nanoTime()
    var completed = false
    try {
      val runAt = LocalDateTime.now(clock)
      val prisons = prisonConfigurationRepository.findByRetirementActiveTrueOrderByPrisonId()
      val batchId = UUID.randomUUID()
      log.info("Retirement job publishing events for {} active prisons in batch {}", prisons.size, batchId)
      var eventsToSend = prisons.map { prison ->
        prison.prisonId to JobEventMessage(
          jobBatchId = batchId,
          jobStartDateTime = runAt,
          eventType = JobType.RETIRE_PRISONERS,
          messageAttributes = PrisonCodeJobEvent(prison.prisonId),
        )
      }
      repeat(MAX_SEND_ATTEMPTS) { attempt ->
        if (eventsToSend.isEmpty()) return@repeat
        eventsToSend = eventsToSend.filterNot { (_, event) -> trySendEvent(event) }
        if (eventsToSend.isNotEmpty() && attempt < MAX_SEND_ATTEMPTS - 1) {
          log.warn("Retirement events not accepted for prisons {}, retrying", eventsToSend.map { (prisonId, _) -> prisonId })
        }
      }
      if (eventsToSend.isNotEmpty()) {
        throw PublishEventException("Failed to send retirement events for prisons ${eventsToSend.map { (prisonId, _) -> prisonId }} (batch $batchId)")
      }
      completed = true
    } finally {
      val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime)
      if (completed) {
        log.info("Retirement job publishing completed in {} ms", elapsedMillis)
      } else {
        log.warn("Retirement job publishing failed after {} ms", elapsedMillis)
      }
    }
  }

  private fun trySendEvent(event: JobEventMessage) = try {
    jobsSqsService.sendJobEvent(event)
    true
  } catch (e: PublishEventException) {
    false
  }

  fun handleRetirementForPrison(prisonId: String, runAt: LocalDateTime) {
    try {
      val toDateOfBirth = latestRetiredDob(runAt.toLocalDate())
      val prisoners = prisonerSearchClient.findPrisoners(prisonId, toDateOfBirth)
      val inserted = retirementService.recordRetirements(prisonId, prisoners, runAt)
      log.info("Retirement job inserted {} periods for prison {}", inserted, prisonId)
    } catch (e: Exception) {
      log.error("Retirement processing failed for prison {} (job started {})", prisonId, runAt, e)
      throw e
    }
  }

  companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
    private const val MAX_SEND_ATTEMPTS = 3
  }
}
