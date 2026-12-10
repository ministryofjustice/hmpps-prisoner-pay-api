package uk.gov.justice.digital.hmpps.prisonerpayapi.service.payrate.rules

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.updatePayRateRequest
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import java.time.LocalDate

class RetiredPayRateRulesTest {
  private val rules = RetiredPayRateRules()
  private val today = LocalDate.of(2026, 12, 10)
  private val existing = payRate(type = PayStatusType.RETIRED, startDate = today)

  @Test
  fun `identifies retirement pay type`() {
    assertThat(rules.payType()).isEqualTo(PayStatusType.RETIRED)
  }

  @ParameterizedTest
  @ValueSource(ints = [65, 66, 325])
  fun `accepts at least 65 pence per day`(rate: Int) {
    assertThatCode { rules.validateUpdateRequest(existing, updatePayRateRequest(startDate = today, rate = rate), today) }.doesNotThrowAnyException()
  }

  @ParameterizedTest
  @ValueSource(ints = [64, 0, -1])
  fun `rejects rates below the daily policy minimum`(rate: Int) {
    assertThatThrownBy { rules.validateUpdateRequest(existing, updatePayRateRequest(startDate = today, rate = rate), today) }
      .isInstanceOf(IllegalArgumentException::class.java)
      .hasMessage("Retirement pay rate must be at least 65 pence per day")
  }

  @Test
  fun `uses common effective date and delete rules`() {
    assertThatCode { rules.validateUpdateRequest(existing, updatePayRateRequest(startDate = today.plusDays(1), rate = 65), today) }.doesNotThrowAnyException()
    assertThatThrownBy { rules.validateUpdateRequest(existing, updatePayRateRequest(startDate = today.minusDays(1), rate = 65), today) }
      .hasMessage("Pay rate start date must not be in the past")
    assertThatThrownBy { rules.validateUpdateRequest(payRate(type = PayStatusType.RETIRED, startDate = today.plusDays(1)), updatePayRateRequest(startDate = today, rate = 65), today) }
      .hasMessage("Future pay rate must be cancelled before updating")
    assertThatCode { rules.validateDeleteRequest(payRate(type = PayStatusType.RETIRED, startDate = today.plusDays(1)), today) }.doesNotThrowAnyException()
    assertThatThrownBy { rules.validateDeleteRequest(existing, today) }.hasMessage("Cannot delete a pay rate with a start date in the past or today")
  }
}
