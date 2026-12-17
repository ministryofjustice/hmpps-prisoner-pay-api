package uk.gov.justice.digital.hmpps.prisonerpayapi.service.paystatusperiod.rules

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request.UpdatePayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.createPayStatusPeriodRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import java.time.LocalDate

class RetiredPayStatusPeriodRulesTest {
  private val rules = RetiredPayStatusPeriodRules()
  private val today = LocalDate.of(2026, 12, 7)

  @Test
  fun `retirement uses shared period rules without a maximum duration`() {
    assertThat(rules.payType()).isEqualTo(PayStatusType.RETIRED)
    assertThatCode {
      rules.validateCreateRequest(createPayStatusPeriodRequest(type = PayStatusType.RETIRED, startDate = today, endDate = null), today)
      rules.validateCreateRequest(createPayStatusPeriodRequest(type = PayStatusType.RETIRED, startDate = today, endDate = today.plusYears(20)), today)
      rules.validateDeleteRequest(payStatusPeriod(type = PayStatusType.RETIRED, startDate = today.plusDays(1), endDate = null), today)
    }.doesNotThrowAnyException()
  }

  @Test
  fun `retirement rejects past start dates and invalid end dates`() {
    assertThatThrownBy {
      rules.validateCreateRequest(createPayStatusPeriodRequest(type = PayStatusType.RETIRED, startDate = today.minusDays(1), endDate = null), today)
    }.hasMessage("The start date must not be in the past")
    assertThatThrownBy {
      rules.validateCreateRequest(createPayStatusPeriodRequest(type = PayStatusType.RETIRED, startDate = today.plusDays(1), endDate = today), today)
    }.hasMessage("The end date must not be before the start date")
  }

  @Test
  fun `retirement rejects changes to expired periods and deletion of started periods`() {
    val expiredPeriod = payStatusPeriod(type = PayStatusType.RETIRED, startDate = today.minusDays(2), endDate = today.minusDays(1))
    listOf(UpdatePayStatusPeriodRequest(removeEndDate = true), UpdatePayStatusPeriodRequest(endDate = today.plusDays(1)))
      .forEach { request ->
        assertThatThrownBy {
          rules.validateUpdateRequest(expiredPeriod, request, today)
        }.hasMessage("Cannot update an expired pay status period")
      }

    assertThatThrownBy {
      rules.validateDeleteRequest(payStatusPeriod(type = PayStatusType.RETIRED, startDate = today, endDate = null), today)
    }.hasMessage("Cannot delete a pay status period with a start date in the past or today")
  }

  @Test
  fun `retirement allows changing an active period end date without a maximum duration`() {
    val activePeriod = payStatusPeriod(type = PayStatusType.RETIRED, startDate = today.minusDays(10), endDate = today.plusDays(5))
    val newEndDate = today.plusYears(20)

    assertThatCode {
      rules.validateUpdateRequest(activePeriod, UpdatePayStatusPeriodRequest(endDate = newEndDate), today)
    }.doesNotThrowAnyException()
  }

  @Test
  fun `retirement end date can be changed on its final active day`() {
    val periodEndingToday = payStatusPeriod(type = PayStatusType.RETIRED, startDate = today.minusDays(10), endDate = today)

    assertThatCode {
      rules.validateUpdateRequest(periodEndingToday, UpdatePayStatusPeriodRequest(endDate = today.plusDays(1)), today)
    }.doesNotThrowAnyException()
  }
}
