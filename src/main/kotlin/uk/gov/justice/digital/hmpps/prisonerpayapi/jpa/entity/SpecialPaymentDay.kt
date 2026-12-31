package uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity

import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import java.io.Serializable
import java.time.LocalDate

@Embeddable
data class SpecialPaymentDayId(
  val prisonerNumber: String,
  val eventDate: LocalDate,
) : Serializable

@Entity
class SpecialPaymentDay(
  @EmbeddedId
  val id: SpecialPaymentDayId,
)
