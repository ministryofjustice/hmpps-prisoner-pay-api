package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Value
import uk.gov.justice.digital.hmpps.prisonerpayapi.integration.wiremock.PrisonerSearchApiExtension.Companion.prisonerSearch

class SharedPrisonerSearchIntegrationTest : IntegrationTestBase() {
  @Value("\${prisoner-search.url}")
  private lateinit var prisonerSearchUrl: String

  @Test
  fun `prisoner search mock is available to integration tests`() {
    assertThat(prisonerSearch.isRunning).isTrue()
    assertThat(prisonerSearchUrl).isEqualTo(prisonerSearch.baseUrl())
    assertThat(prisonerSearch.allServeEvents).isEmpty()
  }
}
