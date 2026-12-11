package uk.gov.justice.digital.hmpps.prisonerpayapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.entity.PrisonConfiguration
import uk.gov.justice.digital.hmpps.prisonerpayapi.jpa.repository.PrisonConfigurationRepository

class PrisonConfigurationIntegrationTest : IntegrationTestBase() {
  @Autowired
  private lateinit var prisons: PrisonConfigurationRepository

  @Test
  fun `finds retirement active prisons in prison id order`() {
    prisons.saveAll(
      listOf(
        PrisonConfiguration("RSI", retirementActive = false),
        PrisonConfiguration("NMI", retirementActive = false),
        PrisonConfiguration("BCI", retirementActive = false),
      ),
    )
    assertThat(prisons.findByRetirementActiveTrueOrderByPrisonId()).isEmpty()

    prisons.saveAll(listOf(PrisonConfiguration("RSI", retirementActive = true), PrisonConfiguration("NMI", retirementActive = true)))

    assertThat(prisons.findByRetirementActiveTrueOrderByPrisonId().map { it.prisonId }).containsExactly("NMI", "RSI")
  }
}
