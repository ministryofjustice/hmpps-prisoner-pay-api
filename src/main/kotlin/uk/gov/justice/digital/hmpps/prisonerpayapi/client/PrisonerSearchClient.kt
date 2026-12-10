package uk.gov.justice.digital.hmpps.prisonerpayapi.client

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import reactor.util.context.Context
import java.time.Duration
import java.time.LocalDate

@Service
class PrisonerSearchClient(
  @Qualifier("prisonerSearchApiWebClient") private val prisonerSearchApiWebClient: WebClient,
  retryApiService: RetryApiService,
  @Value($$"${api.timeout:20s}") private val timeout: Duration,
  @Value($$"${prisoner-search.api.retry.max-retries:2}") maxRetryAttempts: Long = 2,
  @Value($$"${prisoner-search.api.retry.backoff-millis:250}") backoffMillis: Long = 250,
) {
  private val backoffSpec = retryApiService.getBackoffSpec(maxRetryAttempts, backoffMillis)

  fun findPrisoners(prisonId: String, toDateOfBirth: LocalDate): List<RetirementPrisoner> {
    val prisoners = mutableListOf<RetirementPrisoner>()
    var page = 0
    do {
      val response = checkNotNull(
        prisonerSearchApiWebClient.get().uri {
          it.path("/prison/{prisonId}/prisoners")
            .queryParam("toDob", toDateOfBirth)
            .queryParam("responseFields", "prisonerNumber,dateOfBirth,prisonId")
            .queryParam("sort", "prisonerNumber,asc")
            .queryParam("size", 10000)
            .queryParam("page", page)
            .build(prisonId)
        }.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
          .retrieve()
          .bodyToMono(PrisonerSearchPage::class.java)
          .retryWhen(backoffSpec.withRetryContext(Context.of("api", "prisoner-search-api", "path", "/prison/{prisonId}/prisoners")))
          .block(timeout),
      ) { "Empty Prisoner Search response for prison $prisonId" }
      check(response.last || response.content.isNotEmpty()) { "Empty non-final Prisoner Search page for prison $prisonId" }
      response.content.forEach {
        check(it.prisonerNumber.matches(Regex("[A-Z][0-9]{4}[A-Z]{2}")) && it.prisonId == prisonId && it.dateOfBirth <= toDateOfBirth) {
          "Prisoner Search returned an invalid retirement candidate for prison $prisonId"
        }
      }
      prisoners.addAll(response.content)
      page++
    } while (!response.last)
    return prisoners.distinctBy { it.prisonerNumber }
  }
}

data class RetirementPrisoner(val prisonerNumber: String, val dateOfBirth: LocalDate, val prisonId: String)
data class PrisonerSearchPage(val content: List<RetirementPrisoner>, val last: Boolean)
