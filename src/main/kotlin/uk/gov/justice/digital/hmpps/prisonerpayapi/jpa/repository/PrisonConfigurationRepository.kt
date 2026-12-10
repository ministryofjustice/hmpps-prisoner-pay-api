package uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PrisonConfiguration

interface PrisonConfigurationRepository : JpaRepository<PrisonConfiguration, String> {
  fun findByRetirementActiveTrueOrderByPrisonId(): List<PrisonConfiguration>

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from PrisonConfiguration p order by p.prisonId")
  fun lockConfigurations(): List<PrisonConfiguration>
}
