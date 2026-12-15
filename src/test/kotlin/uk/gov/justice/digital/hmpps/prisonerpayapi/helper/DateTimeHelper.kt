package uk.gov.justice.digital.hmpps.prisonerpayapi.helper

import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

fun today(): LocalDate = LocalDate.now(ZoneId.of("Europe/London"))
fun today(clock: Clock): LocalDate = LocalDate.now(clock)
fun yesterday(): LocalDate = today().minusDays(1)
fun yesterday(clock: Clock): LocalDate = today(clock).minusDays(1)
fun tomorrow(): LocalDate = today().plusDays(1)
