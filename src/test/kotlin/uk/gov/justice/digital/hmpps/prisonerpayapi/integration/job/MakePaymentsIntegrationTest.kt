package uk.gov.justice.digital.hmpps.prisonerpayapi.integration.job

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.groups.Tuple
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.context.jdbc.Sql
import uk.gov.justice.digital.hmpps.prisonerpayapi.common.PaymentType
import uk.gov.justice.digital.hmpps.prisonerpayapi.common.TimeSlot
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.clearQueues
import uk.gov.justice.digital.hmpps.prisonerpayapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerpayapi.job.JobType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PaymentRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment.PaymentService
import uk.gov.justice.hmpps.sqs.HmppsQueue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class MakePaymentsIntegrationTest : IntegrationTestBase() {
  @Autowired
  lateinit var paymentRepository: PaymentRepository

  @Autowired
  lateinit var paymentService: PaymentService

  private val jobsQueue by lazy { hmppsQueueService.findByQueueId("prisonerpayjobs") as HmppsQueue }
  private val jobsClient by lazy { jobsQueue.sqsClient }

  @BeforeEach
  fun `clear job queues`() {
    clearQueues(jobsClient, jobsQueue)
  }

  @Test
  @Sql("classpath:sql/make-payments/retired-and-long-term-sick.sql")
  fun `highest daily special pay is paid on weekdays`() {
    whenever(clock.instant()).thenReturn(Instant.parse("2026-01-21T02:00:00Z"))

    paymentService.processPayments("RSI")
    paymentService.processPayments("RSI")

    val payments = paymentRepository.findAll()
    assertThat(payments).allSatisfy {
      assertThat(it.reference).hasSize(12)
    }
    assertThat(payments).extracting("eventDate", "prisonerNumber", "paymentType", "timeSlot", "paymentAmount").containsExactlyInAnyOrder(
      Tuple(LocalDate.of(2026, 1, 14), "A1111AA", PaymentType.LONG_TERM_SICK, TimeSlot.AM, 40),
      Tuple(LocalDate.of(2026, 1, 14), "A1111AA", PaymentType.LONG_TERM_SICK, TimeSlot.PM, 40),
      Tuple(LocalDate.of(2026, 1, 15), "A1111AA", PaymentType.LONG_TERM_SICK, TimeSlot.AM, 40),
      Tuple(LocalDate.of(2026, 1, 15), "A1111AA", PaymentType.LONG_TERM_SICK, TimeSlot.PM, 40),
      Tuple(LocalDate.of(2026, 1, 16), "A1111AA", PaymentType.LONG_TERM_SICK, TimeSlot.AM, 40),
      Tuple(LocalDate.of(2026, 1, 16), "A1111AA", PaymentType.LONG_TERM_SICK, TimeSlot.PM, 40),
      Tuple(LocalDate.of(2026, 1, 19), "A1111AA", PaymentType.RETIRED, null, 75),
      Tuple(LocalDate.of(2026, 1, 20), "A1111AA", PaymentType.RETIRED, null, 75),
      Tuple(LocalDate.of(2026, 1, 16), "B2222BB", PaymentType.RETIRED, null, 65),
      Tuple(LocalDate.of(2026, 1, 19), "B2222BB", PaymentType.RETIRED, null, 75),
    )
  }

  @Test
  @Sql("classpath:sql/make-payments/retired-and-long-term-sick.sql")
  fun `retirement payments include the end date but not the following weekday`() {
    whenever(clock.instant()).thenReturn(Instant.parse("2026-01-22T02:00:00Z"))

    paymentService.processPayments("RSI")

    assertThat(paymentRepository.findAll().filter { it.paymentType == PaymentType.RETIRED })
      .extracting("eventDate", "prisonerNumber", "timeSlot", "paymentAmount")
      .containsExactlyInAnyOrder(
        Tuple(LocalDate.of(2026, 1, 16), "B2222BB", null, 65),
        Tuple(LocalDate.of(2026, 1, 19), "A1111AA", null, 75),
        Tuple(LocalDate.of(2026, 1, 19), "B2222BB", null, 75),
        Tuple(LocalDate.of(2026, 1, 20), "A1111AA", null, 75),
      )
  }

  @Test
  @Sql("classpath:sql/make-payments/long-term-sick.sql")
  fun `should make payments`() {
    whenever(clock.instant()).thenReturn(Instant.parse("2026-01-21T02:00:00.00Z"))

    initiateJob(JobType.MAKE_PAYMENTS.name).expectStatus().isOk

    await untilAsserted {
      val paymentsMade = paymentRepository.findAll()

      paymentsMade.forEach { payment ->
        with(payment) {
          assertThat(prisonCode).isEqualTo("RSI")
          assertThat(paymentType).isEqualTo(PaymentType.LONG_TERM_SICK)
          assertThat(paymentDateTime).isEqualTo(LocalDateTime.now(clock))
          assertThat(reference).hasSize(12)
        }
      }

      assertThat(paymentsMade).extracting("eventDate", "prisonerNumber", "timeSlot", "paymentAmount").containsExactlyInAnyOrder(
        Tuple(LocalDate.of(2026, 1, 14), "A1111AA", TimeSlot.AM, 60),
        Tuple(LocalDate.of(2026, 1, 14), "A1111AA", TimeSlot.PM, 60),
        Tuple(LocalDate.of(2026, 1, 14), "B2222BB", TimeSlot.AM, 60),
        Tuple(LocalDate.of(2026, 1, 14), "B2222BB", TimeSlot.PM, 60),
        Tuple(LocalDate.of(2026, 1, 15), "A1111AA", TimeSlot.AM, 60),
        Tuple(LocalDate.of(2026, 1, 15), "A1111AA", TimeSlot.PM, 60),
        Tuple(LocalDate.of(2026, 1, 15), "B2222BB", TimeSlot.AM, 60),
        Tuple(LocalDate.of(2026, 1, 15), "B2222BB", TimeSlot.PM, 60),
        Tuple(LocalDate.of(2026, 1, 16), "A1111AA", TimeSlot.AM, 70),
        Tuple(LocalDate.of(2026, 1, 16), "A1111AA", TimeSlot.PM, 70),
        Tuple(LocalDate.of(2026, 1, 16), "B2222BB", TimeSlot.AM, 70),
        Tuple(LocalDate.of(2026, 1, 16), "B2222BB", TimeSlot.PM, 70),
        Tuple(LocalDate.of(2026, 1, 19), "B2222BB", TimeSlot.AM, 70),
        Tuple(LocalDate.of(2026, 1, 19), "B2222BB", TimeSlot.PM, 70),
        Tuple(LocalDate.of(2026, 1, 20), "B2222BB", TimeSlot.AM, 70),
        Tuple(LocalDate.of(2026, 1, 20), "B2222BB", TimeSlot.PM, 70),
      )
    }
  }

  @Test
  fun `should return error if job name is not recognised`() {
    with(initiateJob("Blah").badRequest()) {
      assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
      assertThat(userMessage).isEqualTo("Validation failure: Unrecognised job name: Blah")
      assertThat(developerMessage).isEqualTo("Unrecognised job name: Blah")
    }
  }

  private fun initiateJob(jobName: String) = webTestClient
    .post()
    .uri("/job-admin/run/$jobName")
    .accept(MediaType.APPLICATION_JSON)
    .exchange()
}
