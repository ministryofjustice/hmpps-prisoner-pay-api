package uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.SpecialPaymentDay
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.SpecialPaymentDayId
import java.time.LocalDate

@Repository
interface SpecialPaymentDayRepository : JpaRepository<SpecialPaymentDay, SpecialPaymentDayId> {
  @Modifying
  @Transactional(propagation = Propagation.MANDATORY)
  @Query(
    value = """
      insert into special_payment_day (prisoner_number, event_date)
      values (:prisonerNumber, :eventDate)
      on conflict (prisoner_number, event_date) do nothing
    """,
    nativeQuery = true,
  )
  fun claim(prisonerNumber: String, eventDate: LocalDate): Int
}
