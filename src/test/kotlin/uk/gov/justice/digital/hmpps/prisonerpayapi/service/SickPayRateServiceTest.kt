package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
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
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.rules.LongTermSickPayRateRules
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.rules.ShortTermSickPayRateRules
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Optional
import java.util.UUID

class SickPayRateServiceTest {
  private val repository: PayRateRepository = mock()
  private val authenticationHolder: HmppsAuthenticationHolder = mock()
  private val rulesRegistry: PayRateRulesRegistry = mock()
  private val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneId.of("Europe/London"))
  private val today = LocalDate.now(clock)
  private val updateService = PayRateUpdateService(authenticationHolder, repository, clock, rulesRegistry)
  private val service = PayRateService(repository, updateService, clock, rulesRegistry)

  private fun registerRules(type: PayStatusType) {
    val rules = when (type) {
      PayStatusType.LONG_TERM_SICK -> LongTermSickPayRateRules()
      PayStatusType.SHORT_TERM_SICK -> ShortTermSickPayRateRules()
      PayStatusType.RETIRED -> error("Only sick pay types are supported by this test")
    }
    whenever(rulesRegistry.rulesFor(type)).thenReturn(rules)
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `schedules a future sick pay rate if none exists`(type: PayStatusType) {
    registerRules(type)
    val current = payRate(type = type, startDate = today, rate = 65)
    val request = updatePayRateRequest(startDate = today.plusDays(10), rate = 80)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(current))
    whenever(repository.save(any<PayRate>())).thenReturn(
      payRate(id = UUID.randomUUID(), type = type, startDate = request.startDate, rate = request.rate),
    )

    val result = updateService.update(UUID1, request)

    verify(repository).existsByPrisonCodeAndTypeAndStartDateAfter("RSI", type, today)
    val captor = argumentCaptor<PayRate>()
    verify(repository).save(captor.capture())
    with(captor.firstValue) {
      assertThat(id).isNull()
      assertThat(prisonCode).isEqualTo("RSI")
      assertThat(this.type).isEqualTo(type)
      assertThat(startDate).isEqualTo(request.startDate)
      assertThat(rate).isEqualTo(80)
    }
    assertThat(result.id).isNotEqualTo(UUID1)
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `rejects another future sick pay rate without saving`(type: PayStatusType) {
    registerRules(type)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(payRate(type = type, startDate = today)))
    whenever(repository.existsByPrisonCodeAndTypeAndStartDateAfter("RSI", type, today)).thenReturn(true)

    assertThatThrownBy { updateService.update(UUID1, updatePayRateRequest(startDate = today.plusDays(10), rate = 80)) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("A future pay rate already exists")
    verify(repository, never()).save(any<PayRate>())
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `rejects an update to a future sick pay rate without saving`(type: PayStatusType) {
    registerRules(type)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(payRate(type = type, startDate = today.plusDays(1))))

    assertThatThrownBy { updateService.update(UUID1, updatePayRateRequest(startDate = today.plusDays(2), rate = 80)) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Future pay rate must be cancelled before updating")
    verify(repository, never()).save(any<PayRate>())
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `deletes a future sick pay rate`(type: PayStatusType) {
    registerRules(type)
    val future = payRate(type = type, startDate = today.plusDays(1))
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(future))

    service.delete(UUID1)

    verify(repository).delete(future)
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `does not delete a current or past sick pay rate`(type: PayStatusType) {
    registerRules(type)
    listOf(-1L, 0L).forEach { offset ->
      whenever(repository.findById(UUID1)).thenReturn(Optional.of(payRate(type = type, startDate = today.plusDays(offset))))
      assertThatThrownBy { service.delete(UUID1) }
        .isInstanceOf(IllegalArgumentException::class.java)
        .hasMessage("Cannot delete a pay rate with a start date in the past or today")
    }
    verify(repository, never()).delete(any())
  }
}
