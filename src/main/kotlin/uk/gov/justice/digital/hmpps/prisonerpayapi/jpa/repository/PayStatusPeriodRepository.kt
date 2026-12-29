package uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusPeriod
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PayStatusType
import java.time.LocalDate
import java.util.*

@Repository
interface PayStatusPeriodRepository : JpaRepository<PayStatusPeriod, UUID> {
  // A transaction-scoped lock also serializes creates when the prisoner has no existing rows.
  @Query(
    value = """
      select 1 from pg_advisory_xact_lock(
        hashtextextended(concat(:prisonCode, ':', :prisonerNumber, ':', :#{#type.name()}), 0)
      )
    """,
    nativeQuery = true,
  )
  fun lockPrisoner(prisonerNumber: String, prisonCode: String, type: PayStatusType): Int

  @Query(
    """
      select count(p) > 0 from PayStatusPeriod p
      where p.prisonerNumber = :prisonerNumber
      and p.prisonCode = :prisonCode
      and p.type = :type
      and (p.endDate is null or p.endDate >= :today)
    """,
  )
  fun existsUnendedPeriod(prisonerNumber: String, prisonCode: String, type: PayStatusType, today: LocalDate): Boolean

  @Query(
    """
      select distinct p.prisonerNumber from PayStatusPeriod p
      where p.prisonerNumber in :prisonerNumbers and p.type = :type
      and p.startDate <= :date and (p.endDate is null or p.endDate >= :date)
    """,
  )
  fun findPrisonerNumbersOnDate(prisonerNumbers: Collection<String>, type: PayStatusType, date: LocalDate): Set<String>

  @Query(
    """
    select psp from PayStatusPeriod psp 
    where psp.startDate <= :latestStartDate
    and (:prisonCode is null or psp.prisonCode = :prisonCode)
    and (:type is null or psp.type = :type)
    and (:activeOnly = false or psp.endDate is null or psp.endDate >= :today)
    order by psp.startDate
  """,
  )
  fun search(latestStartDate: LocalDate, activeOnly: Boolean, prisonCode: String? = null, today: LocalDate, type: PayStatusType? = null): List<PayStatusPeriod>

  @Query(
    """
      select psp from PayStatusPeriod psp 
      where psp.prisonCode = :prisonCode
      and psp.startDate <= :date
      and (psp.endDate is null or psp.endDate >= :date)
      order by psp.prisonerNumber
    """,
  )
  fun findByPrisonCodeAndDate(prisonCode: String, date: LocalDate): List<PayStatusPeriod>
}
