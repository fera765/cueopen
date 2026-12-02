package dev.fluwy.app.vault

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** QR do Pix como PNG em memória (ZXing + codificador PNG puro, sem Bitmap e sem rede). */
object PixQrImage {
    fun png(code: String, scale: Int = 8, margin: Int = 4): ByteArray {
        val m = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
        val n = (m.width + margin * 2) * scale
        val raw = ByteArrayOutputStream()
        for (y in 0 until n) {
            raw.write(0)
            val my = y / scale - margin
            for (x in 0 until n) {
                val mx = x / scale - margin
                val dark = mx in 0 until m.width && my in 0 until m.height && m.get(mx, my)
                raw.write(if (dark) 0 else 255)
            }
        }
        val idat = ByteArrayOutputStream().also { DeflaterOutputStream(it).use { d -> d.write(raw.toByteArray()) } }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        val ihdr = ByteArrayOutputStream().apply { int(n); int(n); write(8); write(0); write(0); write(0); write(0) }.toByteArray()
        chunk(out, "IHDR", ihdr); chunk(out, "IDAT", idat); chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.int(v: Int) { write(v ushr 24); write(v ushr 16 and 255); write(v ushr 8 and 255); write(v and 255) }
    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        out.int(data.size)
        val td = type.toByteArray(Charsets.US_ASCII) + data
        out.write(td)
        out.int(CRC32().apply { update(td) }.value.toInt())
    }
}
