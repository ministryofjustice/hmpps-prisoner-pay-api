package uk.gov.justice.digital.hmpps.prisonerpayapi.client

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.OAuth2AccessToken
import org.springframework.web.reactive.function.client.WebClient
import uk.gov.justice.hmpps.kotlin.auth.authorisedWebClient
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class PrisonerSearchClientTest {
  private val server = WireMockServer(0)
  private val manager: OAuth2AuthorizedClientManager = mock()
  private lateinit var client: PrisonerSearchClient
  private val cutoff = LocalDate.of(1960, 11, 7)

  @BeforeEach
  fun setup() {
    server.start()
    val registration = ClientRegistration.withRegistrationId("prisoner-pay-api")
      .clientId("test").clientSecret("test")
      .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
      .tokenUri("http://localhost/token").build()
    whenever(manager.authorize(any())).thenReturn(
      OAuth2AuthorizedClient(
        registration,
        "test",
        OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", Instant.now(), Instant.now().plusSeconds(300)),
      ),
    )
    val webClient = WebClient.builder().authorisedWebClient(manager, "prisoner-pay-api", server.baseUrl(), Duration.ofSeconds(2))
    client = PrisonerSearchClient(webClient, RetryApiService(), Duration.ofSeconds(5), backoffMillis = 1)
  }

  @AfterEach
  fun stop() {
    server.stop()
  }

  @Test
  fun `returns empty results when search finds no eligible prisoners`() {
    respond("""{"content":[],"last":true}""")
    assertThat(client.findPrisoners("RSI", cutoff)).isEmpty()
  }

  @Test
  fun `fails explicitly when authorization cannot be obtained`() {
    whenever(manager.authorize(any())).thenReturn(null)
    server.stubFor(get(urlPathEqualTo("/prison/RSI/prisoners")).willReturn(aResponse().withStatus(401)))
    assertThatThrownBy { client.findPrisoners("RSI", cutoff) }.isInstanceOf(RuntimeException::class.java)
  }

  @ParameterizedTest
  @ValueSource(ints = [401, 403, 503])
  fun `propagates search HTTP errors`(status: Int) {
    server.stubFor(get(urlPathEqualTo("/prison/RSI/prisoners")).willReturn(aResponse().withStatus(status)))
    assertThatThrownBy { client.findPrisoners("RSI", cutoff) }.isInstanceOf(org.springframework.web.reactive.function.client.WebClientResponseException::class.java)
    server.verify(1, getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners")))
  }

  @Test
  fun `retries bad gateway and sends authenticated JSON requests`() {
    server.stubFor(
      get(urlPathEqualTo("/prison/RSI/prisoners")).inScenario("retry")
        .whenScenarioStateIs(STARTED).willSetStateTo("recovered")
        .willReturn(aResponse().withStatus(502)),
    )
    server.stubFor(
      get(urlPathEqualTo("/prison/RSI/prisoners")).inScenario("retry")
        .whenScenarioStateIs("recovered")
        .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""{"content":[],"last":true}""")),
    )
    assertThat(client.findPrisoners("RSI", cutoff)).isEmpty()
    server.verify(
      2,
      getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners"))
        .withHeader("Authorization", equalTo("Bearer token"))
        .withHeader("Content-Type", equalTo("application/json")),
    )
  }

  @Test
  fun `preserves the original error after exhausting retries`() {
    server.stubFor(get(urlPathEqualTo("/prison/RSI/prisoners")).willReturn(aResponse().withStatus(502)))
    assertThatThrownBy { client.findPrisoners("RSI", cutoff) }
      .isInstanceOf(org.springframework.web.reactive.function.client.WebClientResponseException.BadGateway::class.java)
    server.verify(3, getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners")))
  }

  @ParameterizedTest
  @ValueSource(
    strings = [
      """{"content":[{"prisonerNumber":"A1234BC","dateOfBirth":"1960-11-08","prisonId":"RSI"}],"last":true}""",
      """{"content":[{"prisonerNumber":"A1234BC","dateOfBirth":"1960-11-07","prisonId":"BCI"}],"last":true}""",
      """{"content":[],"last":false}""",
    ],
  )
  fun `rejects invalid candidates or incomplete pages`(body: String) {
    respond(body)
    assertThatThrownBy { client.findPrisoners("RSI", cutoff) }.isInstanceOf(IllegalStateException::class.java)
  }

  @Test
  fun `returns all 1200 prisoners across pages of 1000`() {
    val expected = (1..1200).map {
      RetirementPrisoner("A${it.toString().padStart(4, '0')}BC", cutoff, "RSI")
    }
    expected.chunked(1000).forEachIndexed { page, prisoners ->
      val content = prisoners.joinToString(",") {
        """{"prisonerNumber":"${it.prisonerNumber}","dateOfBirth":"${it.dateOfBirth}","prisonId":"${it.prisonId}"}"""
      }
      server.stubFor(
        get(urlPathEqualTo("/prison/RSI/prisoners"))
          .withQueryParam("page", equalTo(page.toString()))
          .withQueryParam("size", equalTo("1000"))
          .willReturn(
            aResponse().withHeader("Content-Type", "application/json")
              .withBody("""{"content":[$content],"last":${page == 1}}"""),
          ),
      )
    }

    assertThat(client.findPrisoners("RSI", cutoff)).containsExactlyElementsOf(expected)
    server.verify(2, getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners")))
    (0..1).forEach { page ->
      server.verify(
        1,
        getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners"))
          .withQueryParam("page", equalTo(page.toString()))
          .withQueryParam("size", equalTo("1000")),
      )
    }
  }

  @Test
  fun `deduplicates repeated candidates`() {
    val prisoner = """{"prisonerNumber":"A1234BC","dateOfBirth":"1960-11-07","prisonId":"RSI"}"""
    respond("""{"content":[$prisoner,$prisoner],"last":true}""")
    assertThat(client.findPrisoners("RSI", cutoff)).containsExactly(RetirementPrisoner("A1234BC", cutoff, "RSI"))
  }

  private fun respond(body: String) {
    server.stubFor(
      get(urlPathEqualTo("/prison/RSI/prisoners"))
        .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody(body)),
    )
  }
}
