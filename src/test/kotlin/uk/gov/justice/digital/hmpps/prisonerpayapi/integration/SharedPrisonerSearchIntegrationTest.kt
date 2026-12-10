package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.integration.wiremock.PrisonerSearchApiExtension.Companion.prisonerSearch

class SharedPrisonerSearchIntegrationTest : IntegrationTestBase() {
  @Autowired
  private lateinit var clientRegistrations: ClientRegistrationRepository

  @Value("\${prisoner-search.url}")
  private lateinit var prisonerSearchUrl: String

  @Test
  fun `prisoner search mock is available to integration tests`() {
    assertThat(prisonerSearch.isRunning).isTrue()
    assertThat(prisonerSearchUrl).isEqualTo(prisonerSearch.baseUrl())
    assertThat(prisonerSearch.allServeEvents).isEmpty()
  }

  @Test
  fun `oauth registration uses test client credentials`() {
    val registration = requireNotNull(clientRegistrations.findByRegistrationId("prisoner-pay-api"))
    assertThat(registration.clientId).isEqualTo("retirement-test")
    assertThat(registration.clientSecret).isEqualTo("test-secret")
  }
}
