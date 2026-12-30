package uk.gov.justice.digital.hmpps.prisonerpayapi.integration.job

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import software.amazon.awssdk.services.sqs.model.SetQueueAttributesRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.SYSTEM_USERNAME
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.clearQueues
import uk.gov.justice.digital.hmpps.prisonerpayapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerpayapi.integration.wiremock.PrisonerSearchApiExtension.Companion.prisonerSearch
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PrisonConfiguration
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.RetirementProcessingService
import uk.gov.justice.hmpps.sqs.HmppsQueue
import uk.gov.justice.hmpps.sqs.countAllMessagesOnQueue
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class RetirePrisonersIntegrationTest : IntegrationTestBase() {
  @Autowired
  lateinit var prisons: PrisonConfigurationRepository

  @Autowired
  lateinit var periods: PayStatusPeriodRepository

  @Autowired
  lateinit var processing: RetirementProcessingService

  private val jobsQueue by lazy { hmppsQueueService.findByQueueId("prisonerpayjobs") as HmppsQueue }

  @BeforeEach
  fun prepare() {
    clearQueues(jobsQueue.sqsClient, jobsQueue)
    whenever(clock.instant()).thenReturn(Instant.parse("2026-12-07T00:01:00Z"))
    prisons.saveAll(listOf(PrisonConfiguration("RSI", true), PrisonConfiguration("BCI", false)))
  }

  @Test
  fun `fetches all pages with bearer token and inserts retirement only once`() {
    stubPage(0, """{"prisonerNumber":"A1234BC","dateOfBirth":"1960-08-05","prisonId":"RSI"}""", false)
    stubPage(1, """{"prisonerNumber":"B1234BC","dateOfBirth":"1950-01-01","prisonId":"RSI"}""", true)

    runJob().expectStatus().isOk
    runJob().expectStatus().isOk

    await untilAsserted {
      assertThat(periods.findAll()).hasSize(2).allSatisfy {
        assertThat(it.type).isEqualTo(PayStatusType.RETIRED)
        assertThat(it.startDate).isEqualTo(LocalDate.of(2026, 12, 7))
        assertThat(it.endDate).isNull()
        assertThat(it.createdBy).isEqualTo(SYSTEM_USERNAME)
        assertThat(it.createdDateTime).isEqualTo(LocalDateTime.of(2026, 12, 7, 0, 1))
        assertThat(it.prisonCode).isEqualTo("RSI")
      }
      assertThat(jobsQueue.sqsClient.countAllMessagesOnQueue(jobsQueue.queueUrl).get()).isZero()
      prisonerSearch.verify(
        2,
        getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners"))
          .withQueryParam("page", equalTo("1"))
          .withQueryParam("toDob", equalTo("1960-08-05"))
          .withQueryParam("responseFields", equalTo("prisonerNumber,dateOfBirth,prisonId"))
          .withHeader("Authorization", equalTo("Bearer ABCDE")),
      )
    }
    prisonerSearch.verify(0, getRequestedFor(urlPathEqualTo("/prison/BCI/prisoners")))
  }

  @Test
  fun `skips covering retirement in another prison but allows ended or future retirement and sick periods`() {
    val today = LocalDate.of(2026, 12, 7)
    fun existing(number: String, type: PayStatusType, start: LocalDate, end: LocalDate? = null, prison: String = "RSI") = PayStatusPeriod(
      prisonerNumber = number,
      type = type,
      startDate = start,
      endDate = end,
      createdBy = "USER",
      createdDateTime = LocalDateTime.now(clock),
      prisonCode = prison,
    )
    periods.saveAll(
      listOf(
        existing("A1234BC", PayStatusType.RETIRED, today.minusDays(1), today, "BCI"),
        existing("B1234BC", PayStatusType.RETIRED, today.minusDays(2), today.minusDays(1)),
        existing("C1234BC", PayStatusType.RETIRED, today.plusDays(1)),
        existing("D1234BC", PayStatusType.LONG_TERM_SICK, today),
      ),
    )
    stubPage(
      0,
      listOf("A1234BC", "B1234BC", "C1234BC", "D1234BC").joinToString(",") {
        """{"prisonerNumber":"$it","dateOfBirth":"1960-08-05","prisonId":"RSI"}"""
      },
      true,
    )
    runJob().expectStatus().isOk
    await untilAsserted {
      assertThat(periods.findAll()).hasSize(7)
      assertThat(periods.findAll().filter { it.type == PayStatusType.RETIRED && it.startDate == today }).hasSize(3)
      assertThat(jobsQueue.sqsClient.countAllMessagesOnQueue(jobsQueue.queueUrl).get()).isZero()
    }
  }

  @Test
  fun `keeps early retirement until it expires then records open ended retirement`() {
    val endDate = LocalDate.of(2027, 1, 1)
    val earlyRetirement = periods.save(
      PayStatusPeriod(
        prisonerNumber = "A1234BC",
        type = PayStatusType.RETIRED,
        startDate = LocalDate.of(2026, 1, 1),
        endDate = endDate,
        createdBy = "USER",
        createdDateTime = LocalDateTime.of(2026, 1, 1, 0, 1),
        prisonCode = "RSI",
      ),
    )
    stubPage(0, """{"prisonerNumber":"A1234BC","dateOfBirth":"1960-01-01","prisonId":"RSI"}""", true)

    listOf("2026-06-01T00:01:00Z", "2027-01-01T00:01:00Z").forEach { runAt ->
      whenever(clock.instant()).thenReturn(Instant.parse(runAt))
      runJob().expectStatus().isOk
      assertThat(periods.findAll()).hasSize(1)
    }

    whenever(clock.instant()).thenReturn(Instant.parse("2027-01-02T00:01:00Z"))
    runJob().expectStatus().isOk
    runJob().expectStatus().isOk

    await untilAsserted {
      assertThat(periods.findAll()).hasSize(2)
      assertThat(periods.findById(earlyRetirement.id!!).orElseThrow().endDate).isEqualTo(endDate)
      val retirement = periods.findAll().single { it.id != earlyRetirement.id }
      assertThat(retirement.type).isEqualTo(PayStatusType.RETIRED)
      assertThat(retirement.startDate).isEqualTo(endDate.plusDays(1))
      assertThat(retirement.endDate).isNull()
      assertThat(retirement.createdBy).isEqualTo(SYSTEM_USERNAME)
      assertThat(jobsQueue.sqsClient.countAllMessagesOnQueue(jobsQueue.queueUrl).get()).isZero()
    }
  }

  @Test
  fun `fails explicitly when search fails without inserting periods`() {
    prisonerSearch.stubFor(get(urlPathEqualTo("/prison/RSI/prisoners")).willReturn(aResponse().withStatus(503)))
    assertThatThrownBy { processing.processPrison("RSI", LocalDateTime.now(clock)) }.isInstanceOf(RuntimeException::class.java)
    assertThat(periods.findAll()).isEmpty()
  }

  @Test
  fun `rejects candidates younger than cutoff instead of retiring them`() {
    stubPage(0, """{"prisonerNumber":"A1234BC","dateOfBirth":"1960-08-06","prisonId":"RSI"}""", true)
    assertThatThrownBy { processing.processPrison("RSI", LocalDateTime.now(clock)) }.hasMessageContaining("invalid retirement candidate")
    assertThat(periods.findAll()).isEmpty()
  }

  @Test
  fun `failed retirement events are retried and sent to the dead letter queue`() {
    val client = jobsQueue.sqsClient
    val url = jobsQueue.queueUrl
    val attributes = client.getQueueAttributes(
      GetQueueAttributesRequest.builder().queueUrl(url).attributeNames(QueueAttributeName.VISIBILITY_TIMEOUT).build(),
    ).get().attributes()
    val originalTimeout = requireNotNull(attributes[QueueAttributeName.VISIBILITY_TIMEOUT])
    client.setQueueAttributes(
      SetQueueAttributesRequest.builder().queueUrl(url).attributes(mapOf(QueueAttributeName.VISIBILITY_TIMEOUT to "1")).build(),
    ).get()
    try {
      stubPage(0, """{"prisonerNumber":"A1234BC","dateOfBirth":"1960-08-06","prisonId":"RSI"}""", true)
      runJob().expectStatus().isOk

      await.atMost(Duration.ofSeconds(45)) untilAsserted {
        assertThat(client.countAllMessagesOnQueue(requireNotNull(jobsQueue.dlqUrl)).get()).isEqualTo(1)
      }
      prisonerSearch.verify(
        com.github.tomakehurst.wiremock.client.WireMock.moreThanOrExactly(2),
        getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners")),
      )
      assertThat(periods.findAll()).isEmpty()
    } finally {
      client.setQueueAttributes(
        SetQueueAttributesRequest.builder().queueUrl(url).attributes(mapOf(QueueAttributeName.VISIBILITY_TIMEOUT to originalTimeout)).build(),
      ).get()
    }
  }

  @Test
  fun `does not call search for inactive prisons or empty configuration`() {
    prisons.deleteAll()
    prisons.save(PrisonConfiguration("RSI", false))
    runJob().expectStatus().isOk
    assertThat(prisonerSearch.allServeEvents).isEmpty()
    prisons.deleteAll()
    runJob().expectStatus().isOk
    assertThat(prisonerSearch.allServeEvents).isEmpty()
  }

  @Test
  fun `simultaneous runs do not create duplicate retirement periods`() {
    stubPage(0, """{"prisonerNumber":"A1234BC","dateOfBirth":"1960-08-05","prisonId":"RSI"}""", true)
    val first = java.util.concurrent.CompletableFuture.runAsync { runJob().expectStatus().isOk }
    val second = java.util.concurrent.CompletableFuture.runAsync { runJob().expectStatus().isOk }
    java.util.concurrent.CompletableFuture.allOf(first, second).get(20, java.util.concurrent.TimeUnit.SECONDS)
    await untilAsserted {
      prisonerSearch.verify(2, getRequestedFor(urlPathEqualTo("/prison/RSI/prisoners")))
      assertThat(periods.findAll()).hasSize(1)
      assertThat(jobsQueue.sqsClient.countAllMessagesOnQueue(jobsQueue.queueUrl).get()).isZero()
    }
  }

  private fun stubPage(page: Int, content: String, last: Boolean) {
    prisonerSearch.stubFor(
      get(urlPathEqualTo("/prison/RSI/prisoners"))
        .withQueryParam("page", equalTo(page.toString()))
        .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody("""{"content":[$content],"last":$last}""")),
    )
  }

  private fun runJob() = webTestClient.post().uri("/job-admin/run/RETIRE_PRISONERS").exchange()
}
