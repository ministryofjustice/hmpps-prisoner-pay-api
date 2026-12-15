package uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request

import com.fasterxml.jackson.annotation.JsonFormat
import io.swagger.v3.oas.annotations.media.Schema
import tools.jackson.databind.annotation.JsonDeserialize
import java.time.LocalDate

@Schema(description = "The update or create pay rate request")
data class UpdatePayRateRequest(
  @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "uuuu-MM-dd")
  @Schema(description = "The start date", example = "2025-01-01")
  val startDate: LocalDate,

  @Schema(description = "The pay rate in whole pence: per day for RETIRED, per session for sick pay", example = "99")
  @param:JsonDeserialize(using = WholePenceDeserializer::class)
  val rate: Int,
)
