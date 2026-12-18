package uk.gov.justice.digital.hmpps.prisonerpayapi.job

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.PrisonerSearchClient
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.RetirementPrisoner
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PrisonConfiguration
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.RetirementService
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@ExtendWith(OutputCaptureExtension::class)
class RetirePrisonersJobHandlerTest {
  private val prisons: PrisonConfigurationRepository = mock()
  private val search: PrisonerSearchClient = mock()
  private val service: RetirementService = mock()
  private val clock = Clock.fixed(Instant.parse("2026-12-07T00:01:00Z"), ZoneId.of("Europe/London"))
  private val handler = RetirePrisonersJobHandler(prisons, search, service, clock)

  @Test
  fun `handles a prison using the supplied job start time`() {
    val runAt = LocalDateTime.of(2026, 4, 6, 12, 0)
    val cutoff = LocalDate.of(1960, 4, 5)
    val candidates = listOf(RetirementPrisoner("A1234BC", cutoff, "RSI"))
    whenever(search.findPrisoners("RSI", cutoff)).thenReturn(candidates)

    handler.handleRetirementForPrison("RSI", runAt)

    verify(search).findPrisoners("RSI", cutoff)
    verify(service).recordRetirements("RSI", candidates, runAt)
    verifyNoInteractions(prisons)
  }

  @Test
  fun `calculates cutoff and records candidates for each active prison`(output: CapturedOutput) {
    val cutoff = LocalDate.of(1960, 8, 5)
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(listOf(PrisonConfiguration("BCI", true), PrisonConfiguration("RSI", true)))
    val candidates = listOf(RetirementPrisoner("A1234BC", cutoff, "RSI"))
    whenever(search.findPrisoners("BCI", cutoff)).thenReturn(emptyList())
    whenever(search.findPrisoners("RSI", cutoff)).thenReturn(candidates)

    handler.execute()

    assertThat(handler.jobType()).isEqualTo(JobType.RETIRE_PRISONERS)
    verify(service).recordRetirements("BCI", emptyList(), LocalDateTime.now(clock))
    verify(service).recordRetirements("RSI", candidates, LocalDateTime.now(clock))
    assertThat(output.out).containsPattern("Retirement job completed in \\d+ ms")
    assertThat(output.out.indexOf("Retirement job completed in")).isGreaterThan(output.out.indexOf("periods for prison RSI"))
  }

  @Test
  fun `does not call search without active prisons`(output: CapturedOutput) {
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(emptyList())
    handler.execute()
    verifyNoInteractions(search, service)
    assertThat(output.out).containsPattern("Retirement job completed in \\d+ ms")
  }

  @Test
  fun `propagates search failures instead of reporting success`(output: CapturedOutput) {
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(listOf(PrisonConfiguration("RSI", true)))
    whenever(search.findPrisoners("RSI", LocalDate.of(1960, 8, 5))).thenThrow(IllegalStateException("Search unavailable"))
    assertThatThrownBy { handler.execute() }.hasMessage("Search unavailable")
    verifyNoInteractions(service)
    assertThat(output.out).containsPattern("Retirement job failed after \\d+ ms")
    assertThat(output.out).doesNotContain("Retirement job completed")
  }

  @ParameterizedTest
  @CsvSource(
    "2026-04-06, 1960-04-05",
    "2026-07-06, 1960-05-06",
    "2044-05-06, 1977-05-05",
  )
  fun `searches using the transition cutoff`(runDate: LocalDate, expectedDob: LocalDate) {
    val runClock = Clock.fixed(runDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant(), ZoneId.of("Europe/London"))
    val job = RetirePrisonersJobHandler(prisons, search, service, runClock)
    whenever(prisons.findByRetirementActiveTrueOrderByPrisonId()).thenReturn(listOf(PrisonConfiguration("RSI", true)))
    whenever(search.findPrisoners("RSI", expectedDob)).thenReturn(emptyList())

    job.execute()

    verify(search).findPrisoners("RSI", expectedDob)
  }
}
