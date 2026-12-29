package uk.gov.justice.digital.hmpps.prisonerpayapi.service

import jakarta.persistence.EntityNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.UUID1
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.createPayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.today
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PayStatusPeriodRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.mapping.toModel
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.paystatusperiod.PayStatusPeriodRules
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.paystatusperiod.PayStatusPeriodRulesRegistry
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.paystatusperiod.rules.LongTermSickPayStatusPeriodRules
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.paystatusperiod.rules.RetiredPayStatusPeriodRules
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.paystatusperiod.rules.ShortTermSickPayStatusPeriodRules
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.*

class PayStatusPeriodServiceTest {
  val authenticationHolder: HmppsAuthenticationHolder = mock()
  val repository: PayStatusPeriodRepository = mock()
  val updateService: PayStatusPeriodUpdateService = mock()
  val clock: Clock = Clock.fixed(Instant.parse("2025-07-23T12:34:56Z"), ZoneId.of("Europe/London"))

  val rules: PayStatusPeriodRules = mock()
  val rulesRegistry: PayStatusPeriodRulesRegistry = mock()

  val payStatusPeriodService = PayStatusPeriodService(authenticationHolder, repository, updateService, clock, rulesRegistry)

  val captor = argumentCaptor<PayStatusPeriod>()
  val today = LocalDate.now(clock)

  @BeforeEach
  fun setUp() {
    whenever(authenticationHolder.username).thenReturn("BLOGGSJ")
    PayStatusType.entries.forEach { whenever(rulesRegistry.rulesFor(it)).thenReturn(rules) }
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should save pay status period with start date of today`(type: PayStatusType) {
    val request = createPayStatusPeriodRequest(type = type, startDate = today, endDate = today.plusDays(28))

    val newEntity = payStatusPeriod(
      id = null,
      prisonCode = request.prisonCode,
      prisonerNumber = request.prisonerNumber,
      type = request.type,
      startDate = request.startDate,
      endDate = request.endDate,
      createdBy = "BLOGGSJ",
      createdDateTime = LocalDateTime.now(clock),
    )

    val savedEntity = payStatusPeriod(
      id = UUID.randomUUID(),
      prisonCode = newEntity.prisonCode,
      prisonerNumber = newEntity.prisonerNumber,
      type = newEntity.type,
      startDate = newEntity.startDate,
      endDate = newEntity.endDate,
      createdBy = newEntity.createdBy,
      createdDateTime = newEntity.createdDateTime,
    )

    whenever(repository.save(any<PayStatusPeriod>())).thenReturn(savedEntity)

    val result = payStatusPeriodService.create(request)

    assertThat(result).isEqualTo(savedEntity.toModel())

    inOrder(repository, rulesRegistry, rules) {
      verify(rulesRegistry).rulesFor(request.type)
      verify(rules).validateCreateRequest(request, today)
      verify(repository).lockPrisoner(request.prisonerNumber, request.prisonCode, request.type)
      verify(repository).existsUnendedPeriod(request.prisonerNumber, request.prisonCode, request.type, today)
      verify(repository).save(any())
    }

    verify(repository).save(captor.capture())

    assertThat(captor.firstValue).usingRecursiveComparison().isEqualTo(newEntity)
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should not save while the prisoner has an unended period of the same type in the same prison`(type: PayStatusType) {
    val request = createPayStatusPeriodRequest(type = type, startDate = today.plusDays(10), endDate = null)
    whenever(repository.existsUnendedPeriod(request.prisonerNumber, request.prisonCode, request.type, today)).thenReturn(true)

    assertThatThrownBy { payStatusPeriodService.create(request) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Cannot create a pay status period while the prisoner has an unended pay status period of the same type in this prison")

    verify(repository, never()).save(any())
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should not save when the selected strategy rejects create`(type: PayStatusType) {
    val request = createPayStatusPeriodRequest(type = type)
    doThrow(IllegalArgumentException("Create rejected by strategy"))
      .whenever(rules).validateCreateRequest(request, today)

    assertThatThrownBy { payStatusPeriodService.create(request) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Create rejected by strategy")

    verify(rules).validateCreateRequest(request, today)
    verify(repository, never()).save(any())
  }

  @Test
  fun `should save a pay status period with a start date in the future`() {
    val request = createPayStatusPeriodRequest(
      startDate = LocalDate.now(clock).plusDays(1),
      endDate = LocalDate.now(clock).plusMonths(1),
    )

    val savedEntity = payStatusPeriod(
      startDate = request.startDate,
      endDate = request.endDate,
    )

    whenever(repository.save(any<PayStatusPeriod>())).thenReturn(savedEntity)

    val result = payStatusPeriodService.create(request)

    assertThat(result).isEqualTo(savedEntity.toModel())
    verify(rules).validateCreateRequest(request, today)
    verify(repository).save(any())
  }

  @Test
  fun `should retrieve pay status periods`() {
    val expectedEntities = listOf(
      payStatusPeriod(
        id = UUID.randomUUID(),
        prisonerNumber = "A1111AA",
        startDate = LocalDate.of(2025, 7, 23),
        endDate = LocalDate.of(2025, 11, 1),
        createdBy = "BLOGGSJ",
        createdDateTime = LocalDateTime.now(clock),
      ),
      payStatusPeriod(
        id = UUID.randomUUID(),
        prisonerNumber = "B2222BB",
        startDate = LocalDate.of(2025, 4, 13),
        createdBy = "SMITHK",
        createdDateTime = LocalDateTime.now(clock),
      ),
    )

    whenever(repository.search(any(), any(), any(), any(), anyOrNull())).thenReturn(expectedEntities)

    val results = payStatusPeriodService.search(LocalDate.of(2025, 7, 23), true, "RSI")

    verify(repository).search(LocalDate.of(2025, 7, 23), true, "RSI", LocalDate.of(2025, 7, 23), null)

    assertThat(results).usingRecursiveComparison().isEqualTo(expectedEntities.map { it.toModel() })
  }

  @Test
  fun `should retrieve pay status periods of a specific type`() {
    val expectedEntities = listOf(
      payStatusPeriod(
        type = PayStatusType.SHORT_TERM_SICK,
        startDate = LocalDate.of(2025, 7, 23),
        endDate = LocalDate.of(2025, 8, 1),
        createdBy = "BLOGGSJ",
      ),
    )

    whenever(repository.search(any(), any(), any(), any(), any())).thenReturn(expectedEntities)

    val results = payStatusPeriodService.search(LocalDate.of(2025, 7, 23), true, "RSI", PayStatusType.SHORT_TERM_SICK)

    verify(repository).search(LocalDate.of(2025, 7, 23), true, "RSI", LocalDate.of(2025, 7, 23), PayStatusType.SHORT_TERM_SICK)

    assertThat(results).usingRecursiveComparison().isEqualTo(expectedEntities.map { it.toModel() })
  }

  @Test
  fun `should retrieve retired pay status periods for the retirement list`() {
    val expectedEntities = listOf(
      payStatusPeriod(type = PayStatusType.RETIRED, startDate = LocalDate.of(2025, 7, 20), endDate = null),
      payStatusPeriod(type = PayStatusType.RETIRED, startDate = LocalDate.of(2025, 7, 25), endDate = null),
    )

    whenever(repository.search(any(), any(), any(), any(), any())).thenReturn(expectedEntities)

    val results = payStatusPeriodService.search(LocalDate.of(2025, 7, 25), true, "RSI", PayStatusType.RETIRED)

    verify(repository).search(LocalDate.of(2025, 7, 25), true, "RSI", LocalDate.of(2025, 7, 23), PayStatusType.RETIRED)

    assertThat(results).usingRecursiveComparison().isEqualTo(expectedEntities.map { it.toModel() })
  }

  @Test
  fun `should update a pay status period`() {
    val id = UUID1

    val request = UpdatePayStatusPeriodRequest(
      endDate = today().plusDays(10),
    )

    val entity = payStatusPeriod()

    whenever(updateService.update(id, request)).thenReturn(entity.toModel())

    val result = payStatusPeriodService.update(id, request)

    assertThat(result).isEqualTo(entity.toModel())
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should delete a future pay status period`(type: PayStatusType) {
    val futurePayStatusPeriod = payStatusPeriod(
      type = type,
      startDate = LocalDate.now(clock).plusDays(10),
      endDate = LocalDate.now(clock).plusMonths(1),
    )

    whenever(repository.findById(UUID1)).thenReturn(Optional.of(futurePayStatusPeriod))

    payStatusPeriodService.delete(UUID1)

    inOrder(repository, rulesRegistry, rules) {
      verify(repository).findById(UUID1)
      verify(rulesRegistry).rulesFor(futurePayStatusPeriod.type)
      verify(rules).validateDeleteRequest(futurePayStatusPeriod, today)
      verify(repository).delete(futurePayStatusPeriod)
    }
  }

  @ParameterizedTest
  @EnumSource(PayStatusType::class)
  fun `should not delete when the selected strategy rejects delete`(type: PayStatusType) {
    val existing = payStatusPeriod(type = type, startDate = LocalDate.now(clock))

    whenever(repository.findById(UUID1)).thenReturn(Optional.of(existing))
    doThrow(IllegalArgumentException("Delete rejected by strategy"))
      .whenever(rules).validateDeleteRequest(existing, today)

    assertThatThrownBy { payStatusPeriodService.delete(UUID1) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Delete rejected by strategy")

    verify(rules).validateDeleteRequest(existing, today)
    verify(repository, never()).delete(any())
  }

  @Test
  fun `should throw an exception if the pay status period does not exist`() {
    whenever(repository.findById(UUID1)).thenReturn(Optional.empty())

    assertThatThrownBy { payStatusPeriodService.delete(UUID1) }
      .isInstanceOf(EntityNotFoundException::class.java)
      .hasMessage("Pay Status Period $UUID1 not found")
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = PayStatusType::class, names = ["LONG_TERM_SICK", "SHORT_TERM_SICK", "RETIRED"])
  fun `should delete a period starting tomorrow using its real rules`(type: PayStatusType) {
    val existing = payStatusPeriod(type = type, startDate = today.plusDays(1), endDate = null)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(existing))
    whenever(rulesRegistry.rulesFor(type)).thenReturn(realRulesFor(type))

    payStatusPeriodService.delete(UUID1)

    inOrder(repository, rulesRegistry) {
      verify(repository).findById(UUID1)
      verify(rulesRegistry).rulesFor(type)
      verify(repository).delete(existing)
    }
  }

  @ParameterizedTest
  @CsvSource(
    "LONG_TERM_SICK, -1",
    "LONG_TERM_SICK, 0",
    "SHORT_TERM_SICK, -1",
    "SHORT_TERM_SICK, 0",
    "RETIRED, -1",
    "RETIRED, 0",
  )
  fun `should not delete a past or current period using its real rules`(type: PayStatusType, startOffset: Long) {
    val existing = payStatusPeriod(type = type, startDate = today.plusDays(startOffset), endDate = null)
    whenever(repository.findById(UUID1)).thenReturn(Optional.of(existing))
    whenever(rulesRegistry.rulesFor(type)).thenReturn(realRulesFor(type))

    assertThatThrownBy { payStatusPeriodService.delete(UUID1) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Cannot delete a pay status period with a start date in the past or today")

    verify(rulesRegistry).rulesFor(type)
    verify(repository, never()).delete(any())
    assertThat(existing.startDate).isEqualTo(today.plusDays(startOffset))
    assertThat(existing.endDate).isNull()
  }

  private fun realRulesFor(type: PayStatusType): PayStatusPeriodRules = when (type) {
    PayStatusType.LONG_TERM_SICK -> LongTermSickPayStatusPeriodRules()
    PayStatusType.SHORT_TERM_SICK -> ShortTermSickPayStatusPeriodRules()
    PayStatusType.RETIRED -> RetiredPayStatusPeriodRules()
  }
}
