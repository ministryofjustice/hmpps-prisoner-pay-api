package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager

class RetirementPayRateMigrationTest {
  @Test
  fun `migration seeds one retirement rate for each configured prison`() {
    PostgreSQLContainer<Nothing>("postgres:18").use { db ->
      db.start()
      Flyway.configure().dataSource(db.jdbcUrl, db.username, db.password).locations("classpath:db/migrations/common").load().migrate()
      DriverManager.getConnection(db.jdbcUrl, db.username, db.password).use { connection ->
        connection.createStatement().use { statement ->
          statement.executeQuery(
            """
            select count(*), count(distinct p.prison_id),
              count(*) filter (where r.start_date = date '2026-12-10' and r.rate = 65 and r.created_by = 'PRISONER_PAY_API')
            from prison_configuration p left join pay_rate r on r.prison_code = p.prison_id and r.type = 'RETIRED'
            """.trimIndent(),
          ).use { result ->
            assertThat(result.next()).isTrue()
            assertThat(result.getInt(1)).isEqualTo(125)
            assertThat(result.getInt(2)).isEqualTo(125)
            assertThat(result.getInt(3)).isEqualTo(125)
          }
        }
      }
    }
  }
}
