package uk.gov.justice.digital.hmpps.prisonerpayapi.integration.job

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.IllegalTransactionStateException
import uk.gov.justice.digital.hmpps.prisonerpayapi.common.TimeSlot
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payRate
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.payStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.SpecialPaymentDayId
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PaymentRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.SpecialPaymentDayRepository
import uk.gov.justice.digital.hmpps.prisonerpayapi.service.payment.PaymentIssuer
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

class PaymentIdempotencyIntegrationTest : IntegrationTestBase() {
  @Autowired
  private lateinit var paymentRepository: PaymentRepository

  @Autowired
  private lateinit var specialPaymentDayRepository: SpecialPaymentDayRepository

  @Autowired
  private lateinit var issuer: PaymentIssuer

  @Autowired
  private lateinit var dataSource: DataSource

  @Autowired
  private lateinit var jdbc: JdbcTemplate

  private val date = LocalDate.of(2026, 1, 20)
  private val periods = listOf(payStatusPeriod(startDate = date, endDate = null))
  private val rates = mapOf(PayStatusType.LONG_TERM_SICK to payRate(rate = 60))

  private fun issue() = issuer.issueSpecialPayments("A1111AA", date, periods, rates)

  @Test
  fun `claim requires an existing transaction`() {
    assertThatThrownBy { specialPaymentDayRepository.claim("A1111AA", date) }
      .isInstanceOf(IllegalTransactionStateException::class.java)
    assertThat(jdbc.queryForObject("select count(*) from special_payment_day", Int::class.java)).isZero()
  }

  @Test
  fun `concurrent processing competes for the same day and creates only one payment set`() {
    val executor = Executors.newFixedThreadPool(2)
    try {
      dataSource.connection.use { connection ->
        connection.autoCommit = false
        val lockHolder = connection.createStatement().use { statement ->
          statement.executeQuery("select pg_backend_pid()").use { result ->
            result.next()
            result.getInt(1)
          }
        }
        connection.prepareStatement("insert into special_payment_day (prisoner_number, event_date) values (?, ?)").use {
          it.setString(1, "A1111AA")
          it.setObject(2, date)
          it.execute()
        }
        val first = executor.submit { issue() }
        val retired = listOf(payStatusPeriod(type = PayStatusType.RETIRED, startDate = date, endDate = null))
        val retirementRate = mapOf(PayStatusType.RETIRED to payRate(type = PayStatusType.RETIRED, rate = 100))
        val second = executor.submit { issuer.issueSpecialPayments("A1111AA", date, retired, retirementRate) }
        try {
          await().atMost(Duration.ofSeconds(10)).until {
            jdbc.queryForObject("select count(*) from pg_stat_activity where ? = any(pg_blocking_pids(pid))", Int::class.java, lockHolder)!! >= 2
          }
        } finally {
          connection.rollback()
        }
        first.get(10, TimeUnit.SECONDS)
        second.get(10, TimeUnit.SECONDS)
      }

      val slots = paymentRepository.findPayments("A1111AA", date).map { it.timeSlot }
      assertThat(slots == listOf(null) || slots.size == 2 && slots.toSet() == setOf(TimeSlot.AM, TimeSlot.PM)).isTrue()
    } finally {
      executor.shutdownNow()
    }
  }

  @Test
  fun `failure after first session rolls back both and retry creates both`() {
    jdbc.execute(
      """
      create function fail_pm_payment() returns trigger language plpgsql as ${'$'}${'$'}
      begin
        if new.time_slot = 'PM' then raise exception 'simulated failure'; end if;
        return new;
      end
      ${'$'}${'$'}
      """.trimIndent(),
    )
    try {
      jdbc.execute("create trigger fail_pm_payment before insert on payment for each row execute function fail_pm_payment()")
      assertThatThrownBy { issue() }.hasStackTraceContaining("simulated failure")
    } finally {
      jdbc.execute("drop trigger if exists fail_pm_payment on payment")
      jdbc.execute("drop function fail_pm_payment()")
    }
    assertThat(paymentRepository.findPayments("A1111AA", date)).isEmpty()
    assertThat(jdbc.queryForObject("select count(*) from special_payment_day", Int::class.java)).isZero()
    assertThat(specialPaymentDayRepository.findById(SpecialPaymentDayId("A1111AA", date))).isEmpty()

    issue()
    assertThat(paymentRepository.findPayments("A1111AA", date)).extracting("timeSlot")
      .containsExactlyInAnyOrder(TimeSlot.AM, TimeSlot.PM)
    assertThat(specialPaymentDayRepository.findById(SpecialPaymentDayId("A1111AA", date))).isPresent()
  }

  @Test
  fun `database rejects duplicate special sessions including daily payments`() {
    val insert = """
      insert into payment (prison_code, prisoner_number, event_date, time_slot, payment_type, payment_date_time, payment_amount, reference)
      values ('RSI', ?, ?, ?, ?, now(), 60, ?)
    """.trimIndent()
    jdbc.update(insert, "A1111AA", date, "AM", "LONG_TERM_SICK", "reference001")
    assertThatThrownBy { jdbc.update(insert, "A1111AA", date, "AM", "SHORT_TERM_SICK", "reference002") }
      .hasStackTraceContaining("payment__special_session_idx")

    jdbc.update(insert, "B2222BB", date, null, "RETIRED", "reference003")
    assertThatThrownBy { jdbc.update(insert, "B2222BB", date, null, "RETIRED", "reference004") }
      .hasStackTraceContaining("payment__special_session_idx")
  }
}
