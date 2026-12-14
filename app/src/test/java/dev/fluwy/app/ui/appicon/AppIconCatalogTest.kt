package dev.fluwy.app.ui.appicon

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconCatalogTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val aliases = Regex("""<activity-alias\s+android:name="\.icon\.(\w+)"[^>]*?android:enabled="(\w+)"[^>]*?android:icon="@mipmap/(\w+)"""")
        .findAll(manifest).associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }

    @Test
    fun `ids unicos e cerca de vinte icones`() {
        val ids = AppIconCatalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.size >= 20)
        assertEquals(AppIconCatalog.DEFAULT_ID, AppIconCatalog.byId("inexistente").id)
    }

    @Test
    fun `todo id tem activity-alias e so o classico vem ativo`() {
        AppIconCatalog.all.forEach { assertTrue("sem alias: ${it.id}", it.id in aliases) }
        assertEquals(AppIconCatalog.all.map { it.id }.toSet(), aliases.keys)
        aliases.forEach { (id, v) -> assertEquals(id, if (id == AppIconCatalog.DEFAULT_ID) "true" else "false", v.first) }
    }

    @Test
    fun `forma do catalogo e a mesma do vetor do launcher`() {
        AppIconCatalog.all.forEach { spec ->
            val mipmap = File("src/main/res/mipmap-anydpi-v26/${aliases.getValue(spec.id).second}.xml").readText()
            assertTrue(mipmap.contains("<monochrome"))
            val fg = Regex("""@drawable/(ic_launcher_fg\w*)""").find(mipmap)!!.groupValues[1]
            assertTrue("forma diferente em $fg", File("src/main/res/drawable/$fg.xml").readText().contains(spec.shape.path))
        }
    }
}
