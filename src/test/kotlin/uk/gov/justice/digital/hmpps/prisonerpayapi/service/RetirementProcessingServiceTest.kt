package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.PrisonerSearchClient
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.RetirementPrisoner
import java.time.LocalDate

class RetirementProcessingServiceTest {
  private val search: PrisonerSearchClient = mock()
  private val retirement: RetirementService = mock()
  private val service = RetirementProcessingService(search, retirement)

  @ParameterizedTest
  @CsvSource("2026-04-06, 1960-04-05", "2026-07-06, 1960-05-06", "2044-05-06, 1977-05-05")
  fun `searches and records candidates using the batch date`(runDate: LocalDate, cutoff: LocalDate) {
    val runAt = runDate.atTime(12, 0)
    val candidates = listOf(RetirementPrisoner("A1234BC", cutoff, "RSI"))
    whenever(search.findPrisoners("RSI", cutoff)).thenReturn(candidates)
    whenever(retirement.recordRetirements("RSI", candidates, runAt)).thenReturn(1)

    assertThat(service.processPrison("RSI", runAt)).isEqualTo(1)
    verify(retirement).recordRetirements("RSI", candidates, runAt)
  }

  @Test
  fun `propagates search failures without recording retirements`() {
    val runAt = LocalDate.of(2026, 4, 6).atStartOfDay()
    whenever(search.findPrisoners("RSI", LocalDate.of(1960, 4, 5))).thenThrow(IllegalStateException("Search unavailable"))
    assertThatThrownBy { service.processPrison("RSI", runAt) }.hasMessage("Search unavailable")
    verifyNoInteractions(retirement)
  }
}
