package app.desket.pocket

import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.reedsolomon.GenericGF
import com.google.zxing.common.reedsolomon.ReedSolomonDecoder
import com.google.zxing.common.reedsolomon.ReedSolomonEncoder
import com.google.zxing.common.reedsolomon.ReedSolomonException
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object DesketBoundCode {
    private const val parityV1 = 30
    private const val parityV2 = 26
    private const val parityV3 = 10
    private const val outerRadius = 158.0
    private const val innerRadius = 36.0
    private val decoder = ReedSolomonDecoder(GenericGF.QR_CODE_FIELD_256)
    private val dx8 = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
    private val dy8 = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)

    private val ringSlots = IntArray(10) { 48 + it * 8 }
    private val sampleX = DoubleArray(105 * 8)
    private val sampleY = DoubleArray(105 * 8)

    init {
        var bit = 0
        for (ring in 0 until 10) {
            val radius = 50.0 + ring * 10.0
            val slots = ringSlots[ring]
            for (slot in 0 until slots) {
                val angle = slot * 2.0 * PI / slots
                sampleX[bit] = radius * cos(angle)
                sampleY[bit] = radius * sin(angle)
                bit++
            }
        }
    }

    internal data class ArcMark(val radius: Float, val startRad: Float, val endRad: Float)
    internal val ringRadii = FloatArray(10) { 50f + it * 10f }

    private fun parseIpv4(endpoint: String): Pair<IntArray, Int>? {
        val m = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3}):(\\d{1,5})$").matchEntire(endpoint.trim()) ?: return null
        val ip = IntArray(4) { m.groupValues[it + 1].toInt() }
        val port = m.groupValues[5].toInt()
        if (ip.any { it !in 0..255 } || port !in 1..65535) return null
        return ip to port
    }

    private fun isTailscaleIpv4(ip: IntArray): Boolean {
        val (first, second, third) = ip
        return first == 100 && second in 64..127 &&
            !(second == 100 && (third == 0 || third == 100)) && !(second == 115 && third in 92..93)
    }

    internal fun encodeMarks(invite: String): List<ArcMark>? {
        val m = Regex("^([^#]+)#([A-Za-z0-9_-]{43})\\.([A-Za-z0-9_-]{43})$").matchEntire(invite.trim()) ?: return null
        val rawEndpoints = m.groupValues[1].split(',').map(String::trim).filter(String::isNotEmpty)
        if (rawEndpoints.any { !it.startsWith('[') && parseIpv4(it) == null }) return null
        val ipv4 = rawEndpoints.mapNotNull(::parseIpv4)
        val fallbackPort = rawEndpoints.firstNotNullOfOrNull { splitEndpoint(it)?.second }
        val primary = ipv4.firstOrNull() ?: fallbackPort?.let { intArrayOf(0, 0, 0, 0) to it } ?: return null
        if (rawEndpoints.any { splitEndpoint(it)?.second != primary.second }) return null
        val samePort = ipv4.filter { it.second == primary.second && !it.first.contentEquals(primary.first) }
        val secondary = (if (!isTailscaleIpv4(primary.first)) samePort.firstOrNull { isTailscaleIpv4(it.first) }
            else samePort.firstOrNull { !isTailscaleIpv4(it.first) }) ?: samePort.firstOrNull()
        val fp = runCatching { Base64.getUrlDecoder().decode(m.groupValues[2]) }.getOrNull()?.takeIf { it.size == 32 } ?: return null
        val tok = runCatching { Base64.getUrlDecoder().decode(m.groupValues[3]) }.getOrNull()?.takeIf { it.size == 32 } ?: return null

        val ipv6 = rawEndpoints.mapNotNull(::splitEndpoint).filter { (host, port) ->
            port == primary.second && ':' in host && syncNetwork(host) != null
        }.map { InetAddress.getByName(it.first).address }
        val address = ipv6.firstOrNull { (it[0].toInt() and 0xe0) == 0x20 } ?: ipv6.firstOrNull()
        val parity = if (address == null) parityV2 else parityV3
        val payload = ByteArray(105 - parity)
        payload[0] = (if (address == null) 0xd2 else 0xd3).toByte()
        for (i in 0 until 4) payload[1 + i] = primary.first[i].toByte()
        if (secondary != null) for (i in 0 until 4) payload[5 + i] = secondary.first[i].toByte()
        payload[9] = ((primary.second shr 8) and 0xff).toByte()
        payload[10] = (primary.second and 0xff).toByte()
        System.arraycopy(fp, 0, payload, 11, 32)
        System.arraycopy(tok, 0, payload, 43, 32)
        address?.copyInto(payload, 75)
        val end = payload.size - 4
        val crc = CRC32().apply { update(payload, 0, end) }.value.toInt()
        ByteBuffer.wrap(payload).putInt(end, crc)
        val words = IntArray(105) { if (it < payload.size) payload[it].toInt() and 0xff else 0 }
        ReedSolomonEncoder(GenericGF.QR_CODE_FIELD_256).encode(words, parity)

        val marks = mutableListOf<ArcMark>()
        var offset = 0
        for (ring in 0 until 10) {
            val radius = ringRadii[ring]
            val slots = ringSlots[ring]
            fun marked(slot: Int) = (words[offset + (slot shr 3)] and (128 shr (slot and 7))) != 0
            var slot = 0
            while (slot < slots) {
                if (!marked(slot)) { slot++; continue }
                val start = slot
                while (slot + 1 < slots && slot - start < 2 && marked(slot + 1)) slot++
                marks.add(ArcMark(radius, (start * 2.0 * PI / slots).toFloat(), (slot * 2.0 * PI / slots).toFloat()))
                slot++
            }
            offset += slots / 8
        }
        return marks
    }

    private fun unpackEndpoints(code: IntArray, v3: Boolean): String? {
        val work = code.copyOf()
        try { decoder.decode(work, if (v3) parityV3 else parityV2) } catch (_: ReedSolomonException) { return null }
        if (work[0] != (if (v3) 0xd3 else 0xd2)) return null
        val end = if (v3) 91 else 75
        val bytes = ByteArray(end + 4) { work[it].toByte() }
        val checksum = CRC32().apply { update(bytes, 0, end) }
        if (checksum.value.toInt() != ByteBuffer.wrap(bytes).getInt(end)) return null
        val port = work[9] * 256 + work[10]
        if (port !in 1..65535) return null
        val primaryParts = work.slice(1..4)
        val secondary = work.slice(5..8)
        val endpoints = mutableListOf<String>()
        if (primaryParts.any { it != 0 }) endpoints.add("${primaryParts.joinToString(".")}:$port")
        if (secondary.any { it != 0 }) {
            val second = "${secondary.joinToString(".")}:$port"
            if (second !in endpoints) endpoints.add(second)
        }
        if (v3) {
            val address = InetAddress.getByAddress(bytes.copyOfRange(75, 91)).hostAddress ?: return null
            if (':' !in address || syncNetwork(address) == null) return null
            endpoints.add(formatEndpoint(address, port))
        }
        if (endpoints.isEmpty()) endpoints.add("0.0.0.0:$port")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val fingerprint = encoder.encodeToString(bytes.copyOfRange(11, 43))
        val invitation = encoder.encodeToString(bytes.copyOfRange(43, 75))
        return "${endpoints.joinToString(",")}#$fingerprint.$invitation"
    }

    private fun unpackV1(code: IntArray): String? {
        val work = code.copyOf()
        try { decoder.decode(work, parityV1) } catch (_: ReedSolomonException) { return null }
        if (work[0] != 0xd1) return null
        val bytes = ByteArray(75) { work[it].toByte() }
        val checksum = CRC32().apply { update(bytes, 0, 71) }
        if (checksum.value.toInt() != ByteBuffer.wrap(bytes).getInt(71)) return null
        val port = work[5] * 256 + work[6]
        if (port !in 1..65535) return null
        val host = work.slice(1..4).joinToString(".")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val fingerprint = encoder.encodeToString(bytes.copyOfRange(7, 39))
        val invitation = encoder.encodeToString(bytes.copyOfRange(39, 71))
        return "$host:$port#$fingerprint.$invitation"
    }

    internal fun unpack(code: IntArray): String? {
        if (code.size != 105) return null
        return unpackEndpoints(code, false) ?: unpackEndpoints(code, true) ?: unpackV1(code)
    }

    private class GrayImage(val width: Int, val height: Int, val luma: ByteArray) {
        fun at(x: Int, y: Int): Int = luma[y * width + x].toInt() and 0xff

        fun sample(x: Double, y: Double): Double {
            if (x < 0.0 || y < 0.0 || x > width - 1.0 || y > height - 1.0) return -1.0
            val x0 = floor(x).toInt()
            val y0 = floor(y).toInt()
            val x1 = min(x0 + 1, width - 1)
            val y1 = min(y0 + 1, height - 1)
            val fx = x - x0
            val fy = y - y0
            val row0 = y0 * width
            val row1 = y1 * width
            val c00 = luma[row0 + x0].toInt() and 0xff
            val c10 = luma[row0 + x1].toInt() and 0xff
            val c01 = luma[row1 + x0].toInt() and 0xff
            val c11 = luma[row1 + x1].toInt() and 0xff
            val top = c00 + (c10 - c00) * fx
            val bottom = c01 + (c11 - c01) * fx
            return top + (bottom - top) * fy
        }

        fun adaptiveDarkMask(): BooleanArray {
            val stride = width + 1
            val integral = IntArray(stride * (height + 1))
            for (y in 0 until height) {
                var rowSum = 0
                val srcRow = y * width
                val dstRow = (y + 1) * stride
                val prevRow = y * stride
                for (x in 0 until width) {
                    rowSum += luma[srcRow + x].toInt() and 0xff
                    integral[dstRow + x + 1] = integral[prevRow + x + 1] + rowSum
                }
            }
            val half = (min(width, height) / 18).coerceIn(10, 32)
            val dark = BooleanArray(width * height)
            for (y in 0 until height) {
                val y0 = max(0, y - half)
                val y1 = min(height, y + half + 1)
                val row0 = y0 * stride
                val row1 = y1 * stride
                val dst = y * width
                for (x in 0 until width) {
                    val x0 = max(0, x - half)
                    val x1 = min(width, x + half + 1)
                    val area = (x1 - x0) * (y1 - y0)
                    val sum = integral[row1 + x1] - integral[row0 + x1] - integral[row1 + x0] + integral[row0 + x0]
                    val value = luma[dst + x].toInt() and 0xff
                    val mean = sum / area
                    dark[dst + x] = value * 100 < mean * 88 && mean - value >= 14
                }
            }
            return dark
        }
    }

    private data class Point(val x: Double, val y: Double)

    private data class Conic(
        val mx: Double,
        val my: Double,
        val scale: Double,
        val a: Double,
        val b: Double,
        val c: Double,
        val d: Double,
        val e: Double,
    ) {
        val centerU: Double
        val centerV: Double
        val centerX: Double
        val centerY: Double

        init {
            val denom = 4.0 * a * c - b * b
            centerU = (-2.0 * c * d + b * e) / denom
            centerV = (-2.0 * a * e + b * d) / denom
            centerX = mx + scale * centerU
            centerY = my + scale * centerV
        }

        fun radiusAlong(angle: Double): Double? {
            val ca = cos(angle)
            val sa = sin(angle)
            val q2 = a * ca * ca + b * ca * sa + c * sa * sa
            if (q2 <= 1e-9) return null
            val f0 = a * centerU * centerU + b * centerU * centerV + c * centerV * centerV + d * centerU + e * centerV - 1.0
            if (f0 >= -1e-9) return null
            return sqrt(-f0 / q2) * scale
        }

        fun sampsonDistance(x: Double, y: Double): Double {
            val u = (x - mx) / scale
            val v = (y - my) / scale
            val value = a * u * u + b * u * v + c * v * v + d * u + e * v - 1.0
            val gx = 2.0 * a * u + b * v + d
            val gy = b * u + 2.0 * c * v + e
            val grad = hypot(gx, gy)
            return if (grad > 1e-9) abs(value) / grad * scale else Double.POSITIVE_INFINITY
        }

        fun scaled(factor: Double): Conic {
            val f0 = a * centerU * centerU + b * centerU * centerV + c * centerV * centerV + d * centerU + e * centerV - 1.0
            val k = -f0
            val inv = 1.0 / (k * factor * factor)
            return Conic(centerX, centerY, scale, a * inv, b * inv, c * inv, 0.0, 0.0)
        }

        companion object {
            fun circle(cx: Double, cy: Double, radius: Double): Conic =
                Conic(cx, cy, radius, 1.0, 0.0, 1.0, 0.0, 0.0)
        }
    }

    private class ProjectiveMap(
        private val mx: Double,
        private val my: Double,
        private val scale: Double,
        private val u0: Double,
        private val v0: Double,
        private val px: Double,
        private val py: Double,
        private val ca: Double,
        private val sa: Double,
        private val s1: Double,
        private val s2: Double,
    ) {
        fun toCanonical(x: Double, y: Double): Point? {
            val du = (x - mx) / scale - u0
            val dv = (y - my) / scale - v0
            val w = 1.0 + px * du + py * dv
            if (w <= 1e-4) return null
            val rx = du / w
            val ry = dv / w
            return Point(s1 * (ca * rx + sa * ry), s2 * (-sa * rx + ca * ry))
        }

        fun toImage(cx: Double, cy: Double): Point? {
            val p1 = cx / s1
            val p2 = cy / s2
            val rx = ca * p1 - sa * p2
            val ry = sa * p1 + ca * p2
            val w = 1.0 - px * rx - py * ry
            if (w <= 1e-4) return null
            val du = rx / w
            val dv = ry / w
            return Point(mx + scale * (u0 + du), my + scale * (v0 + dv))
        }
    }

    private data class Component(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val count: Int,
        val touchedBorder: Boolean,
        val points: List<Point>,
    ) {
        val width get() = maxX - minX + 1
        val height get() = maxY - minY + 1
    }

    private data class Candidate(val conic: Conic, val priority: Int)

    private fun solveLinear(matrix: Array<DoubleArray>, rhs: DoubleArray): DoubleArray? {
        val n = rhs.size
        val a = Array(n) { matrix[it].copyOf() }
        val b = rhs.copyOf()
        for (col in 0 until n) {
            var pivot = col
            var best = abs(a[col][col])
            for (row in col + 1 until n) {
                val value = abs(a[row][col])
                if (value > best) { best = value; pivot = row }
            }
            if (best < 1e-12) return null
            if (pivot != col) {
                val tmpRow = a[col]; a[col] = a[pivot]; a[pivot] = tmpRow
                val tmpVal = b[col]; b[col] = b[pivot]; b[pivot] = tmpVal
            }
            val diag = a[col][col]
            for (row in col + 1 until n) {
                val factor = a[row][col] / diag
                if (factor == 0.0) continue
                for (k in col + 1 until n) a[row][k] -= factor * a[col][k]
                b[row] -= factor * b[col]
            }
        }
        val x = DoubleArray(n)
        for (row in n - 1 downTo 0) {
            var sum = b[row]
            for (k in row + 1 until n) sum -= a[row][k] * x[k]
            x[row] = sum / a[row][row]
            if (!x[row].isFinite()) return null
        }
        return x
    }

    private fun fitConicRaw(points: List<Point>): Conic? {
        if (points.size < 8) return null
        var mx = 0.0
        var my = 0.0
        for (p in points) { mx += p.x; my += p.y }
        mx /= points.size
        my /= points.size
        var scale = 0.0
        for (p in points) scale += hypot(p.x - mx, p.y - my)
        scale /= points.size
        if (scale < 6.0) return null

        val ata = Array(5) { DoubleArray(5) }
        val atb = DoubleArray(5)
        val row = DoubleArray(5)
        for (p in points) {
            val u = (p.x - mx) / scale
            val v = (p.y - my) / scale
            row[0] = u * u
            row[1] = u * v
            row[2] = v * v
            row[3] = u
            row[4] = v
            for (i in 0 until 5) {
                atb[i] += row[i]
                for (j in i until 5) ata[i][j] += row[i] * row[j]
            }
        }
        for (i in 0 until 5) for (j in 0 until i) ata[i][j] = ata[j][i]
        val params = solveLinear(ata, atb) ?: return null
        val (a, b, c, d, e) = params
        if (a <= 0.0 || c <= 0.0 || 4.0 * a * c - b * b <= 1e-6) return null
        val conic = Conic(mx, my, scale, a, b, c, d, e)
        val f0 = a * conic.centerU * conic.centerU + b * conic.centerU * conic.centerV +
            c * conic.centerV * conic.centerV + d * conic.centerU + e * conic.centerV - 1.0
        if (f0 >= -1e-6) return null
        return conic
    }

    private fun fitConicRobust(points: List<Point>, minInliers: Int, maxMedianError: Double): Conic? {
        val initial = fitConicRaw(points) ?: return null
        val distances = points.map { initial.sampsonDistance(it.x, it.y) }
        val sorted = distances.sorted()
        val median = sorted[sorted.size / 2]
        val threshold = max(2.4, median * 2.6)
        val inliers = points.filterIndexed { index, _ -> distances[index] <= threshold }
        if (inliers.size < minInliers) return null
        val refined = fitConicRaw(inliers) ?: return null
        val finalErrors = inliers.map { refined.sampsonDistance(it.x, it.y) }.sorted()
        if (finalErrors[finalErrors.size / 2] > maxMedianError) return null
        return refined
    }

    private fun fitCircle(points: List<Point>): Triple<Double, Double, Double>? {
        if (points.size < 6) return null
        val ata = Array(3) { DoubleArray(3) }
        val atb = DoubleArray(3)
        val row = DoubleArray(3)
        for (p in points) {
            row[0] = 2.0 * p.x
            row[1] = 2.0 * p.y
            row[2] = 1.0
            val rhs = p.x * p.x + p.y * p.y
            for (i in 0 until 3) {
                atb[i] += row[i] * rhs
                for (j in i until 3) ata[i][j] += row[i] * row[j]
            }
        }
        for (i in 0 until 3) for (j in 0 until i) ata[i][j] = ata[j][i]
        val sol = solveLinear(ata, atb) ?: return null
        val r2 = sol[2] + sol[0] * sol[0] + sol[1] * sol[1]
        if (r2 <= 16.0) return null
        return Triple(sol[0], sol[1], sqrt(r2))
    }

    private fun buildProjectiveMap(conic: Conic, center: Point): ProjectiveMap? {
        val u0 = (center.x - conic.mx) / conic.scale
        val v0 = (center.y - conic.my) / conic.scale
        val dPrime = conic.d + 2.0 * conic.a * u0 + conic.b * v0
        val ePrime = conic.e + conic.b * u0 + 2.0 * conic.c * v0
        val fPrime = conic.a * u0 * u0 + conic.b * u0 * v0 + conic.c * v0 * v0 + conic.d * u0 + conic.e * v0 - 1.0
        if (fPrime >= -1e-6) return null
        val k = -fPrime
        val bigA = conic.a / k
        val bigB = conic.b / k
        val bigC = conic.c / k
        val px = -dPrime / (2.0 * k)
        val py = -ePrime / (2.0 * k)
        val m11 = bigA + px * px
        val m12 = bigB * 0.5 + px * py
        val m22 = bigC + py * py
        if (m11 <= 1e-9 || m11 * m22 - m12 * m12 <= 1e-9) return null
        val angle = 0.5 * atan2(2.0 * m12, m11 - m22)
        val ca = cos(angle)
        val sa = sin(angle)
        val l1 = m11 * ca * ca + 2.0 * m12 * ca * sa + m22 * sa * sa
        val l2 = m11 * sa * sa - 2.0 * m12 * ca * sa + m22 * ca * ca
        if (l1 <= 1e-9 || l2 <= 1e-9) return null
        return ProjectiveMap(
            conic.mx, conic.my, conic.scale, u0, v0, px, py,
            ca, sa, outerRadius * sqrt(l1), outerRadius * sqrt(l2),
        )
    }

    private fun bfsComponent(
        dark: BooleanArray,
        visited: BooleanArray,
        width: Int,
        height: Int,
        startX: Int,
        startY: Int,
        queue: IntArray,
        maxPixels: Int,
    ): Component? {
        val startIdx = startY * width + startX
        visited[startIdx] = true
        var head = 0
        var tail = 0
        queue[tail++] = startIdx
        var minX = startX
        var maxX = startX
        var minY = startY
        var maxY = startY
        var touchedBorder = startX == 0 || startX == width - 1 || startY == 0 || startY == height - 1
        val sampled = ArrayList<Point>(128)
        var sampleStride = 1

        while (head < tail) {
            val idx = queue[head++]
            val x = idx % width
            val y = idx / width
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (x == 0 || x == width - 1 || y == 0 || y == height - 1) touchedBorder = true
            if (head % sampleStride == 0) {
                sampled.add(Point(x.toDouble(), y.toDouble()))
                if (sampled.size >= 256) {
                    var write = 0
                    for (i in 0 until sampled.size step 2) sampled[write++] = sampled[i]
                    while (sampled.size > write) sampled.removeAt(sampled.size - 1)
                    sampleStride *= 2
                }
            }
            for (k in 0 until 8) {
                val nx = x + dx8[k]
                val ny = y + dy8[k]
                if (nx !in 0 until width || ny !in 0 until height) continue
                val nIdx = ny * width + nx
                if (!dark[nIdx] || visited[nIdx]) continue
                visited[nIdx] = true
                if (tail >= maxPixels) return null
                queue[tail++] = nIdx
            }
        }
        return if (sampled.size < 8) null else Component(minX, maxX, minY, maxY, tail, touchedBorder, sampled)
    }

    private fun discoverCandidates(gray: GrayImage, dark: BooleanArray): List<Candidate> {
        val w = gray.width
        val h = gray.height
        val minDim = min(w, h)
        val visited = BooleanArray(w * h)
        val maxPixels = (w * h / 6).coerceAtLeast(4096)
        val queue = IntArray(maxPixels)
        val candidates = mutableListOf<Candidate>()

        fun consider(comp: Component) {
            if (comp.touchedBorder) return
            val bw = comp.width
            val bh = comp.height
            val fill = comp.count.toDouble() / (bw * bh)
            val aspect = bw.toDouble() / bh
            if (max(bw, bh) >= minDim * 0.20 && bw <= w * 0.96 && bh <= h * 0.96 && fill < 0.30) {
                val full = if (min(bw, bh) >= minDim * 0.20 && aspect in 0.40..2.5) {
                    fitConicRobust(comp.points, max(12, comp.points.size / 3), max(6.0, min(bw, bh) * 0.05))
                } else null
                if (full != null) {
                    candidates.add(Candidate(full, 2000 + comp.count))
                    return
                }
                val arc = fitCircle(comp.points)
                if (arc != null) {
                    val (cx, cy, r) = arc
                    if (r in (minDim * 0.12)..(minDim * 0.52) && cx in (r * 0.4)..(w - r * 0.4) && cy in (r * 0.4)..(h - r * 0.4)) {
                        val errs = comp.points.map { abs(hypot(it.x - cx, it.y - cy) - r) }.sorted()
                        if (errs[errs.size / 2] < max(5.0, r * 0.08)) {
                            candidates.add(Candidate(Conic.circle(cx, cy, r), 1000 + comp.count))
                        }
                    }
                }
            } else if (bw in (minDim * 0.05).toInt()..(minDim * 0.28).toInt() &&
                bh in (minDim * 0.05).toInt()..(minDim * 0.28).toInt() &&
                aspect in 0.42..2.4 && fill < 0.60
            ) {
                val inner = fitConicRobust(comp.points, max(8, comp.points.size / 3), max(3.5, min(bw, bh) * 0.10))
                    ?: fitCircle(comp.points)?.let { (cx, cy, r) -> Conic.circle(cx, cy, r) }
                    ?: return
                val rx = inner.radiusAlong(0.0) ?: return
                val ry = inner.radiusAlong(PI / 2.0) ?: return
                var whiteMoat = 0
                for (step in 0 until 8) {
                    val angle = step * PI / 4.0
                    val rad = (inner.radiusAlong(angle) ?: continue) * 1.25
                    val px = (inner.centerX + rad * cos(angle)).roundToInt()
                    val py = (inner.centerY + rad * sin(angle)).roundToInt()
                    if (px in 0 until w && py in 0 until h && !dark[py * w + px]) whiteMoat++
                }
                if (whiteMoat >= 5 && rx * (outerRadius / innerRadius) <= w * 0.65 && ry * (outerRadius / innerRadius) <= h * 0.65) {
                    candidates.add(Candidate(inner.scaled(outerRadius / innerRadius), 500 + comp.count))
                }
            }
        }

        val scanLines = 24
        for (i in 1..scanLines) {
            val y = h * i / (scanLines + 1)
            val row = y * w
            for (x in 1 until w - 1) {
                if (dark[row + x] && !visited[row + x]) {
                    bfsComponent(dark, visited, w, h, x, y, queue, maxPixels)?.let(::consider)
                }
            }
        }
        for (i in 1..scanLines) {
            val x = w * i / (scanLines + 1)
            for (y in 1 until h - 1) {
                val idx = y * w + x
                if (dark[idx] && !visited[idx]) {
                    bfsComponent(dark, visited, w, h, x, y, queue, maxPixels)?.let(::consider)
                }
            }
        }

        val deduped = mutableListOf<Candidate>()
        for (candidate in candidates.sortedByDescending { it.priority }) {
            val r0 = candidate.conic.radiusAlong(0.0) ?: continue
            val dup = deduped.any { existing ->
                val r1 = existing.conic.radiusAlong(0.0) ?: return@any false
                hypot(existing.conic.centerX - candidate.conic.centerX, existing.conic.centerY - candidate.conic.centerY) <
                    min(r0, r1) * 0.22 && abs(r0 - r1) < max(r0, r1) * 0.22
            }
            if (!dup) deduped.add(candidate)
            if (deduped.size >= 8) break
        }
        return deduped
    }

    private fun sampleOuterRing(gray: GrayImage, coarse: Conic): Conic? {
        val points = ArrayList<Point>(72)
        for (i in 0 until 72) {
            val angle = i * 2.0 * PI / 72.0
            val radial = coarse.radiusAlong(angle) ?: continue
            val ca = cos(angle)
            val sa = sin(angle)
            val tMin = 0.89
            val tMax = 1.11
            val steps = max(16, ((tMax - tMin) * radial * 1.4).roundToInt())
            val samples = DoubleArray(steps + 1)
            var valid = true
            var minVal = 255.0
            var maxVal = 0.0
            for (k in 0..steps) {
                val t = tMin + (tMax - tMin) * k / steps
                val v = gray.sample(coarse.centerX + t * radial * ca, coarse.centerY + t * radial * sa)
                if (v < 0.0) { valid = false; break }
                samples[k] = v
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
            }
            if (!valid || maxVal - minVal < 22.0) continue
            val threshold = minVal + (maxVal - minVal) * 0.48
            var bestT = -1.0
            var bestDiff = Double.POSITIVE_INFINITY
            var k = 0
            while (k <= steps) {
                if (samples[k] >= threshold) { k++; continue }
                val start = k
                while (k <= steps && samples[k] < threshold) k++
                val end = k - 1
                if (start == 0 || end == steps) continue
                val widthT = (end - start + 1).toDouble() / steps * (tMax - tMin)
                if (widthT !in 0.008..0.095) continue
                var num = 0.0
                var den = 0.0
                for (j in start..end) {
                    val weight = threshold - samples[j]
                    num += j * weight
                    den += weight
                }
                val centerK = if (den > 1e-6) num / den else (start + end) * 0.5
                val midT = tMin + (tMax - tMin) * centerK / steps
                val diff = abs(midT - 1.0)
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestT = midT
                }
            }
            if (bestT > 0.0) {
                points.add(Point(coarse.centerX + bestT * radial * ca, coarse.centerY + bestT * radial * sa))
            }
        }
        if (points.size < 34) return null
        return fitConicRobust(points, 30, 2.2)
    }

    private fun findInnerRingInitialCenter(dark: BooleanArray, width: Int, height: Int, outer: Conic): Point {
        val rx = outer.radiusAlong(0.0) ?: return Point(outer.centerX, outer.centerY)
        val ry = outer.radiusAlong(PI / 2.0) ?: return Point(outer.centerX, outer.centerY)
        val minSize = min(rx, ry) * 2.0 * 0.11
        val maxSize = max(rx, ry) * 2.0 * 0.40
        val left = max(1, (outer.centerX - rx * 0.42).toInt())
        val right = min(width - 2, (outer.centerX + rx * 0.42).toInt())
        val top = max(1, (outer.centerY - ry * 0.42).toInt())
        val bottom = min(height - 2, (outer.centerY + ry * 0.42).toInt())
        if (right <= left + 4 || bottom <= top + 4) return Point(outer.centerX, outer.centerY)

        val visited = BooleanArray(width * height)
        val maxPixels = ((rx * ry * 0.5).toInt()).coerceIn(512, 32768)
        val queue = IntArray(maxPixels)
        var bestCenter: Point? = null
        var bestScore = Double.POSITIVE_INFINITY

        for (i in 1..10) {
            val y = top + (bottom - top) * i / 11
            val row = y * width
            for (x in left..right) {
                if (!dark[row + x] || visited[row + x]) continue
                val comp = bfsComponent(dark, visited, width, height, x, y, queue, maxPixels) ?: continue
                if (comp.touchedBorder) continue
                val bw = comp.width.toDouble()
                val bh = comp.height.toDouble()
                if (bw !in minSize..maxSize || bh !in minSize..maxSize) continue
                val aspect = bw / bh
                if (aspect !in 0.42..2.4 || comp.count.toDouble() / (bw * bh) > 0.65) continue
                val inner = fitConicRobust(comp.points, max(8, comp.points.size / 3), 3.0)
                    ?: fitCircle(comp.points)?.let { (cx, cy, r) -> Conic.circle(cx, cy, r) }
                    ?: continue
                val dist = hypot(inner.centerX - outer.centerX, inner.centerY - outer.centerY)
                if (dist > max(rx, ry) * 0.35) continue
                val expectedR = (rx + ry) * 0.5 * (innerRadius / outerRadius)
                val actualR = ((inner.radiusAlong(0.0) ?: continue) + (inner.radiusAlong(PI / 2.0) ?: continue)) * 0.5
                val score = abs(actualR - expectedR) / expectedR
                if (score < 0.38 && score < bestScore) {
                    bestScore = score
                    bestCenter = Point(inner.centerX, inner.centerY)
                }
            }
        }
        return bestCenter ?: Point(outer.centerX, outer.centerY)
    }

    private fun refineProjectiveMap(gray: GrayImage, dark: BooleanArray, outer: Conic): ProjectiveMap? {
        var center = findInnerRingInitialCenter(dark, gray.width, gray.height, outer)
        val initialMap = buildProjectiveMap(outer, center) ?: return null

        val innerPoints = ArrayList<Point>(36)
        val steps = 32
        val rStart = 45.0
        val rEnd = 25.0
        val profile = DoubleArray(steps + 1)
        for (i in 0 until 36) {
            val angle = i * 2.0 * PI / 36.0
            val ca = cos(angle)
            val sa = sin(angle)
            var valid = true
            var minVal = 255.0
            var maxVal = 0.0
            for (k in 0..steps) {
                val r = rStart + (rEnd - rStart) * k / steps
                val pt = initialMap.toImage(r * ca, r * sa)
                if (pt == null) { valid = false; break }
                val v = gray.sample(pt.x, pt.y)
                if (v < 0.0) { valid = false; break }
                profile[k] = v
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
            }
            if (!valid || maxVal - minVal < 22.0) continue
            val threshold = minVal + (maxVal - minVal) * 0.50
            var k = 0
            while (k <= steps && profile[k] < threshold) k++
            while (k <= steps && profile[k] >= threshold) k++
            if (k > steps) continue
            val darkStart = k
            while (k <= steps && profile[k] < threshold) k++
            val darkEnd = k - 1
            if (darkEnd >= steps) continue
            val widthR = (darkEnd - darkStart + 1).toDouble() / steps * (rStart - rEnd)
            if (widthR !in 1.5..12.0) continue
            var num = 0.0
            var den = 0.0
            for (j in darkStart..darkEnd) {
                val wgt = threshold - profile[j]
                num += j * wgt
                den += wgt
            }
            val midK = if (den > 1e-6) num / den else (darkStart + darkEnd) * 0.5
            val midR = rStart + (rEnd - rStart) * midK / steps
            initialMap.toImage(midR * ca, midR * sa)?.let { innerPoints.add(it) }
        }
        if (innerPoints.size < 16) return null

        var map = initialMap
        repeat(4) {
            map = buildProjectiveMap(outer, center) ?: return null
            val canonical = innerPoints.mapNotNull { map.toCanonical(it.x, it.y) }
            if (canonical.size < 14) return null
            val coarse = fitCircle(canonical) ?: return null
            val filtered = canonical.filter { abs(hypot(it.x - coarse.first, it.y - coarse.second) - innerRadius) < 6.5 }
            if (filtered.size < 12) return null
            val refined = fitCircle(filtered) ?: coarse
            val nextImageCenter = map.toImage(refined.first, refined.second) ?: return null
            center = nextImageCenter
            if (hypot(refined.first, refined.second) < 0.02) return@repeat
        }

        val finalMap = buildProjectiveMap(outer, center) ?: return null
        val radii = innerPoints.mapNotNull { finalMap.toCanonical(it.x, it.y) }.map { hypot(it.x, it.y) }.sorted()
        if (radii.size < 14) return null
        val medianRadius = radii[radii.size / 2]
        if (medianRadius !in 29.0..43.0) return null
        val radialErrors = radii.map { abs(it - medianRadius) }.sorted()
        if (radialErrors[radialErrors.size / 2] > 2.8) return null
        return finalMap
    }

    private fun findOrientations(gray: GrayImage, map: ProjectiveMap): List<Double> {
        val raw = DoubleArray(360)
        for (deg in 0 until 360) {
            val rad = deg * PI / 180.0
            val pt = map.toImage(outerRadius * cos(rad), outerRadius * sin(rad)) ?: return emptyList()
            val v = gray.sample(pt.x, pt.y)
            if (v < 0.0) return emptyList()
            raw[deg] = v
        }
        val sorted = raw.sortedArray()
        val darkLevel = sorted[36]
        val lightLevel = sorted[352]
        val span = lightLevel - darkLevel
        if (span < 18.0) return emptyList()
        val darkness = DoubleArray(360) { ((lightLevel - raw[it]) / span).coerceIn(0.0, 1.0) }

        val scores = DoubleArray(360)
        for (deg in 0 until 360) {
            var score = 0.0
            for (delta in -1..1) {
                score += (darkness[(deg + delta + 360) % 360] - 0.35) * 2.0
            }
            for (delta in 4..7) {
                score += (0.55 - darkness[(deg + delta) % 360]) * 4.0
                score += (0.55 - darkness[(deg - delta + 360) % 360]) * 4.0
            }
            for (delta in 10..18) {
                score += (darkness[(deg + delta) % 360] - 0.45) * 1.5
                score += (darkness[(deg - delta + 360) % 360] - 0.45) * 1.5
            }
            scores[deg] = score
        }

        val peaks = mutableListOf<Int>()
        for (deg in (0 until 360).sortedByDescending { scores[it] }) {
            if (scores[deg] < 5.0) break
            val tooClose = peaks.any { existing ->
                val diff = abs(existing - deg)
                min(diff, 360 - diff) < 15
            }
            if (!tooClose) peaks.add(deg)
            if (peaks.size >= 3) break
        }

        return peaks.map { peak ->
            var leftEdge = -8.0
            for (offset in 3..14) {
                if (darkness[(peak - offset + 360) % 360] > 0.5) { leftEdge = -offset.toDouble(); break }
            }
            var rightEdge = 8.0
            for (offset in 3..14) {
                if (darkness[(peak + offset) % 360] > 0.5) { rightEdge = offset.toDouble(); break }
            }
            (peak + (leftEdge + rightEdge) * 0.5) * PI / 180.0
        }
    }

    private fun decodeAtOrientation(gray: GrayImage, map: ProjectiveMap, northRad: Double): String? {
        val baseAngle = northRad + PI / 2.0
        val angleOffsets = doubleArrayOf(0.0, 0.45, -0.45, 0.9, -0.9)
        val scaleFactors = doubleArrayOf(1.0, 1.012, 0.988)
        val biases = doubleArrayOf(0.50, 0.44, 0.56)
        val values = DoubleArray(105 * 8)
        val ringDark = DoubleArray(10)
        val ringLight = DoubleArray(10)
        val words = IntArray(105)

        for (radialScale in scaleFactors) {
            for (deltaDeg in angleOffsets) {
                val angle = baseAngle + deltaDeg * PI / 180.0
                val c = cos(angle) * radialScale
                val s = sin(angle) * radialScale
                var valid = true
                for (bit in values.indices) {
                    val x = sampleX[bit] * c - sampleY[bit] * s
                    val y = sampleX[bit] * s + sampleY[bit] * c
                    val pt = map.toImage(x, y)
                    if (pt == null) { valid = false; break }
                    val v = gray.sample(pt.x, pt.y)
                    if (v < 0.0) { valid = false; break }
                    values[bit] = v
                }
                if (!valid) continue

                var offset = 0
                for (ring in 0 until 10) {
                    val slots = ringSlots[ring]
                    val slice = values.copyOfRange(offset, offset + slots)
                    slice.sort()
                    ringDark[ring] = slice[slots * 15 / 100]
                    ringLight[ring] = slice[slots * 85 / 100]
                    offset += slots
                }

                for (bias in biases) {
                    words.fill(0)
                    var bit = 0
                    for (ring in 0 until 10) {
                        val threshold = ringDark[ring] + (ringLight[ring] - ringDark[ring]) * bias
                        val slots = ringSlots[ring]
                        for (slot in 0 until slots) {
                            if (values[bit] < threshold) {
                                words[bit shr 3] = words[bit shr 3] or (128 shr (bit and 7))
                            }
                            bit++
                        }
                    }
                    unpack(words)?.let { return it }
                }
            }
        }
        return null
    }

    private fun readGray(gray: GrayImage): String? {
        val dark = gray.adaptiveDarkMask()
        for (candidate in discoverCandidates(gray, dark)) {
            val outer = sampleOuterRing(gray, candidate.conic) ?: continue
            val map = refineProjectiveMap(gray, dark, outer) ?: continue
            for (northRad in findOrientations(gray, map)) {
                decodeAtOrientation(gray, map, northRad)?.let { return it }
            }
        }
        return null
    }

    fun read(source: LuminanceSource): String? {
        val width = source.width
        val height = source.height
        if (width < 64 || height < 64) return null
        return readGray(GrayImage(width, height, source.matrix))
    }

    fun read(image: BitMatrix): String? {
        val width = image.width
        val height = image.height
        if (width < 64 || height < 64) return null
        val luma = ByteArray(width * height) { idx ->
            if (image[idx % width, idx / width]) 20.toByte() else 245.toByte()
        }
        return readGray(GrayImage(width, height, luma))
    }
}
