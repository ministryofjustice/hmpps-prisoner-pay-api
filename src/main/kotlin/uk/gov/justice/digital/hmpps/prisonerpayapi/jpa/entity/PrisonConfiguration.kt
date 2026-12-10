package uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity

import jakarta.persistence.Entity
import jakarta.persistence.Id

@Entity
class PrisonConfiguration(
  @Id
  val prisonId: String,
  val retirementActive: Boolean,
)
