package uk.gov.justice.digital.hmpps.prisonerpayapi.job

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.UUID1
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PrisonConfiguration
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.RetirementProcessingService
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class RetirePrisonersJobHandlerTest {
  private val prisons: PrisonConfigurationRepository = mock()
  private val processing: RetirementProcessingService = mock()
  private val jobsSqsService: JobsSqsService = mock()
  private val clock = Clock.fixed(Instant.parse("2026-12-07T00:01:00Z"), ZoneId.of("Europe/London"))
  private val handler = RetirePrisonersJobHandler(prisons, processing, clock, jobsSqsService)
  private val events = argumentCaptor<JobEventMessage>()

  @Test
  fun `publishes one event for each active prison using a common batch and start time`() {
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(listOf(PrisonConfiguration("BCI", true), PrisonConfiguration("RSI", true)))

    handler.execute()

    assertThat(handler.jobType()).isEqualTo(JobType.RETIRE_PRISONERS)
    verify(jobsSqsService, times(2)).sendJobEvent(events.capture())
    assertThat(events.allValues.map { it.messageAttributes }).containsExactly(PrisonCodeJobEvent("BCI"), PrisonCodeJobEvent("RSI"))
    assertThat(events.allValues.map { it.jobBatchId }.distinct()).hasSize(1)
    assertThat(events.allValues).allSatisfy {
      assertThat(it.jobStartDateTime).isEqualTo(LocalDateTime.now(clock))
      assertThat(it.eventType).isEqualTo(JobType.RETIRE_PRISONERS)
    }
    verifyNoInteractions(processing)
  }

  @Test
  fun `publishes nothing when no prisons are active`() {
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(emptyList())
    handler.execute()
    verifyNoInteractions(jobsSqsService, processing)
  }

  @Test
  fun `retries only unaccepted events with the same batch metadata`() {
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(listOf(PrisonConfiguration("BCI", true), PrisonConfiguration("RSI", true)))
    var failed = false
    whenever(jobsSqsService.sendJobEvent(any())).thenAnswer {
      val event = it.getArgument<JobEventMessage>(0)
      if (event.messageAttributes == PrisonCodeJobEvent("BCI") && !failed) {
        failed = true
        throw PublishEventException("failed")
      }
    }
    handler.execute()
    verify(jobsSqsService, times(3)).sendJobEvent(events.capture())
    assertThat(events.allValues.map { it.messageAttributes }).containsExactly(PrisonCodeJobEvent("BCI"), PrisonCodeJobEvent("RSI"), PrisonCodeJobEvent("BCI"))
    assertThat(events.allValues[2]).isEqualTo(events.allValues[0])
  }

  @Test
  fun `fails after three attempts for an unaccepted event`() {
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(listOf(PrisonConfiguration("RSI", true)))
    whenever(jobsSqsService.sendJobEvent(any())).thenThrow(PublishEventException("failed"))
    assertThatThrownBy { handler.execute() }.isInstanceOf(PublishEventException::class.java).hasMessageContaining("RSI")
    verify(jobsSqsService, times(3)).sendJobEvent(any())
    verifyNoInteractions(processing)
  }

  @Test
  fun `handles an event using its original job start time`() {
    val runAt = LocalDateTime.of(2026, 4, 6, 12, 0)
    handler.handleEvent(UUID1, runAt, "RSI")
    verify(processing).processPrison("RSI", runAt)
    verifyNoInteractions(prisons, jobsSqsService)
  }

  @Test
  fun `propagates processing failures for queue redelivery`() {
    val runAt = LocalDateTime.now(clock)
    whenever(processing.processPrison("RSI", runAt)).thenThrow(IllegalStateException("Search unavailable"))
    assertThatThrownBy { handler.handleEvent(UUID1, runAt, "RSI") }.hasMessage("Search unavailable")
  }
}
