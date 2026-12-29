package app.desket.pocket

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.common.PerspectiveTransform
import com.google.zxing.common.reedsolomon.GenericGF
import com.google.zxing.common.reedsolomon.ReedSolomonEncoder
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesketBoundCodeTest {
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val fingerprintBytes = ByteArray(32) { it.toByte() }
    private val tokenBytes = ByteArray(32) { (255 - it).toByte() }
    private val fingerprint = encoder.encodeToString(fingerprintBytes)
    private val token = encoder.encodeToString(tokenBytes)
    private val inviteV1 = "100.80.1.4:39761#$fingerprint.$token"
    private val inviteV2 = "192.168.1.5:39761,100.80.1.4:39761#$fingerprint.$token"

    private val codeV1 = ("d1645001049b51" + (0..31).joinToString("") { "%02x".format(it) } +
        (255 downTo 224).joinToString("") { "%02x".format(it) } +
        "b22848d814410333863adaaae1893bd1276d06efa29ee700dc01caee6df8761584f8")
        .chunked(2).map { it.toInt(16) }.toIntArray()

    private val codeV2: IntArray = IntArray(105).apply {
        val raw = ByteArray(79)
        raw[0] = 0xd2.toByte()
        byteArrayOf(192.toByte(), 168.toByte(), 1, 5).copyInto(raw, 1)
        byteArrayOf(100, 80, 1, 4).copyInto(raw, 5)
        raw[9] = (39761 shr 8).toByte()
        raw[10] = (39761 and 0xff).toByte()
        fingerprintBytes.copyInto(raw, 11)
        tokenBytes.copyInto(raw, 43)
        val crc = CRC32().apply { update(raw, 0, 75) }.value.toInt()
        ByteBuffer.wrap(raw).putInt(75, crc)
        for (i in 0 until 79) this[i] = raw[i].toInt() and 0xff
        ReedSolomonEncoder(GenericGF.QR_CODE_FIELD_256).encode(this, 26)
    }

    @Test fun desktopV3RetainsMixedAddressesWithFiveDamagedBytes() {
        val code = ("d3c0a80105645001049b51" + (0..31).joinToString("") { "%02x".format(it) } +
            (255 downTo 224).joinToString("") { "%02x".format(it) } +
            "20010db8000000000000000000000001d82dc4bf9869a55ac930a17f3046")
            .chunked(2).map { it.toInt(16) }.toIntArray()
        repeat(5) { code[it * 19] = code[it * 19] xor 0x42 }
        val address = java.net.InetAddress.getByName("2001:db8::1").hostAddress
        val invite = inviteV2.replace("#", ",[" + address + "]:39761#")
        assertEquals(invite, DesketBoundCode.unpack(code))
        assertEquals(3, PocketPeer.parse(invite).endpoints.size)
        assertEquals(true, DesketBoundCode.encodeMarks(invite)?.isNotEmpty())
    }

    @Test fun correctsCorruptedBytesForBothV2DualEndpointAndV1Codes() {
        val changedV2 = codeV2.copyOf()
        repeat(13) { changedV2[it * 7] = changedV2[it * 7] xor 0x5a }
        assertEquals(inviteV2, DesketBoundCode.unpack(changedV2))
        assertEquals(listOf("192.168.1.5:39761", "100.80.1.4:39761"), PocketPeer.parse(inviteV2).endpoints)

        val changedV1 = codeV1.copyOf()
        repeat(15) { changedV1[it * 6] = changedV1[it * 6] xor 0x5a }
        assertEquals(inviteV1, DesketBoundCode.unpack(changedV1))

        assertNull(DesketBoundCode.unpack(IntArray(105)))
        assertNull(DesketBoundCode.unpack(codeV2.copyOf(80)))
    }

    private fun renderPixel(
        code: IntArray,
        horizontal: Float,
        vertical: Float,
        outerSpinDeg: Double = 0.0,
        darkBackdrop: Boolean = false,
        glareSpots: List<Triple<Float, Float, Float>> = emptyList(),
    ): Int {
        val distance = hypot(horizontal, vertical)
        if (distance > 196f) return if (darkBackdrop) 0x18181b else 0xffffff
        for ((gx, gy, gr) in glareSpots) {
            if (hypot(horizontal - gx, vertical - gy) <= gr) return 0xffffff
        }
        if (distance < 21f) {
            val inPaw = hypot(horizontal + 4f, vertical + 3f) < 11f || hypot(horizontal - 7f, vertical - 5f) < 7f
            return if (inPaw) 0x222328 else 0xffffff
        }
        // Inner calibration ring r = 36, stroke 5.2
        if (abs(distance - 36f) <= 2.6f) return 0x171832
        // Outer kinetic dashed purple ring r = 178, stroke 3.8 + satellite dot
        val angleDeg = (atan2(vertical.toDouble(), horizontal.toDouble()) * 180.0 / PI - outerSpinDeg + 720.0) % 360.0
        val satX = (178.0 * cos(outerSpinDeg * PI / 180.0)).toFloat()
        val satY = (178.0 * sin(outerSpinDeg * PI / 180.0)).toFloat()
        if (hypot(horizontal - satX, vertical - satY) <= 4.8f) return 0x6552ce
        if (abs(distance - 178f) <= 1.9f) {
            val pct = angleDeg / 3.6
            val inDash = pct in 0.0..30.0 || pct in 35.0..41.0 || pct in 46.0..60.0 || pct in 65.0..87.0 || pct in 92.0..95.0
            if (inDash) return 0x6552ce
        }
        // Calibration ring r = 158, stroke 6.4, 16-deg gap at -90 deg + north-star dot at (0, -158)
        if (hypot(horizontal, vertical + 158f) <= 4.6f) return 0x171832
        if (abs(distance - 158f) <= 3.2f) {
            val rawDeg = atan2(vertical.toDouble(), horizontal.toDouble()) * 180.0 / PI
            val diffFromNorth = abs(((rawDeg + 90.0 + 540.0) % 360.0) - 180.0)
            if (diffFromNorth >= 8.0) return 0x171832
        }
        // 10 Data rings: r = 50..140 step 10, slots = 48..120 step 8, stroke 5.6
        val ringIndex = ((distance - 50f) / 10f).roundToInt()
        if (ringIndex !in 0..9) return 0xffffff
        val radius = 50 + ringIndex * 10
        val slots = 48 + ringIndex * 8
        val slotFloat = atan2(vertical.toDouble(), horizontal.toDouble()) * slots / (2.0 * PI)
        val nearest = slotFloat.roundToInt()
        val startBit = ringIndex * (48 + 48 + (ringIndex - 1) * 8) / 2
        fun marked(slot: Int): Boolean {
            val wrapped = ((slot % slots) + slots) % slots
            val bit = startBit + wrapped
            return code[bit / 8] and (128 shr (bit % 8)) != 0
        }
        val neighbor = nearest + if (slotFloat > nearest) 1 else -1
        val along = if (marked(neighbor)) 0.0 else (slotFloat - nearest) * 2.0 * PI * radius / slots
        return if (marked(nearest) && hypot((radius - distance).toDouble(), along) < 2.8) 0x171832 else 0xffffff
    }

    private fun renderSource(
        code: IntArray,
        width: Int,
        height: Int,
        corners: FloatArray,
        outerSpinDeg: Double = 0.0,
        darkBackdrop: Boolean = false,
        glareSpots: List<Triple<Float, Float, Float>> = emptyList(),
        blur: Boolean = false,
        lowContrastGradient: Boolean = false,
    ): LuminanceSource {
        val transform = PerspectiveTransform.quadrilateralToQuadrilateral(
            corners[0], corners[1], corners[2], corners[3], corners[4], corners[5], corners[6], corners[7],
            -196f, -196f, 196f, -196f, 196f, 196f, -196f, 196f,
        )
        val points = FloatArray(width * height * 2) {
            if (it % 2 == 0) (it / 2 % width).toFloat() else (it / 2 / width).toFloat()
        }
        transform.transformPoints(points)
        var pixels = IntArray(width * height) {
            renderPixel(code, points[it * 2], points[it * 2 + 1], outerSpinDeg, darkBackdrop, glareSpots)
        }
        if (blur) {
            val src = pixels
            pixels = IntArray(width * height) { idx ->
                val x = idx % width
                val y = idx / width
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) return@IntArray src[idx]
                var r = 0; var g = 0; var b = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val p = src[(y + dy) * width + (x + dx)]
                    r += (p shr 16) and 0xff; g += (p shr 8) and 0xff; b += p and 0xff
                }
                ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
            }
        }
        if (lowContrastGradient) {
            // Simulate phone camera photographing a monitor with uneven backlight & lower dynamic range
            pixels = IntArray(width * height) { idx ->
                val x = idx % width
                val y = idx / width
                val p = pixels[idx]
                val lum = (((p shr 16) and 0xff) * 30 + ((p shr 8) and 0xff) * 59 + (p and 0xff) * 11) / 100
                val grad = ((x.toDouble() / width - 0.5) * 36.0 + (y.toDouble() / height - 0.5) * 28.0).roundToInt()
                val mapped = (68 + lum * 125 / 255 + grad).coerceIn(15, 245)
                (mapped shl 16) or (mapped shl 8) or mapped
            }
        }
        return RGBLuminanceSource(width, height, pixels)
    }

    @Test fun decodesRotatedTiltedAndLowContrastCameraFrames() {
        val cases = listOf(
            Triple(512, 512, floatArrayOf(76f, 76f, 436f, 76f, 436f, 436f, 76f, 436f)),
            Triple(512, 512, floatArrayOf(432f, 70f, 465f, 410f, 90f, 448f, 65f, 80f)),
            Triple(512, 512, floatArrayOf(180f, 18f, 488f, 193f, 344f, 486f, 43f, 326f)),
            Triple(512, 512, floatArrayOf(106f, 106f, 406f, 106f, 406f, 406f, 106f, 406f)),
            Triple(512, 512, floatArrayOf(130f, 75f, 382f, 75f, 472f, 432f, 40f, 432f)),
            Triple(640, 480, floatArrayOf(505f, 415f, 195f, 425f, 185f, 95f, 495f, 85f)),
        )
        cases.forEachIndexed { index, (w, h, corners) ->
            val source = renderSource(
                codeV2, w, h, corners,
                outerSpinDeg = index * 53.0,
                darkBackdrop = index % 2 == 1,
                lowContrastGradient = index >= 2,
            )
            assertEquals("grayscale case $index", inviteV2, DesketBoundCode.read(source))
            if (index < 2) {
                val matrix = BinaryBitmap(HybridBinarizer(source)).blackMatrix
                assertEquals("bitmatrix case $index", inviteV2, DesketBoundCode.read(matrix))
            }
        }
    }

    @Test fun survivesSplitRingGlareBlurAndRejectsNonBoundCodeFrames() {
        val corners = floatArrayOf(76f, 76f, 436f, 76f, 436f, 436f, 76f, 436f)
        // Two glare spots splitting the calibration ring into disconnected arcs
        val splitRing = renderSource(
            codeV2, 512, 512, corners,
            outerSpinDeg = 127.0,
            darkBackdrop = true,
            glareSpots = listOf(Triple(115f, 105f, 24f), Triple(-150f, 45f, 20f)),
            lowContrastGradient = true,
        )
        assertEquals(inviteV2, DesketBoundCode.read(splitRing))

        // Glare erasing the 12 o'clock north-star dot
        val dotErased = renderSource(
            codeV2, 512, 512, corners,
            outerSpinDeg = 215.0,
            glareSpots = listOf(Triple(0f, -158f, 8f)),
        )
        assertEquals(inviteV2, DesketBoundCode.read(dotErased))

        // Small code (~39% of frame) with camera defocus blur and low contrast gradient
        val smallCorners = floatArrayOf(156f, 156f, 356f, 156f, 356f, 356f, 156f, 356f)
        val blurred = renderSource(
            codeV2, 512, 512, smallCorners,
            outerSpinDeg = 310.0,
            darkBackdrop = true,
            blur = true,
            lowContrastGradient = true,
        )
        assertEquals(inviteV2, DesketBoundCode.read(blurred))

        // Blank & checkerboard frames should return null cleanly
        assertNull(DesketBoundCode.read(BitMatrix(320, 320)))
        val grid = BitMatrix(320, 320)
        for (y in 40 until 280) for (x in 40 until 280) {
            if (((x / 10) + (y / 10)) % 2 == 0) grid.set(x, y)
        }
        assertNull(DesketBoundCode.read(grid))
    }
}
