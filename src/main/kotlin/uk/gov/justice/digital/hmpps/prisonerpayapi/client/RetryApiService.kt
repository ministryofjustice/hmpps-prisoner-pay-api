package uk.gov.justice.digital.hmpps.prisonerpayapi.client

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientRequestException
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.util.retry.Retry
import reactor.util.retry.RetryBackoffSpec
import java.time.Duration

@Service
class RetryApiService {
  fun getBackoffSpec(maxRetryAttempts: Long, backoffMillis: Long): RetryBackoffSpec {
    require(maxRetryAttempts >= 0 && backoffMillis > 0) { "Retry attempts must be non-negative and backoff must be positive" }
    return Retry.backoff(maxRetryAttempts, Duration.ofMillis(backoffMillis))
      .filter { it is WebClientRequestException || it.cause is WebClientRequestException || it is WebClientResponseException.BadGateway }
      .doBeforeRetry { log.debug("Retrying API call, attempt {}, context {}", it.totalRetries() + 1, it.retryContextView()) }
      .onRetryExhaustedThrow { _, signal -> signal.failure() }
  }

  companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
  }
}
