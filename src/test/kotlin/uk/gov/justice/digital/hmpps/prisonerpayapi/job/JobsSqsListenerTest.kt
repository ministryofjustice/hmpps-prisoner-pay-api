package uk.gov.justice.digital.hmpps.prisonerpayapi.job

import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonerpayapi.helper.UUID1
import java.time.LocalDateTime

class JobsSqsListenerTest {
  val makePaymentsJobHandler: MakePaymentsJobHandler = mock()
  val retirePrisonersJobHandler: RetirePrisonersJobHandler = mock()
  val mapper = jacksonObjectMapper().registerModule(JavaTimeModule())
  val listener = JobsSqsListener(makePaymentsJobHandler, retirePrisonersJobHandler, mapper)

  @Test
  fun `should handle MAKE_PAYMENTS event`() {
    val now = LocalDateTime.now()

    val rawMessage = """
      {
        "jobBatchId": "$UUID1",
        "jobStartDateTime": "$now",
        "eventType": "MAKE_PAYMENTS",
        "messageAttributes": {
          "prisonCode": "RSI"
        }
      }
    """

    listener.onMessage(rawMessage)

    verify(makePaymentsJobHandler).handleEvent(UUID1, now, "RSI")
  }

  @Test
  fun `should handle RETIRE_PRISONERS event`() {
    val now = LocalDateTime.now()
    val rawMessage = """
      {
        "jobBatchId": "$UUID1",
        "jobStartDateTime": "$now",
        "eventType": "RETIRE_PRISONERS",
        "messageAttributes": { "prisonCode": "RSI" }
      }
    """

    listener.onMessage(rawMessage)

    verify(retirePrisonersJobHandler).handleEvent(UUID1, now, "RSI")
  }

  @Test
  fun `propagates retirement processing failures to the queue listener`() {
    val now = LocalDateTime.now()
    val rawMessage = """
      {
        "jobBatchId": "$UUID1",
        "jobStartDateTime": "$now",
        "eventType": "RETIRE_PRISONERS",
        "messageAttributes": { "prisonCode": "RSI" }
      }
    """
    whenever(retirePrisonersJobHandler.handleEvent(UUID1, now, "RSI")).thenThrow(IllegalStateException("Search unavailable"))

    assertThatThrownBy { listener.onMessage(rawMessage) }.hasMessage("Search unavailable")
  }
}
