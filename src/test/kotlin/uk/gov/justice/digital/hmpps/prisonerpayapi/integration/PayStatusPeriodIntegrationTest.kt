package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.tuple
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.CreatePayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.response.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.createPayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.today
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.updatePayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.*
import java.util.Optional.ofNullable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PayStatusPeriodIntegrationTest : IntegrationTestBase() {
  @Autowired
  private lateinit var payStatusPeriodRepository: PayStatusPeriodRepository

  private fun now(): LocalDateTime = LocalDateTime.now(ZoneId.of("Europe/London"))

  @Nested
  @DisplayName("Create a new Pay Status Period")
  inner class CreatePayStatusPeriod {

    @Test
    fun `can create a new pay status period with an end date`() {
      val request = createPayStatusPeriodRequest()

      val response = createPayStatusPeriod(request).success<PayStatusPeriod>()

      with(response) {
        assertThat(id).isNotNull()
        assertThat(prisonerNumber).isEqualTo(request.prisonerNumber)
        assertThat(type).isEqualTo(request.type)
        assertThat(startDate).isEqualTo(request.startDate)
        assertThat(endDate).isEqualTo(request.endDate)
        assertThat(createdBy).isEqualTo(USERNAME)
        assertThat(createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
      }
    }

    @ParameterizedTest
    @EnumSource(PayStatusType::class)
    fun `can create a new pay status period without an end date`(type: PayStatusType) {
      val request = createPayStatusPeriodRequest(type = type, endDate = null)

      val response = createPayStatusPeriod(request).success<PayStatusPeriod>()

      with(response) {
        assertThat(id).isNotNull()
        assertThat(prisonerNumber).isEqualTo(request.prisonerNumber)
        assertThat(type).isEqualTo(request.type)
        assertThat(startDate).isEqualTo(request.startDate)
        assertThat(endDate).isNull()
        assertThat(createdBy).isEqualTo(USERNAME)
        assertThat(createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
      }
    }

    @Test
    fun `can create a new pay status period with a start date in the future`() {
      val request = createPayStatusPeriodRequest(startDate = today().plusDays(10))

      val response = createPayStatusPeriod(request).success<PayStatusPeriod>()

      with(response) {
        assertThat(id).isNotNull()
        assertThat(prisonerNumber).isEqualTo(request.prisonerNumber)
        assertThat(type).isEqualTo(request.type)
        assertThat(startDate).isEqualTo(request.startDate)
        assertThat(endDate).isEqualTo(request.endDate)
        assertThat(createdBy).isEqualTo(USERNAME)
        assertThat(createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
      }
    }

    @ParameterizedTest
    @EnumSource(PayStatusType::class)
    fun `cannot create a duplicate pay status period`(type: PayStatusType) {
      val request = createPayStatusPeriodRequest(type = type, endDate = null)
      val original = createPayStatusPeriod(request).success<PayStatusPeriod>()

      with(createPayStatusPeriod(request).badRequest()) {
        assertThat(userMessage).isEqualTo("Validation failure: Cannot create a pay status period while the prisoner has an unended pay status period of the same type in this prison")
        assertThat(developerMessage).isEqualTo("Cannot create a pay status period while the prisoner has an unended pay status period of the same type in this prison")
      }
      assertThat(payStatusPeriodRepository.count()).isEqualTo(1)
      assertThat(getPayStatusPeriod(original.id).success<PayStatusPeriod>()).isEqualTo(original)
    }

    @ParameterizedTest
    @CsvSource(
      "RETIRED, 0, 0",
      "RETIRED, 0, 7",
      "RETIRED, 10, 7",
      "LONG_TERM_SICK, 0, 0",
      "LONG_TERM_SICK, 0, 7",
      "LONG_TERM_SICK, 10, 7",
      "SHORT_TERM_SICK, 0, 0",
      "SHORT_TERM_SICK, 0, 7",
      "SHORT_TERM_SICK, 10, 7",
    )
    fun `cannot create records with identical start and end dates for the same prisoner prison and type`(
      type: PayStatusType,
      startOffset: Long,
      duration: Long,
    ) {
      val startDate = today().plusDays(startOffset)
      val request = createPayStatusPeriodRequest(type = type, startDate = startDate, endDate = startDate.plusDays(duration))
      val original = createPayStatusPeriod(request).success<PayStatusPeriod>()

      assertThat(createPayStatusPeriod(request).badRequest().developerMessage)
        .isEqualTo("Cannot create a pay status period while the prisoner has an unended pay status period of the same type in this prison")
      assertThat(payStatusPeriodRepository.count()).isEqualTo(1)
      assertThat(getPayStatusPeriod(original.id).success<PayStatusPeriod>()).isEqualTo(original)
    }

    @ParameterizedTest
    @EnumSource(PayStatusType::class)
    fun `concurrent creates cannot create duplicate periods of the same type`(type: PayStatusType) {
      val start = CountDownLatch(1)
      val requests = (1..2).map {
        CompletableFuture.supplyAsync {
          check(start.await(10, TimeUnit.SECONDS))
          createPayStatusPeriod(createPayStatusPeriodRequest(type = type, endDate = null)).expectBody().returnResult().status.value()
        }
      }
      start.countDown()

      assertThat(requests.map { it.get(20, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(200, 400)
      assertThat(payStatusPeriodRepository.count()).isEqualTo(1)
    }

    @ParameterizedTest
    @CsvSource(
      "-10, 10, 0",
      "-10, 10, 5",
      "-10, 10, 10",
      "-10, 10, 11",
      "-10, 10, 30",
      "-10, 0, 1",
      "-10, , 30",
      "10, 20, 0",
      "10, 20, 10",
      "10, 20, 21",
      "10, , 30",
    )
    fun `cannot create another period until the existing period has expired`(
      existingStartOffset: Long,
      existingEndOffset: Long?,
      newStartOffset: Long,
    ) {
      seedPayStatusPeriod(
        createPayStatusPeriodRequest(
          startDate = today().plusDays(existingStartOffset),
          endDate = existingEndOffset?.let { today().plusDays(it) },
        ),
      )
      val request = createPayStatusPeriodRequest(startDate = today().plusDays(newStartOffset), endDate = null)

      assertThat(createPayStatusPeriod(request).badRequest().developerMessage)
        .isEqualTo("Cannot create a pay status period while the prisoner has an unended pay status period of the same type in this prison")
      assertThat(payStatusPeriodRepository.count()).isEqualTo(1)
    }

    @ParameterizedTest
    @EnumSource(PayStatusType::class)
    fun `different status types can overlap for the same prisoner in the same prison`(type: PayStatusType) {
      seedPayStatusPeriod(createPayStatusPeriodRequest(type = type, endDate = null))

      PayStatusType.entries.filter { it != type }.forEach { newType ->
        val request = createPayStatusPeriodRequest(type = newType, endDate = null)
        val created = createPayStatusPeriod(request).success<PayStatusPeriod>()
        assertThat(created.type).isEqualTo(newType)
        assertThat(created.prisonerNumber).isEqualTo(request.prisonerNumber)
        assertThat(created.startDate).isEqualTo(request.startDate)
        assertThat(created.endDate).isNull()
      }
      assertThat(payStatusPeriodRepository.count()).isEqualTo(3)

      assertThat(createPayStatusPeriod(createPayStatusPeriodRequest(type = type, endDate = null)).badRequest().developerMessage)
        .isEqualTo("Cannot create a pay status period while the prisoner has an unended pay status period of the same type in this prison")
      assertThat(payStatusPeriodRepository.count()).isEqualTo(3)
    }

    @ParameterizedTest
    @EnumSource(PayStatusType::class)
    fun `an unended period in another prison does not block creation`(type: PayStatusType) {
      seedPayStatusPeriod(createPayStatusPeriodRequest(type = type, prisonCode = "BCI", endDate = null))
      val request = createPayStatusPeriodRequest(type = type, prisonCode = "RSI", endDate = null)

      val created = createPayStatusPeriod(request).success<PayStatusPeriod>()

      assertThat(created.prisonCode).isEqualTo(request.prisonCode)
      assertThat(created.prisonerNumber).isEqualTo(request.prisonerNumber)
      assertThat(created.endDate).isNull()
      assertThat(payStatusPeriodRepository.count()).isEqualTo(2)
    }

    @ParameterizedTest
    @EnumSource(PayStatusType::class)
    fun `can create a period the day after the previous period ends retaining history`(type: PayStatusType) {
      val previous = seedPayStatusPeriod(
        createPayStatusPeriodRequest(type = type, startDate = today().minusDays(10), endDate = today().minusDays(1)),
      )

      val created = createPayStatusPeriod(createPayStatusPeriodRequest(type = type, endDate = null)).success<PayStatusPeriod>()

      assertThat(created.startDate).isEqualTo(today())
      assertThat(payStatusPeriodRepository.count()).isEqualTo(2)
      assertThat(payStatusPeriodRepository.findById(previous.id!!).orElseThrow().endDate).isEqualTo(today().minusDays(1))
    }

    @Test
    fun `expired history does not allow a third period while the second period is active`() {
      whenever(clock.instant()).thenReturn(Instant.parse("2026-12-01T12:00:00Z"))
      seedPayStatusPeriod(
        createPayStatusPeriodRequest(startDate = LocalDate.of(2026, 10, 1), endDate = LocalDate.of(2026, 11, 1)),
      )
      val active = createPayStatusPeriod(
        createPayStatusPeriodRequest(startDate = LocalDate.of(2026, 12, 1), endDate = LocalDate.of(2027, 2, 1)),
      ).success<PayStatusPeriod>()
      val successor = createPayStatusPeriodRequest(startDate = LocalDate.of(2027, 2, 2), endDate = null)

      createPayStatusPeriod(successor).badRequest()
      whenever(clock.instant()).thenReturn(Instant.parse("2027-02-01T12:00:00Z"))
      createPayStatusPeriod(successor).badRequest()
      assertThat(payStatusPeriodRepository.count()).isEqualTo(2)
      assertThat(getPayStatusPeriod(active.id).success<PayStatusPeriod>()).isEqualTo(active)

      whenever(clock.instant()).thenReturn(Instant.parse("2027-02-02T12:00:00Z"))
      assertThat(createPayStatusPeriod(successor).success<PayStatusPeriod>().startDate).isEqualTo(successor.startDate)
      assertThat(payStatusPeriodRepository.count()).isEqualTo(3)
    }

    @Test
    fun `another prisoner's unended period does not block creation`() {
      seedPayStatusPeriod(createPayStatusPeriodRequest(prisonerNumber = "B2222BB", endDate = null))

      createPayStatusPeriod(createPayStatusPeriodRequest()).success<PayStatusPeriod>()

      assertThat(payStatusPeriodRepository.count()).isEqualTo(2)
    }

    @Test
    fun `can update the active period but cannot add a successor until after its amended end date`() {
      val original = createPayStatusPeriod(createPayStatusPeriodRequest(endDate = null)).success<PayStatusPeriod>()
      val updated = updatePayStatusPeriod(original.id, updatePayStatusPeriodRequest(endDate = today())).success<PayStatusPeriod>()

      assertThat(updated.endDate).isEqualTo(today())
      createPayStatusPeriod(createPayStatusPeriodRequest(startDate = today().plusDays(1), endDate = null)).badRequest()

      val tomorrow = today().plusDays(1)
      whenever(clock.instant()).thenReturn(tomorrow.atStartOfDay(ZoneId.of("Europe/London")).toInstant())

      val successor = createPayStatusPeriod(createPayStatusPeriodRequest(startDate = tomorrow, endDate = null)).success<PayStatusPeriod>()
      assertThat(successor.startDate).isEqualTo(tomorrow)
      assertThat(payStatusPeriodRepository.count()).isEqualTo(2)
    }

    @ParameterizedTest
    @CsvSource("0, 0", "0, 27", "0, 28", "40, 28")
    fun `can create and retrieve an STS period up to the duration limit`(startOffset: Long, duration: Long) {
      val startDate = today().plusDays(startOffset)
      val request = createPayStatusPeriodRequest(
        type = PayStatusType.SHORT_TERM_SICK,
        startDate = startDate,
        endDate = startDate.plusDays(duration),
      )

      val response = createPayStatusPeriod(request).success<PayStatusPeriod>()

      assertThat(response.type).isEqualTo(PayStatusType.SHORT_TERM_SICK)
      assertThat(response.startDate).isEqualTo(request.startDate)
      assertThat(response.endDate).isEqualTo(request.endDate)
      assertThat(getPayStatusPeriod(response.id).success<PayStatusPeriod>()).isEqualTo(response)
      assertThat(payStatusPeriodRepository.findById(response.id).orElseThrow().type).isEqualTo(PayStatusType.SHORT_TERM_SICK)
    }

    @ParameterizedTest
    @CsvSource("0", "40")
    fun `should return bad request without saving when STS exceeds 28 days`(startOffset: Long) {
      val startDate = today().plusDays(startOffset)
      val request = createPayStatusPeriodRequest(
        type = PayStatusType.SHORT_TERM_SICK,
        startDate = startDate,
        endDate = startDate.plusDays(29),
      )

      with(createPayStatusPeriod(request).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: The pay status period must not exceed 28 days")
        assertThat(developerMessage).isEqualTo("The pay status period must not exceed 28 days")
      }
      assertThat(payStatusPeriodRepository.count()).isZero()
    }

    @Test
    fun `LTS periods should remain unlimited`() {
      val request = createPayStatusPeriodRequest(endDate = today().plusYears(10))

      val response = createPayStatusPeriod(request).success<PayStatusPeriod>()

      assertThat(response.type).isEqualTo(PayStatusType.LONG_TERM_SICK)
      assertThat(response.endDate).isEqualTo(request.endDate)
    }

    @Test
    fun `can search for a future STS period`() {
      val request = createPayStatusPeriodRequest(
        type = PayStatusType.SHORT_TERM_SICK,
        startDate = today().plusDays(1),
        endDate = today().plusDays(28),
      )
      val response = createPayStatusPeriod(request).success<PayStatusPeriod>()

      assertThat(searchPayStatusPeriods(request.startDate).successList<PayStatusPeriod>()).containsExactly(response)
    }

    @Test
    fun `should return bad request when the start date is after end date`() {
      with(
        createPayStatusPeriod(
          createPayStatusPeriodRequest(startDate = today().plusDays(10), endDate = today().plusDays(5)),
        ).badRequest(),
      ) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: The end date must not be before the start date")
        assertThat(developerMessage).isEqualTo("The end date must not be before the start date")
      }
    }

    @Test
    fun `should return bad request when the end date is in the past`() {
      with(
        createPayStatusPeriod(
          createPayStatusPeriodRequest(startDate = today(), endDate = today().minusDays(1)),
        ).badRequest(),
      ) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: The end date must not be in the past")
        assertThat(developerMessage).isEqualTo("The end date must not be in the past")
      }
    }

    @Test
    fun `should return bad request when the start date is in the past`() {
      with(
        createPayStatusPeriod(
          createPayStatusPeriodRequest(startDate = today().minusDays(1), endDate = today().plusDays(10)),
        ).badRequest(),
      ) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: The start date must not be in the past")
        assertThat(developerMessage).isEqualTo("The start date must not be in the past")
      }
    }

    @Test
    fun `returns unauthorized when no bearer token`() {
      val request = createPayStatusPeriodRequest(
        prisonerNumber = "A1234AA",
        type = PayStatusType.LONG_TERM_SICK,
        startDate = today(),
        endDate = today().plusDays(10),
      )

      createPayStatusPeriod(request, includeBearerAuth = false).fail(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `returns forbidden when role is incorrect`() {
      createPayStatusPeriod(createPayStatusPeriodRequest(), roles = listOf("ROLE_NO_PERMISSIONS")).fail(HttpStatus.FORBIDDEN)
    }
  }

  @Nested
  @DisplayName("Retrieve a Pay Status Period")
  inner class RetrievePayStatusPeriod {

    @Test
    fun `should retrieve the pay status period`() {
      createPayStatusPeriod(createPayStatusPeriodRequest()).success<PayStatusPeriod>()
        .let { originalPayStatusPeriod ->
          with(getPayStatusPeriod(originalPayStatusPeriod.id).success<PayStatusPeriod>()) {
            assertThat(id).isEqualTo(originalPayStatusPeriod.id)
            assertThat(type).isEqualTo(originalPayStatusPeriod.type)
            assertThat(prisonerNumber).isEqualTo(originalPayStatusPeriod.prisonerNumber)
            assertThat(startDate).isEqualTo(originalPayStatusPeriod.startDate)
            assertThat(endDate).isEqualTo(originalPayStatusPeriod.endDate)
            assertThat(createdBy).isEqualTo(USERNAME)
            assertThat(createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
          }
        }
    }

    @Test
    fun `should return not found if id does not exist`() {
      getPayStatusPeriod(UUID.randomUUID()).fail(HttpStatus.NOT_FOUND)
    }

    @Test
    fun `returns unauthorized when no bearer token`() {
      getPayStatusPeriod(UUID.randomUUID(), includeBearerAuth = false).fail(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `returns forbidden when role is incorrect`() {
      getPayStatusPeriod(UUID.randomUUID(), roles = listOf("ROLE_NO_PERMISSIONS")).fail(HttpStatus.FORBIDDEN)
    }
  }

  @Nested
  @DisplayName("Search for Pay Status Periods")
  inner class SearchPayStatusPeriods {
    val request1 = createPayStatusPeriodRequest(
      prisonerNumber = "A1111AA",
      startDate = today(),
      endDate = today().plusDays(10),
    )

    val request2 = createPayStatusPeriodRequest(
      prisonerNumber = "B2222BB",
      startDate = today().minusDays(1),
      endDate = today(),
    )

    val request3 = createPayStatusPeriodRequest(
      prisonerNumber = "C3333CC",
      startDate = today().minusDays(10),
      endDate = today().minusDays(1),
    )

    val request4 = createPayStatusPeriodRequest(
      prisonerNumber = "D4444DD",
      startDate = today().minusDays(1),
      endDate = today().plusDays(10),
    )

    val request5 = createPayStatusPeriodRequest(
      prisonerNumber = "E5555EE",
      startDate = today().plusDays(1),
      endDate = today().plusDays(10),
    )

    val request6 = createPayStatusPeriodRequest(
      prisonCode = "PVI",
      prisonerNumber = "F6666FF",
      startDate = today(),
      endDate = today().plusDays(10),
    )

    val request7 = createPayStatusPeriodRequest(
      prisonerNumber = "G7777GG",
      type = PayStatusType.SHORT_TERM_SICK,
      startDate = today(),
      endDate = today().plusDays(5),
    )

    @BeforeEach
    fun setUp() {
      seedPayStatusPeriod(request1)
      seedPayStatusPeriod(request2)
      seedPayStatusPeriod(request3)
      seedPayStatusPeriod(request4)
      seedPayStatusPeriod(request5)
      seedPayStatusPeriod(request6)
    }

    @Test
    fun `should return active pay status periods for all prisons`() {
      val response = searchPayStatusPeriods(today()).successList<PayStatusPeriod>()

      assertThat(response).hasSize(4)

      response.forEach {
        assertThat(it.id).isNotNull
        assertThat(it.type).isEqualTo(PayStatusType.LONG_TERM_SICK)
        assertThat(it.createdBy).isEqualTo(USERNAME)
        assertThat(it.createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
      }

      assertThat(response).extracting("prisonCode", "prisonerNumber", "startDate", "endDate").containsExactly(
        tuple(request2.prisonCode, request2.prisonerNumber, request2.startDate, request2.endDate),
        tuple(request4.prisonCode, request4.prisonerNumber, request4.startDate, request4.endDate),
        tuple(request1.prisonCode, request1.prisonerNumber, request1.startDate, request1.endDate),
        tuple(request6.prisonCode, request6.prisonerNumber, request6.startDate, request6.endDate),
      )
    }

    @Test
    fun `should return active pay status periods for a prison`() {
      val response = searchPayStatusPeriods(today(), prisonCode = "RSI").successList<PayStatusPeriod>()

      assertThat(response).hasSize(3)

      response.forEach {
        assertThat(it.id).isNotNull
        assertThat(it.prisonCode).isEqualTo("RSI")
        assertThat(it.type).isEqualTo(PayStatusType.LONG_TERM_SICK)
        assertThat(it.createdBy).isEqualTo(USERNAME)
        assertThat(it.createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
      }

      assertThat(response).extracting("prisonerNumber", "startDate", "endDate").containsExactly(
        tuple(request2.prisonerNumber, request2.startDate, request2.endDate),
        tuple(request4.prisonerNumber, request4.startDate, request4.endDate),
        tuple(request1.prisonerNumber, request1.startDate, request1.endDate),
      )
    }

    @Test
    fun `should return all pay status periods`() {
      val response = searchPayStatusPeriods(today(), false).successList<PayStatusPeriod>()

      assertThat(response).hasSize(5)

      response.forEach {
        assertThat(it.id).isNotNull
        assertThat(it.type).isEqualTo(PayStatusType.LONG_TERM_SICK)
        assertThat(it.createdBy).isEqualTo(USERNAME)
        assertThat(it.createdDateTime).isCloseTo(now(), within(1, ChronoUnit.SECONDS))
      }

      assertThat(response).extracting("prisonerNumber", "startDate", "endDate").containsExactly(
        tuple(request3.prisonerNumber, request3.startDate, request3.endDate),
        tuple(request2.prisonerNumber, request2.startDate, request2.endDate),
        tuple(request4.prisonerNumber, request4.startDate, request4.endDate),
        tuple(request1.prisonerNumber, request1.startDate, request1.endDate),
        tuple(request6.prisonerNumber, request6.startDate, request6.endDate),
      )
    }

    @Test
    fun `should return only short term sick pay status periods when type is SHORT_TERM_SICK`() {
      seedPayStatusPeriod(request7)

      val response = searchPayStatusPeriods(today(), type = PayStatusType.SHORT_TERM_SICK).successList<PayStatusPeriod>()

      assertThat(response).hasSize(1)
      assertThat(response.single().type).isEqualTo(PayStatusType.SHORT_TERM_SICK)
      assertThat(response).extracting("prisonCode", "prisonerNumber", "startDate", "endDate").containsExactly(
        tuple(request7.prisonCode, request7.prisonerNumber, request7.startDate, request7.endDate),
      )
    }

    @Test
    fun `should include retired pay status periods in search alongside other types`() {
      seedPayStatusPeriod(request7)
      seedPayStatusPeriod(request1.copy(prisonerNumber = "H8888HH", type = PayStatusType.RETIRED, endDate = null))

      val response = searchPayStatusPeriods(today(), prisonCode = "RSI").successList<PayStatusPeriod>()

      assertThat(response.map { it.type }).contains(PayStatusType.LONG_TERM_SICK, PayStatusType.SHORT_TERM_SICK, PayStatusType.RETIRED)
    }

    @Test
    fun `should return active and future retired periods for a prison`() {
      seedRetiredPeriods()

      val response = searchPayStatusPeriods(today().plusDays(1), prisonCode = "RSI", type = PayStatusType.RETIRED).successList<PayStatusPeriod>()

      response.forEach {
        assertThat(it.id).isNotNull
        assertThat(it.prisonCode).isEqualTo("RSI")
        assertThat(it.type).isEqualTo(PayStatusType.RETIRED)
      }

      assertThat(response).extracting("prisonerNumber", "startDate", "endDate").containsExactlyInAnyOrder(
        tuple(request1.prisonerNumber, request1.startDate, request1.endDate),
        tuple(request2.prisonerNumber, request2.startDate, request2.endDate),
        tuple(request4.prisonerNumber, request4.startDate, request4.endDate),
        tuple(request5.prisonerNumber, request5.startDate, request5.endDate),
      )
    }

    @Test
    fun `should not return retired periods starting after the latest start date`() {
      seedRetiredPeriods()

      val response = searchPayStatusPeriods(today(), prisonCode = "RSI", type = PayStatusType.RETIRED).successList<PayStatusPeriod>()

      assertThat(response.map { it.prisonerNumber }).containsExactlyInAnyOrder(request1.prisonerNumber, request2.prisonerNumber, request4.prisonerNumber)
    }

    @Test
    fun `should return ended retired periods when not active only`() {
      seedRetiredPeriods()

      val response = searchPayStatusPeriods(today(), false, prisonCode = "RSI", type = PayStatusType.RETIRED).successList<PayStatusPeriod>()

      assertThat(response.map { it.prisonerNumber }).containsExactlyInAnyOrder(request1.prisonerNumber, request2.prisonerNumber, request3.prisonerNumber, request4.prisonerNumber)
    }

    private fun seedRetiredPeriods() = listOf(request1, request2, request3, request4, request5, request6)
      .forEach { seedPayStatusPeriod(it.copy(type = PayStatusType.RETIRED)) }

    @Test
    fun `should return bad request when the type is not a valid pay status type`() {
      with(searchPayStatusPeriods(today(), type = "INVALID").badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: Invalid value 'INVALID' for parameter 'type'")
        assertThat(developerMessage).contains("INVALID")
      }
    }

    @Test
    fun `returns unauthorized when no bearer token`() {
      searchPayStatusPeriods(today(), includeBearerAuth = false).fail(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `returns forbidden when role is incorrect`() {
      searchPayStatusPeriods(today(), roles = listOf("ROLE_NO_PERMISSIONS")).fail(HttpStatus.FORBIDDEN)
    }
  }

  @Nested
  @DisplayName("Update a Pay Status Period")
  inner class UpdatePayStatusPeriod {

    @ParameterizedTest
    @CsvSource(
      "LONG_TERM_SICK, false",
      "LONG_TERM_SICK, true",
      "SHORT_TERM_SICK, false",
      "SHORT_TERM_SICK, true",
    )
    fun `should reject updating expired periods without changing the stored period`(type: PayStatusType, removeEndDate: Boolean) {
      val original = seedPayStatusPeriod(
        createPayStatusPeriodRequest(type = type, startDate = today().minusDays(10), endDate = today().minusDays(1)),
      )
      val id = requireNotNull(original.id)
      val request = updatePayStatusPeriodRequest(
        endDate = if (removeEndDate) null else today().plusDays(1),
        removeEndDate = removeEndDate,
      )

      with(updatePayStatusPeriod(id, request).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: Cannot update an expired pay status period")
        assertThat(developerMessage).isEqualTo("Cannot update an expired pay status period")
      }

      assertThat(getPayStatusPeriod(id).success<PayStatusPeriod>().endDate).isEqualTo(original.endDate)
      assertThat(payStatusPeriodRepository.findById(id).orElseThrow().endDate).isEqualTo(original.endDate)
    }

    @ParameterizedTest
    @CsvSource(
      "LONG_TERM_SICK, -10, 0",
      "LONG_TERM_SICK, -10, 5",
      "LONG_TERM_SICK, 0, 5",
      "LONG_TERM_SICK, 5, 10",
      "LONG_TERM_SICK, -10,",
      "LONG_TERM_SICK, 5,",
      "SHORT_TERM_SICK, -10, 0",
      "SHORT_TERM_SICK, -10, 5",
      "SHORT_TERM_SICK, 0, 5",
      "SHORT_TERM_SICK, 5, 10",
      "SHORT_TERM_SICK, -10,",
      "SHORT_TERM_SICK, 5,",
    )
    fun `should allow end date updates for active and future periods`(type: PayStatusType, startOffset: Long, endOffset: Long?) {
      val original = seedPayStatusPeriod(
        createPayStatusPeriodRequest(
          type = type,
          startDate = today().plusDays(startOffset),
          endDate = endOffset?.let { today().plusDays(it) },
        ),
      )
      val id = requireNotNull(original.id)
      val newEndDate = today().plusDays(15)

      assertThat(updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = newEndDate)).success<PayStatusPeriod>().endDate)
        .isEqualTo(newEndDate)
      assertThat(payStatusPeriodRepository.findById(id).orElseThrow().endDate).isEqualTo(newEndDate)

      assertThat(
        updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = null, removeEndDate = true)).success<PayStatusPeriod>().endDate,
      ).isNull()
      assertThat(payStatusPeriodRepository.findById(id).orElseThrow().endDate).isNull()
    }

    @Test
    fun `should reject an over limit STS PATCH without changing the stored period`() {
      val startDate = today()
      val original = createPayStatusPeriod(
        createPayStatusPeriodRequest(type = PayStatusType.SHORT_TERM_SICK, startDate = startDate, endDate = startDate.plusDays(10)),
      ).success<PayStatusPeriod>()

      with(updatePayStatusPeriod(original.id, updatePayStatusPeriodRequest(endDate = startDate.plusDays(100))).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: The pay status period must not exceed 28 days")
        assertThat(developerMessage).isEqualTo("The pay status period must not exceed 28 days")
      }

      assertThat(getPayStatusPeriod(original.id).success<PayStatusPeriod>()).isEqualTo(original)
      assertThat(payStatusPeriodRepository.findById(original.id).orElseThrow().endDate).isEqualTo(original.endDate)
    }

    @Test
    fun `should allow an STS PATCH to the 28 day boundary`() {
      val startDate = today().plusDays(10)
      val original = createPayStatusPeriod(
        createPayStatusPeriodRequest(type = PayStatusType.SHORT_TERM_SICK, startDate = startDate, endDate = null),
      ).success<PayStatusPeriod>()
      val endDate = startDate.plusDays(28)

      assertThat(updatePayStatusPeriod(original.id, updatePayStatusPeriodRequest(endDate = endDate)).success<PayStatusPeriod>().endDate)
        .isEqualTo(endDate)
      assertThat(payStatusPeriodRepository.findById(original.id).orElseThrow().endDate).isEqualTo(endDate)
    }

    @Test
    fun `should update end date of the pay status period`() {
      val twoMonths = today().plusMonths(2)
      val sixMonths = twoMonths.plusMonths(4)

      with(createPayStatusPeriod(createPayStatusPeriodRequest(endDate = twoMonths)).success<PayStatusPeriod>()) {
        assertThat(endDate).isEqualTo(twoMonths)

        updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = sixMonths)).success<PayStatusPeriod>()
          .let { assertThat(it.endDate).isEqualTo(sixMonths) }

        getPayStatusPeriod(id).success<PayStatusPeriod>()
          .let { assertThat(it.endDate).isEqualTo(sixMonths) }
      }
    }

    @Test
    fun `should set and change the end date of a retirement period`() {
      val original = createPayStatusPeriod(
        createPayStatusPeriodRequest(type = PayStatusType.RETIRED, startDate = today(), endDate = null),
      ).success<PayStatusPeriod>()
      val firstEndDate = today().plusYears(1)

      with(updatePayStatusPeriod(original.id, updatePayStatusPeriodRequest(endDate = firstEndDate)).success<PayStatusPeriod>()) {
        assertThat(type).isEqualTo(PayStatusType.RETIRED)
        assertThat(endDate).isEqualTo(firstEndDate)
      }
      assertThat(payStatusPeriodRepository.findById(original.id).orElseThrow().endDate).isEqualTo(firstEndDate)

      val changedEndDate = today().plusMonths(6)
      with(updatePayStatusPeriod(original.id, updatePayStatusPeriodRequest(endDate = changedEndDate)).success<PayStatusPeriod>()) {
        assertThat(type).isEqualTo(PayStatusType.RETIRED)
        assertThat(endDate).isEqualTo(changedEndDate)
      }
      assertThat(getPayStatusPeriod(original.id).success<PayStatusPeriod>().endDate).isEqualTo(changedEndDate)
      assertThat(payStatusPeriodRepository.findById(original.id).orElseThrow().endDate).isEqualTo(changedEndDate)
    }

    @Test
    fun `should reject changing the end date of an expired retirement period`() {
      val original = seedPayStatusPeriod(
        createPayStatusPeriodRequest(
          type = PayStatusType.RETIRED,
          startDate = today().minusDays(10),
          endDate = today().minusDays(1),
        ),
      )
      val id = requireNotNull(original.id)

      with(updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = today().plusDays(1))).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: Cannot update an expired pay status period")
        assertThat(developerMessage).isEqualTo("Cannot update an expired pay status period")
      }

      assertThat(getPayStatusPeriod(id).success<PayStatusPeriod>().endDate).isEqualTo(original.endDate)
      assertThat(payStatusPeriodRepository.findById(id).orElseThrow().endDate).isEqualTo(original.endDate)
    }

    @Test
    fun `should remove the end date of the pay status period`() {
      with(createPayStatusPeriod(createPayStatusPeriodRequest()).success<PayStatusPeriod>()) {
        updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = null, removeEndDate = true)).success<PayStatusPeriod>()
          .let { assertThat(it.endDate).isNull() }
      }
    }

    @Test
    fun `should return not found if id does not exist`() {
      updatePayStatusPeriod(UUID.randomUUID(), updatePayStatusPeriodRequest()).fail(HttpStatus.NOT_FOUND)
    }

    @Test
    fun `should return bad request if endDate and removeEndDate are supplied`() {
      with(updatePayStatusPeriod(UUID.randomUUID(), updatePayStatusPeriodRequest(removeEndDate = true)).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: removeEndDate cannot be true when an endDate is also supplied")
        assertThat(developerMessage).isEqualTo("removeEndDate cannot be true when an endDate is also supplied")
      }
    }

    @Test
    fun `should return bad request if the end date is in the past`() {
      with(createPayStatusPeriod(createPayStatusPeriodRequest()).success<PayStatusPeriod>()) {
        with(updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = today().minusDays(1))).badRequest()) {
          assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
          assertThat(userMessage).isEqualTo("Validation failure: The end date must not be in the past")
          assertThat(developerMessage).isEqualTo("The end date must not be in the past")
        }
      }
    }

    @Test
    fun `should return bad request if the end date is before the start date`() {
      with(
        createPayStatusPeriod(
          createPayStatusPeriodRequest(startDate = today().plusDays(30), endDate = today().plusDays(40)),
        ).success<PayStatusPeriod>(),
      ) {
        with(updatePayStatusPeriod(id, updatePayStatusPeriodRequest(endDate = today().plusDays(10))).badRequest()) {
          assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
          assertThat(userMessage).isEqualTo("Validation failure: The end date must not be before the start date")
          assertThat(developerMessage).isEqualTo("The end date must not be before the start date")
        }
      }
    }

    @Test
    fun `returns unauthorized when no bearer token`() {
      updatePayStatusPeriod(UUID.randomUUID(), updatePayStatusPeriodRequest(), includeBearerAuth = false).fail(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `returns forbidden when role is incorrect`() {
      updatePayStatusPeriod(UUID.randomUUID(), updatePayStatusPeriodRequest(), roles = listOf("ROLE_NO_PERMISSIONS")).fail(HttpStatus.FORBIDDEN)
    }
  }

  @Nested
  @DisplayName("Delete future pay status period")
  inner class DeleteFuturePayStatusPeriod {

    @Test
    fun `should delete a future pay status period`() {
      val futurePayStatusPeriod = createPayStatusPeriod(
        createPayStatusPeriodRequest(startDate = today().plusDays(10), endDate = today().plusDays(20)),
      ).success<PayStatusPeriod>()

      deleteFuturePayStatusPeriod(futurePayStatusPeriod.id).expectStatus().isNoContent

      getPayStatusPeriod(futurePayStatusPeriod.id).fail(HttpStatus.NOT_FOUND)
    }

    @Test
    fun `should return bad request when the start date is today`() {
      val futurePayStatusPeriod = createPayStatusPeriod(
        createPayStatusPeriodRequest(startDate = today(), endDate = today().plusDays(10)),
      ).success<PayStatusPeriod>()

      with(deleteFuturePayStatusPeriod(futurePayStatusPeriod.id).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: Cannot delete a pay status period with a start date in the past or today")
        assertThat(developerMessage).isEqualTo("Cannot delete a pay status period with a start date in the past or today")
      }

      getPayStatusPeriod(futurePayStatusPeriod.id).success<PayStatusPeriod>()
    }

    @Test
    fun `should return bad request when the start date is in the past`() {
      val futurePayStatusPeriod = seedPayStatusPeriod(
        createPayStatusPeriodRequest(startDate = today().minusDays(10), endDate = today().plusDays(10)),
      )

      with(deleteFuturePayStatusPeriod(futurePayStatusPeriod.id!!).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: Cannot delete a pay status period with a start date in the past or today")
        assertThat(developerMessage).isEqualTo("Cannot delete a pay status period with a start date in the past or today")
      }

      getPayStatusPeriod(futurePayStatusPeriod.id!!).success<PayStatusPeriod>()
    }

    @Test
    fun `should return not found if id does not exist`() {
      deleteFuturePayStatusPeriod(UUID.randomUUID()).fail(HttpStatus.NOT_FOUND)
    }

    @Test
    fun `returns unauthorized when no bearer token`() {
      deleteFuturePayStatusPeriod(UUID.randomUUID(), includeBearerAuth = false).fail(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `returns forbidden when role is incorrect`() {
      deleteFuturePayStatusPeriod(UUID.randomUUID(), roles = listOf("ROLE_NO_PERMISSIONS")).fail(HttpStatus.FORBIDDEN)
    }
  }

  @Nested
  @DisplayName("Delete pay status periods by type")
  inner class DeletePayStatusPeriodByType {
    private val fixedToday = LocalDate.of(2026, 1, 15)

    @BeforeEach
    fun fixClock() {
      whenever(clock.instant()).thenReturn(Instant.parse("2026-01-15T12:00:00Z"))
    }

    @ParameterizedTest
    @CsvSource(
      "LONG_TERM_SICK, false",
      "LONG_TERM_SICK, true",
      "SHORT_TERM_SICK, false",
      "SHORT_TERM_SICK, true",
      "RETIRED, false",
      "RETIRED, true",
    )
    fun `should delete a period starting tomorrow`(type: PayStatusType, openEnded: Boolean) {
      val period = createPayStatusPeriod(
        createPayStatusPeriodRequest(
          type = type,
          startDate = fixedToday.plusDays(1),
          endDate = if (openEnded) null else fixedToday.plusDays(10),
        ),
      ).success<PayStatusPeriod>()

      deleteFuturePayStatusPeriod(period.id).expectStatus().isNoContent

      getPayStatusPeriod(period.id).fail(HttpStatus.NOT_FOUND)
      assertThat(payStatusPeriodRepository.findById(period.id)).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
      "LONG_TERM_SICK, -1, false", "LONG_TERM_SICK, -1, true", "LONG_TERM_SICK, 0, false", "LONG_TERM_SICK, 0, true",
      "SHORT_TERM_SICK, -1, false", "SHORT_TERM_SICK, -1, true", "SHORT_TERM_SICK, 0, false", "SHORT_TERM_SICK, 0, true",
      "RETIRED, -1, false", "RETIRED, -1, true", "RETIRED, 0, false", "RETIRED, 0, true",
    )
    fun `should reject deleting periods starting yesterday or today without changing the stored period`(
      type: PayStatusType,
      startOffset: Long,
      openEnded: Boolean,
    ) {
      val period = seedPayStatusPeriod(
        createPayStatusPeriodRequest(
          type = type,
          startDate = fixedToday.plusDays(startOffset),
          endDate = if (openEnded) null else fixedToday.plusDays(10),
        ),
      )
      val id = requireNotNull(period.id)
      val original = getPayStatusPeriod(id).success<PayStatusPeriod>()
      val originalStoredPeriod = payStatusPeriodRepository.findById(id).orElseThrow()

      with(deleteFuturePayStatusPeriod(id).badRequest()) {
        assertThat(status).isEqualTo(HttpStatus.BAD_REQUEST.value())
        assertThat(userMessage).isEqualTo("Validation failure: Cannot delete a pay status period with a start date in the past or today")
        assertThat(developerMessage).isEqualTo("Cannot delete a pay status period with a start date in the past or today")
      }

      assertThat(getPayStatusPeriod(id).success<PayStatusPeriod>()).isEqualTo(original)
      assertThat(payStatusPeriodRepository.findById(id).orElseThrow())
        .usingRecursiveComparison().isEqualTo(originalStoredPeriod)
    }
  }

  @Nested
  @DisplayName("Short term sick pay status period expiry")
  inner class ShortTermSickPayStatusPeriodExpiry {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `STS should expire the day after its inclusive end date without deleting its history`(sameDayPeriod: Boolean) {
      val endDate = LocalDate.of(2026, 1, 15)
      val startDate = if (sameDayPeriod) endDate else endDate.minusDays(1)
      whenever(clock.instant()).thenReturn(startDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant())
      val period = createPayStatusPeriod(
        createPayStatusPeriodRequest(
          type = PayStatusType.SHORT_TERM_SICK,
          startDate = startDate,
          endDate = endDate,
        ),
      ).success<PayStatusPeriod>()
      val original = getPayStatusPeriod(period.id).success<PayStatusPeriod>()

      whenever(clock.instant()).thenReturn(endDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant())

      assertThat(searchPayStatusPeriods(endDate).successList<PayStatusPeriod>()).containsExactly(original)
      assertThat(payStatusPeriodRepository.findByPrisonCodeAndDate(period.prisonCode, endDate).map { it.id })
        .containsExactly(period.id)

      val dayAfterEndDate = endDate.plusDays(1)
      whenever(clock.instant()).thenReturn(dayAfterEndDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant())

      assertThat(searchPayStatusPeriods(dayAfterEndDate).successList<PayStatusPeriod>()).isEmpty()
      assertThat(payStatusPeriodRepository.findByPrisonCodeAndDate(period.prisonCode, dayAfterEndDate)).isEmpty()
      assertThat(searchPayStatusPeriods(dayAfterEndDate, activeOnly = false).successList<PayStatusPeriod>()).containsExactly(original)
      assertThat(getPayStatusPeriod(period.id).success<PayStatusPeriod>()).isEqualTo(original)
    }
  }

  @Nested
  @DisplayName("Retirement pay status period expiry")
  inner class RetirementPayStatusPeriodExpiry {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `retirement expires after its inclusive end date without deleting its history`(sameDayPeriod: Boolean) {
      val endDate = LocalDate.of(2026, 1, 15)
      val startDate = if (sameDayPeriod) endDate else endDate.minusDays(1)
      whenever(clock.instant()).thenReturn(startDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant())
      val period = createPayStatusPeriod(
        createPayStatusPeriodRequest(type = PayStatusType.RETIRED, startDate = startDate, endDate = endDate),
      ).success<PayStatusPeriod>()
      val openEnded = createPayStatusPeriod(
        createPayStatusPeriodRequest(prisonerNumber = "B2222BB", type = PayStatusType.RETIRED, startDate = startDate, endDate = null),
      ).success<PayStatusPeriod>()
      val prisonerNumbers = listOf(period.prisonerNumber, openEnded.prisonerNumber)

      whenever(clock.instant()).thenReturn(endDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant())

      assertThat(searchPayStatusPeriods(endDate, prisonCode = period.prisonCode, type = PayStatusType.RETIRED).successList<PayStatusPeriod>())
        .containsExactlyInAnyOrder(period, openEnded)
      assertThat(payStatusPeriodRepository.findByPrisonCodeAndDate(period.prisonCode, endDate).map { it.id })
        .containsExactlyInAnyOrder(period.id, openEnded.id)
      assertThat(payStatusPeriodRepository.findPrisonerNumbersOnDate(prisonerNumbers, PayStatusType.RETIRED, endDate))
        .containsExactlyInAnyOrderElementsOf(prisonerNumbers)

      val dayAfterEndDate = endDate.plusDays(1)
      whenever(clock.instant()).thenReturn(dayAfterEndDate.atStartOfDay(ZoneId.of("Europe/London")).toInstant())

      assertThat(searchPayStatusPeriods(dayAfterEndDate, prisonCode = period.prisonCode, type = PayStatusType.RETIRED).successList<PayStatusPeriod>())
        .containsExactly(openEnded)
      assertThat(payStatusPeriodRepository.findByPrisonCodeAndDate(period.prisonCode, dayAfterEndDate).map { it.id })
        .containsExactly(openEnded.id)
      assertThat(payStatusPeriodRepository.findPrisonerNumbersOnDate(prisonerNumbers, PayStatusType.RETIRED, dayAfterEndDate))
        .containsExactly(openEnded.prisonerNumber)
      assertThat(searchPayStatusPeriods(dayAfterEndDate, activeOnly = false, prisonCode = period.prisonCode, type = PayStatusType.RETIRED).successList<PayStatusPeriod>())
        .containsExactlyInAnyOrder(period, openEnded)
      assertThat(getPayStatusPeriod(period.id).success<PayStatusPeriod>()).isEqualTo(period)
    }
  }

  private fun seedPayStatusPeriod(request: CreatePayStatusPeriodRequest) = payStatusPeriodRepository.save(
    payStatusPeriod(
      id = null,
      prisonCode = request.prisonCode,
      prisonerNumber = request.prisonerNumber,
      type = request.type,
      startDate = request.startDate,
      endDate = request.endDate,
      createdBy = USERNAME,
      createdDateTime = now(),
    ),
  )

  private fun getPayStatusPeriod(
    id: UUID,
    username: String = USERNAME,
    roles: List<String> = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API"),
    includeBearerAuth: Boolean = true,
  ) = webTestClient
    .get()
    .uri("/pay-status-periods/$id")
    .accept(MediaType.APPLICATION_JSON)
    .headers(if (includeBearerAuth) setAuthorisation(roles = roles) else noAuthorisation())
    .exchange()

  private fun createPayStatusPeriod(
    request: CreatePayStatusPeriodRequest,
    username: String = USERNAME,
    roles: List<String> = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI"),
    includeBearerAuth: Boolean = true,
  ) = webTestClient
    .post()
    .uri("/pay-status-periods")
    .bodyValue(request)
    .accept(MediaType.APPLICATION_JSON)
    .headers(if (includeBearerAuth) setAuthorisation(roles = roles) else noAuthorisation())
    .exchange()

  private fun searchPayStatusPeriods(
    latestStartDate: LocalDate,
    activeOnly: Boolean = true,
    prisonCode: String? = null,
    type: Any? = null,
    username: String = USERNAME,
    roles: List<String> = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_ORCHESTRATOR_API"),
    includeBearerAuth: Boolean = true,
  ) = webTestClient
    .get()
    .uri { uriBuilder ->
      uriBuilder
        .path("/pay-status-periods")
        .queryParam("latestStartDate", latestStartDate)
        .queryParam("activeOnly", activeOnly)
        .queryParamIfPresent("prisonCode", ofNullable(prisonCode))
        .queryParamIfPresent("type", ofNullable(type))
        .build()
    }
    .accept(MediaType.APPLICATION_JSON)
    .headers(if (includeBearerAuth) setAuthorisation(roles = roles) else noAuthorisation())
    .exchange()

  private fun updatePayStatusPeriod(
    id: UUID,
    request: UpdatePayStatusPeriodRequest,
    username: String = USERNAME,
    roles: List<String> = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI"),
    includeBearerAuth: Boolean = true,
  ) = webTestClient
    .patch()
    .uri("/pay-status-periods/$id")
    .bodyValue(request)
    .accept(MediaType.APPLICATION_JSON)
    .headers(if (includeBearerAuth) setAuthorisation(roles = roles) else noAuthorisation())
    .exchange()

  private fun deleteFuturePayStatusPeriod(
    id: UUID,
    username: String = USERNAME,
    roles: List<String> = listOf("ROLE_PRISONER_PAY__PRISONER_PAY_UI"),
    includeBearerAuth: Boolean = true,
  ) = webTestClient
    .delete()
    .uri("/pay-status-periods/$id")
    .accept(MediaType.APPLICATION_JSON)
    .headers(if (includeBearerAuth) setAuthorisation(roles = roles) else noAuthorisation())
    .exchange()
}
