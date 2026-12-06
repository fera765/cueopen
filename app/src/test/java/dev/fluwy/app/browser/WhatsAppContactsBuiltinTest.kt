package dev.fluwy.app.browser

import dev.fluwy.app.data.WebApi
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** whatsapp_contacts: builtin lista contatos salvos com query/limit/offset no formato {count,total,results}. */
class WhatsAppContactsBuiltinTest {
    private val all = Json { ignoreUnknownKeys = true }.decodeFromString<List<WebApi>>(
        listOf("src/main/assets/webapi/builtins.json", "app/src/main/assets/webapi/builtins.json").map(::File).first { it.isFile }.readText())
    private val api = all.single { it.slug == "whatsapp_contacts" }

    @Test fun followsWhatsAppBuiltinPattern() {
        assertTrue(api.builtin)
        assertEquals("https://web.whatsapp.com/", api.urlTemplate)
        assertTrue(api.code.startsWith("await api.waReady(40000, args);"))
        assertEquals(listOf("query", "limit", "offset"), api.params.map { it.name })
        assertTrue(api.params.none { it.required })
        listOf("count", "total", "results", "push_name", "number", "is_business", "is_my_contact", "jid", "2000", "NFD")
            .forEach { assertTrue(it, api.code.contains(it)) }
    }
}
