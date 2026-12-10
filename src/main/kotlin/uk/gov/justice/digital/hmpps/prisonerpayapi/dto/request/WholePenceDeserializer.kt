package uk.gov.justice.digital.hmpps.prisonerpayapi.dto.request

import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer

class WholePenceDeserializer : ValueDeserializer<Int>() {
  override fun deserialize(parser: JsonParser, context: DeserializationContext): Int {
    if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
      return context.reportInputMismatch(Int::class.java, "Pay rate must be a whole number of pence")
    }
    return parser.intValue
  }
}
