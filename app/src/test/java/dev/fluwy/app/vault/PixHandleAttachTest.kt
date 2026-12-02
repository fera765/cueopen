package dev.fluwy.app.vault

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PixHandleAttachTest {
    private val key = "123e4567-e12b-12d1-a456-426655440000"
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @After fun reset() { PixHandles.clock = System::currentTimeMillis; PixHandles.clearAll() }

    @Test fun bacenOfficialExample() {
        // Exemplo do Manual do BR Code (Bacen): CRC16-CCITT (0xFFFF, poli 0x1021) = 1D3D.
        val bacen = "00020126580014br.gov.bcb.pix0136123e4567-e12b-12d1-a456-4266554400005204000053039865802BR5913Fulano de Tal6008BRASILIA62070503***63041D3D"
        assertEquals("1D3D", PixRules.crc16(bacen.dropLast(4)))
        // Nosso payload = o do Bacen + "010212" (QR reutilizável), nome em maiúsculas; mesma estrutura TLV.
        val p = PixRules.payload(key, "Fulano de Tal", "Brasilia", 0, "***")
        val ours = p.replaceFirst("010212", "").dropLast(4)
        assertEquals(bacen.dropLast(4).replace("Fulano de Tal", "FULANO DE TAL"), ours)
        assertEquals(PixRules.crc16(p.dropLast(4)), p.takeLast(4))
    }

    @Test fun optionalFields() {
        val free = PixRules.payload(key, "Ana", "Sao Paulo", 0, "TX1")
        assertFalse(free.contains("5406"))
        val fixed = PixRules.payload(key, "Ana", "Sao Paulo", 1050, "TX1", "Pedido 7")
        assertTrue(fixed.contains("540510.50"))
        assertTrue(fixed.contains("0208PEDIDO 7"))
        assertTrue(fixed.contains("62070503TX1"))
    }

    @Test fun handleDoesNotExposeKeyAndIsPerSession() {
        val e = PixHandles.create("s1", "id1", "Loja", 2500, "", "TX")
        assertTrue(PixHandles.HANDLE.matches(e.handle))
        assertFalse(e.toString().contains(key))
        assertTrue(PixHandles.get("s1", e.handle).isSuccess)
        assertTrue(PixHandles.get("s2", e.handle).isFailure)
    }

    @Test fun handleExpires() {
        var now = 1_000L
        PixHandles.clock = { now }
        val e = PixHandles.create("s1", "id1", "Loja", 0, "", "TX")
        now += PixHandles.TTL_MS + 1
        val r = PixHandles.get("s1", e.handle)
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("expirou"))
    }

    @Test fun hubAttachBecomesDataUrlAndCaption() {
        val code = PixRules.payload(key, "Ana", "Rio", 990, "TX9")
        val a = obj("""{"api":"whatsapp_send_file","args":{"to":"5511","caption":"Segue","attach":"pix:abcdefghij","as":"both","confirmed":true}}""")
        val f = PixAttach.find(a)!!
        assertEquals("both", f.mode)
        var tmpCalled = false
        val r = PixAttach.rewrite("webapi_call", a, f, code, { PixQrImage.png(code) }, { tmpCalled = true; File("x") })
        val inner = r.args["args"]!!.jsonObject
        assertFalse(tmpCalled); assertNull(r.tempFile)
        assertTrue(inner["file"]!!.jsonPrimitive.content.startsWith("data:image/png;base64,"))
        assertEquals("Segue\n\n$code", inner["caption"]!!.jsonPrimitive.content)
        assertNull(inner["attach"]); assertEquals("true", inner["confirmed"]!!.jsonPrimitive.content)
    }

    @Test fun codeOnlyAndFileChannelWithTempCleanup() {
        val code = PixRules.payload(key, "Ana", "Rio", 0, "TX9")
        val c = obj("""{"text":"Oi","attach":"pix:abcdefghij","as":"code"}""")
        val rc = PixAttach.rewrite("uic_telegram_send", c, PixAttach.find(c)!!, code, { error("sem imagem") }, { error("sem arquivo") })
        assertEquals("Oi\n\n$code", rc.args["text"]!!.jsonPrimitive.content)

        val cache = java.nio.file.Files.createTempDirectory("pix").toFile()
        val i = obj("""{"to":"x@y.z","attach":"pix:abcdefghij","as":"image"}""")
        val ri = PixAttach.rewrite("mcp_gmail_send", i, PixAttach.find(i)!!, code, { PixQrImage.png(code) }) { PixAttach.writeTemp(cache, "pix:abcdefghij", it) }
        val f = ri.tempFile!!
        assertTrue(f.exists() && f.path.contains(PixAttach.TMP_DIR))
        assertEquals(f.absolutePath, ri.args["file_path"]!!.jsonPrimitive.content)
        assertFalse(ri.args.containsKey("text"))
        f.delete(); assertFalse(f.exists())
        PixAttach.writeTemp(cache, "pix:abcdefghij", byteArrayOf(1))
        PixAttach.cleanup(cache)
        assertFalse(File(cache, PixAttach.TMP_DIR).exists())
    }

    @Test fun noAttachIsIgnoredAndMaskWorks() {
        assertNull(PixAttach.find(JsonObject(emptyMap())))
        assertNull(PixAttach.find(obj("""{"attach":"/root/workspace/a.png"}""")))
        val code = PixRules.payload(key, "Ana", "Rio", 0, "TX9")
        assertEquals("enviado: ‹pix:abcdefghij›", PixAttach.mask("enviado: $code", code, "pix:abcdefghij"))
    }

    @Test fun pngDecodesBackToCode() {
        val code = PixRules.payload(key, "Ana", "Rio", 1234, "TX9")
        // Decodifica o PNG (cinza 8 bits, filtro 0) sem ImageIO, que não existe no classpath Android.
        val png = PixQrImage.png(code)
        val buf = java.nio.ByteBuffer.wrap(png); buf.position(8)
        var w = 0; var h = 0; val idat = java.io.ByteArrayOutputStream()
        while (buf.remaining() > 0) {
            val len = buf.int; val type = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val data = ByteArray(len).also { buf.get(it) }; buf.int
            if (type == "IHDR") { val d = java.nio.ByteBuffer.wrap(data); w = d.int; h = d.int }
            if (type == "IDAT") idat.write(data)
        }
        val raw = java.util.zip.InflaterInputStream(idat.toByteArray().inputStream()).readBytes()
        val px = IntArray(w * h) { i -> val g = raw[(i / w) * (w + 1) + 1 + i % w].toInt() and 255; (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
        val bmp = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px)))
        assertEquals(code, QRCodeReader().decode(bmp).text)
    }
}
