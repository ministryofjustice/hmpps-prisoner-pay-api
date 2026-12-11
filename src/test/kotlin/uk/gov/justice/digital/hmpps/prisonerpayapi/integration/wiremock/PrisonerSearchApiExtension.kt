package uk.gov.justice.digital.hmpps.prisonerpayapi.integration.wiremock

import com.github.tomakehurst.wiremock.WireMockServer
import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext

class PrisonerSearchApiExtension :
  BeforeAllCallback,
  BeforeEachCallback {
  companion object {
    @JvmField
    val prisonerSearch = WireMockServer(0).apply { start() }
  }

  override fun beforeAll(context: ExtensionContext) {
    context.root.getStore(ExtensionContext.Namespace.GLOBAL).computeIfAbsent(
      PrisonerSearchApiExtension::class.java,
      { AutoCloseable { prisonerSearch.stop() } },
      AutoCloseable::class.java,
    )
  }

  override fun beforeEach(context: ExtensionContext) {
    prisonerSearch.resetAll()
  }
}
