package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayRateRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.response.PayRateDto
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayRateRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

class RetirementPayRateIntegrationTest : IntegrationTestBase() {
  @Autowired
  private lateinit var rates: PayRateRepository

  private val today = LocalDate.of(2027, 1, 1)
  private lateinit var rateId: UUID

  @BeforeEach
  fun prepare() {
    whenever(clock.instant()).thenReturn(Instant.parse("2027-01-01T12:00:00Z"))
    rateId = requireNotNull(
      rates.saveAndFlush(
        PayRate(prisonCode = "RSI", type = PayStatusType.RETIRED, startDate = today, rate = 65, createdDateTime = LocalDateTime.now(clock), createdBy = "SYSTEM"),
      ).id,
    )
  }

  @Test
  fun `updates today's rate at the policy minimum`() {
    val result = update(UpdatePayRateRequest(today, 65)).success<PayRateDto>()
    assertThat(result.id).isEqualTo(rateId)
    assertThat(result.type).isEqualTo(PayStatusType.RETIRED)
    assertThat(result.rate).isEqualTo(65)
  }

  @ParameterizedTest
  @ValueSource(ints = [-1, 0, 64])
  fun `rejects rates below the minimum`(rate: Int) {
    assertThat(update(UpdatePayRateRequest(today, rate)).badRequest().developerMessage)
      .isEqualTo("Retirement pay rate must be at least 65 pence per day")
    assertThat(rates.findById(rateId).orElseThrow().rate).isEqualTo(65)
  }

  @Test
  fun `rejects past effective date`() {
    assertThat(update(UpdatePayRateRequest(today.minusDays(1), 65)).badRequest().developerMessage)
      .isEqualTo("Pay rate start date must not be in the past")
  }

  @Test
  fun `schedules one future rate and activates it on the effective date`() {
    val futureDate = today.plusDays(10)
    val scheduled = update(UpdatePayRateRequest(futureDate, 99)).success<PayRateDto>()
    assertThat(update(UpdatePayRateRequest(futureDate.plusDays(1), 100)).badRequest().developerMessage)
      .isEqualTo("A future pay rate already exists")
    assertThat(rates.findActivePayRates("RSI", today).single { it.type == PayStatusType.RETIRED }.rate).isEqualTo(65)
    assertThat(rates.findActivePayRates("RSI", futureDate.minusDays(1)).single { it.type == PayStatusType.RETIRED }.rate).isEqualTo(65)
    assertThat(rates.findActivePayRates("RSI", futureDate).single { it.type == PayStatusType.RETIRED }.id).isEqualTo(scheduled.id)
    assertThat(rates.findActivePayRates("RSI", futureDate).single { it.type == PayStatusType.RETIRED }.rate).isEqualTo(99)
  }

  @Test
  fun `cancels a future rate and retains the current rate`() {
    val future = update(UpdatePayRateRequest(today.plusDays(10), 80)).success<PayRateDto>()
    webTestClient.delete().uri("/pay-rates/${future.id}")
      .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI")))
      .exchange().expectStatus().isOk
    assertThat(rates.findById(future.id)).isEmpty()
    assertThat(rates.findActivePayRates("RSI", today.plusDays(10)).single { it.type == PayStatusType.RETIRED }.rate).isEqualTo(65)
  }

  @ParameterizedTest
  @ValueSource(strings = ["65.5", "65.01", "null", "\"65\"", "true", "2147483648"])
  fun `rejects non integer pence values`(rate: String) {
    webTestClient.put().uri("/pay-rates/$rateId")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue("""{"startDate":"2027-01-01","rate":$rate}""")
      .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI")))
      .exchange().expectStatus().isBadRequest
    assertThat(rates.findById(rateId).orElseThrow().rate).isEqualTo(65)
  }

  @ParameterizedTest
  @ValueSource(strings = ["""{ "startDate": "2027-01-01" }""", """{ "rate": 65 }"""])
  fun `rejects missing rate or effective date`(body: String) {
    webTestClient.put().uri("/pay-rates/$rateId")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(body)
      .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI")))
      .exchange().expectStatus().isBadRequest
    assertThat(rates.findById(rateId).orElseThrow().rate).isEqualTo(65)
  }

  private fun update(request: UpdatePayRateRequest) = webTestClient.put()
    .uri("/pay-rates/$rateId")
    .bodyValue(request)
    .headers(setAuthorisation(roles = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI")))
    .exchange()
}
