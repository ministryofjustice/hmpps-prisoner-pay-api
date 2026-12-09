package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.client.RetirementPrisoner
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PrisonConfiguration
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import java.time.LocalDate
import java.time.LocalDateTime

class RetirementServiceTest {
  private val prisons: PrisonConfigurationRepository = mock()
  private val periods: PayStatusPeriodRepository = mock()
  private val service = RetirementService(prisons, periods)
  private val runAt = LocalDateTime.of(2026, 12, 7, 0, 1)

  @BeforeEach
  fun setup() {
    whenever(prisons.lockConfigurations()).thenReturn(listOf(PrisonConfiguration("RSI", true)))
  }

  @Test
  fun `looks up candidates together and saves only missing distinct prisoners together`() {
    whenever(periods.findPrisonerNumbersOnDate(listOf("A1234BC", "B1234BC"), PayStatusType.RETIRED, runAt.toLocalDate()))
      .thenReturn(setOf("A1234BC"))

    assertThat(service.recordRetirements("RSI", listOf(prisoner("A1234BC"), prisoner("B1234BC"), prisoner("B1234BC")), runAt)).isEqualTo(1)

    verify(periods).findPrisonerNumbersOnDate(listOf("A1234BC", "B1234BC"), PayStatusType.RETIRED, runAt.toLocalDate())
    val saved = argumentCaptor<List<PayStatusPeriod>>()
    verify(periods).saveAllAndFlush(saved.capture())
    assertThat(saved.firstValue.map { it.prisonerNumber }).containsExactly("B1234BC")
  }

  @Test
  fun `does not query or save when no prisoners are returned`() {
    assertThat(service.recordRetirements("RSI", emptyList(), runAt)).isZero()
    verifyNoInteractions(periods)
  }

  @Test
  fun `does not save when all candidates already have covering periods`() {
    whenever(periods.findPrisonerNumbersOnDate(listOf("A1234BC"), PayStatusType.RETIRED, runAt.toLocalDate()))
      .thenReturn(setOf("A1234BC"))
    assertThat(service.recordRetirements("RSI", listOf(prisoner("A1234BC")), runAt)).isZero()
    verify(periods, never()).saveAllAndFlush(any<List<PayStatusPeriod>>())
  }

  @Test
  fun `chunks large candidate lookups rather than querying each prisoner`() {
    val candidates = (0..1000).map { prisoner("A${it.toString().padStart(4, '0')}BC") }
    whenever(periods.findPrisonerNumbersOnDate(any(), eq(PayStatusType.RETIRED), eq(runAt.toLocalDate()))).thenReturn(emptySet())

    assertThat(service.recordRetirements("RSI", candidates, runAt)).isEqualTo(1001)

    val batches = argumentCaptor<Collection<String>>()
    verify(periods, times(2)).findPrisonerNumbersOnDate(batches.capture(), eq(PayStatusType.RETIRED), eq(runAt.toLocalDate()))
    assertThat(batches.allValues.map { it.size }).containsExactly(1000, 1)
    verify(periods).saveAllAndFlush(any<List<PayStatusPeriod>>())
  }

  private fun prisoner(number: String) = RetirementPrisoner(number, LocalDate.of(1960, 1, 1), "RSI")
}
