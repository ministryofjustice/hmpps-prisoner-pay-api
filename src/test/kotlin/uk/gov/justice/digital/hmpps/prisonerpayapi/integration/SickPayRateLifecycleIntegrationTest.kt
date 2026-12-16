package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayRateRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.response.PayRateDto
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayRateRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

class SickPayRateLifecycleIntegrationTest : IntegrationTestBase() {
  @Autowired
  private lateinit var payRateRepository: PayRateRepository
  private val today = LocalDate.of(2027, 1, 1)

  @BeforeEach
  fun prepare() {
    whenever(clock.instant()).thenReturn(Instant.parse("2027-01-01T12:00:00Z"))
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `only one future sick rate can be scheduled, cancelled and replaced`(type: PayStatusType) {
    val current = seed(type, today)
    val future = update(current, today.plusDays(10), 80).success<PayRateDto>()
    assertThat(future.id).isNotEqualTo(current)
    assertThat(future.prisonCode).isEqualTo("RSI")
    assertThat(future.type).isEqualTo(type)
    assertThat(future.startDate).isEqualTo(today.plusDays(10))
    assertThat(future.rate).isEqualTo(80)

    assertThat(update(current, today.plusDays(20), 90).badRequest().developerMessage)
      .isEqualTo("A future pay rate already exists")
    assertThat(update(future.id, today.plusDays(20), 90).badRequest().developerMessage)
      .isEqualTo("Future pay rate must be cancelled before updating")
    assertThat(payRateRepository.findById(future.id).orElseThrow().rate).isEqualTo(80)
    assertThat(payRateRepository.count()).isEqualTo(2)

    delete(future.id).expectStatus().isOk
    assertThat(payRateRepository.findById(future.id)).isEmpty()
    assertThat(payRateRepository.findActivePayRates("RSI", today.plusDays(10)).single { it.type == type }.id).isEqualTo(current)

    val replacement = update(current, today.plusDays(20), 90).success<PayRateDto>()
    assertThat(replacement.id).isNotEqualTo(current).isNotEqualTo(future.id)
    assertThat(replacement.type).isEqualTo(type)
    assertThat(replacement.startDate).isEqualTo(today.plusDays(20))
    assertThat(replacement.rate).isEqualTo(90)
    assertThat(payRateRepository.count()).isEqualTo(2)
    assertThat(payRateRepository.findActivePayRates("RSI", today.plusDays(20)).single { it.type == type }.id).isEqualTo(replacement.id)
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `cannot delete a sick rate starting today or earlier`(type: PayStatusType) {
    val past = seed(type, today.minusDays(1))
    val current = seed(type, today)
    listOf(past, current).forEach { id ->
      assertThat(delete(id).badRequest().developerMessage)
        .isEqualTo("Cannot delete a pay rate with a start date in the past or today")
      assertThat(payRateRepository.findById(id)).isPresent
    }
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK"])
  fun `future rates for another prison or type do not prevent scheduling`(type: PayStatusType) {
    val current = seed(type, today)
    seed(type, today.plusDays(5), "BCI")
    val otherType = if (type == PayStatusType.LONG_TERM_SICK) PayStatusType.SHORT_TERM_SICK else PayStatusType.LONG_TERM_SICK
    seed(otherType, today.plusDays(5))

    val future = update(current, today.plusDays(10), 80).success<PayRateDto>()
    assertThat(future.type).isEqualTo(type)
    assertThat(future.prisonCode).isEqualTo("RSI")
    assertThat(payRateRepository.count()).isEqualTo(4)
  }

  private fun seed(type: PayStatusType, date: LocalDate, prisonCode: String = "RSI"): UUID = requireNotNull(
    payRateRepository.saveAndFlush(
      PayRate(prisonCode = prisonCode, type = type, startDate = date, rate = 65, createdDateTime = LocalDateTime.now(clock), createdBy = "SYSTEM"),
    ).id,
  )

  private fun update(id: UUID, date: LocalDate, rate: Int) = webTestClient.put()
    .uri("/pay-rates/$id")
    .bodyValue(UpdatePayRateRequest(date, rate))
    .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI")))
    .exchange()

  private fun delete(id: UUID) = webTestClient.delete()
    .uri("/pay-rates/$id")
    .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI")))
    .exchange()
}
