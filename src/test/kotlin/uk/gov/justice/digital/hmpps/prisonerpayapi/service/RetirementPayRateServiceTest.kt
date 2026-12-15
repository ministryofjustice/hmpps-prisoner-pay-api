package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.UUID1
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.updatePayRateRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayRateRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.PayRateRulesRegistry
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.rules.RetiredPayRateRules
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Optional
import java.util.UUID

class RetirementPayRateServiceTest {
  private val repository: PayRateRepository = mock()
  private val authenticationHolder: HmppsAuthenticationHolder = mock()
  private val rulesRegistry: PayRateRulesRegistry = mock()
  private val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneId.of("Europe/London"))
  private val today = LocalDate.now(clock)
  private val updateService = PayRateUpdateService(authenticationHolder, repository, clock, rulesRegistry)
  private val service = PayRateService(repository, updateService, clock, rulesRegistry)

  @BeforeEach
  fun setup() {
    whenever(rulesRegistry.rulesFor(PayStatusType.RETIRED)).thenReturn(RetiredPayRateRules())
  }

  @Test
  fun `schedules a future retirement rate if none exists`() {
    val current = payRate(type = PayStatusType.RETIRED, startDate = today, rate = 65)
    val request = updatePayRateRequest(startDate = today.plusDays(10), rate = 80)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(current))
    whenever(repository.save(any<PayRate>())).thenReturn(
      payRate(id = UUID.randomUUID(), type = PayStatusType.RETIRED, startDate = request.startDate, rate = request.rate),
    )

    val result = updateService.update(UUID1, request)

    verify(repository).existsByPrisonCodeAndTypeAndStartDateAfter("RSI", PayStatusType.RETIRED, today)
    val captor = argumentCaptor<PayRate>()
    verify(repository).save(captor.capture())
    with(captor.firstValue) {
      assertThat(id).isNull()
      assertThat(prisonCode).isEqualTo("RSI")
      assertThat(type).isEqualTo(PayStatusType.RETIRED)
      assertThat(startDate).isEqualTo(request.startDate)
      assertThat(rate).isEqualTo(80)
    }
    assertThat(result.id).isNotEqualTo(UUID1)
  }

  @Test
  fun `rejects another future retirement rate without saving`() {
    val current = payRate(type = PayStatusType.RETIRED, startDate = today)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(current))
    whenever(repository.existsByPrisonCodeAndTypeAndStartDateAfter("RSI", PayStatusType.RETIRED, today)).thenReturn(true)

    assertThatThrownBy { updateService.update(UUID1, updatePayRateRequest(startDate = today.plusDays(10), rate = 80)) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("A future pay rate already exists")
    verify(repository, never()).save(any<PayRate>())
  }

  @Test
  fun `rejects an update to a future retirement rate without saving`() {
    val future = payRate(type = PayStatusType.RETIRED, startDate = today.plusDays(1))
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(future))

    assertThatThrownBy { updateService.update(UUID1, updatePayRateRequest(startDate = today.plusDays(2), rate = 80)) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Future pay rate must be cancelled before updating")
    verify(repository, never()).save(any<PayRate>())
  }

  @Test
  fun `deletes a future retirement rate`() {
    val future = payRate(type = PayStatusType.RETIRED, startDate = today.plusDays(1))
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(future))

    service.delete(UUID1)

    verify(repository).delete(future)
  }

  @ParameterizedTest
  @ValueSource(longs = [-1, 0])
  fun `does not delete a current or past retirement rate`(offset: Long) {
    val current = payRate(type = PayStatusType.RETIRED, startDate = today.plusDays(offset))
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(current))

    assertThatThrownBy { service.delete(UUID1) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Cannot delete a pay rate with a start date in the past or today")
    verify(repository, never()).delete(any())
  }
}
