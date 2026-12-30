package app.pulse.run.core

import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A route as a list of distances along it with elevations, built from a GPX file. The treadmill follows its grade.
 * Followed to the metre, small bumps would move the incline every few seconds. So, as Stride does it, elevation is
 * averaged over [SMOOTH_M] metres, and the grade is held for stretches of about [STRETCH_M] metres, in steps of half a
 * percent.
 */
class Route(val name: String, private val distM: DoubleArray, private val eleM: DoubleArray) {
    init { require(distM.size == eleM.size && distM.size >= 2) { "a route needs at least two points" } }

    val lengthM get() = distM.last()
    val pointCount get() = distM.size
    val climbM: Double get() = (1 until eleM.size).sumOf { (eleM[it] - eleM[it - 1]).coerceAtLeast(0.0) }

    fun elevationAt(d: Double): Double {
        if (d <= 0) return eleM[0]
        if (d >= lengthM) return eleM.last()
        var lo = 0; var hi = distM.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (distM[mid] <= d) lo = mid else hi = mid }
        val span = distM[hi] - distM[lo]
        return if (span <= 0) eleM[lo] else eleM[lo] + (eleM[hi] - eleM[lo]) * (d - distM[lo]) / span
    }

    private val grades: DoubleArray by lazy {
        val n = Math.round(lengthM / STRETCH_M).toInt().coerceAtLeast(1)
        val each = lengthM / n
        val ends = DoubleArray(n + 1) { smoothAt(it * each) }
        DoubleArray(n) { if (lengthM < 1) 0.0 else Math.round((ends[it + 1] - ends[it]) / each * 200) / 2.0 }
    }

    /** Elevation averaged over [SMOOTH_M], less near the ends, so the first and last point keep theirs. */
    private fun smoothAt(d: Double): Double {
        val half = minOf(SMOOTH_M / 2, d, lengthM - d).coerceAtLeast(0.0)
        return (-3..3).sumOf { elevationAt(d + half * it / 3) } / 7
    }

    /** Grade in % of the stretch at a distance. */
    fun gradeAt(d: Double): Double = grades[(d / lengthM * grades.size).toInt().coerceIn(0, grades.size - 1)]

    fun reversed(): Route {
        val n = distM.size
        return Route("$name (reversed)", DoubleArray(n) { lengthM - distM[n - 1 - it] }, DoubleArray(n) { eleM[n - 1 - it] })
    }

    fun thereAndBack(): Route {
        val back = reversed()
        val n = distM.size
        val d = DoubleArray(2 * n - 1)
        val e = DoubleArray(2 * n - 1)
        for (i in 0 until n) { d[i] = distM[i]; e[i] = eleM[i] }
        for (i in 1 until n) { d[n - 1 + i] = lengthM + back.distM[i]; e[n - 1 + i] = back.eleM[i] }
        return Route("$name (there and back)", d, e)
    }

    companion object {
        const val SMOOTH_M = 60.0
        const val STRETCH_M = 100.0
        private const val EARTH_M = 6371000.0

        fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
            val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
            val h = Math.sin(dp / 2).let { it * it } + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2).let { it * it }
            return 2 * EARTH_M * Math.asin(Math.sqrt(h.coerceIn(0.0, 1.0)))
        }

        /** Reads track points (or route points when there is no track) that carry an elevation. */
        fun fromGpx(input: InputStream, fallbackName: String): Route {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = false
            f.isExpandEntityReferences = false
            try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) {}
            val doc = f.newDocumentBuilder().parse(input)
            val name = doc.getElementsByTagName("name").let { if (it.length > 0) it.item(0).textContent.trim() else "" }
                .ifBlank { fallbackName }
            var pts = doc.getElementsByTagName("trkpt")
            if (pts.length < 2) pts = doc.getElementsByTagName("rtept")
            val d = ArrayList<Double>(); val e = ArrayList<Double>()
            var lastLat = 0.0; var lastLon = 0.0; var acc = 0.0
            for (i in 0 until pts.length) {
                val p = pts.item(i) as Element
                val lat = p.getAttribute("lat").toDoubleOrNull() ?: continue
                val lon = p.getAttribute("lon").toDoubleOrNull() ?: continue
                val eles = p.getElementsByTagName("ele")
                val ele = if (eles.length > 0) eles.item(0).textContent.trim().toDoubleOrNull() else null
                if (ele == null) continue
                if (d.isNotEmpty()) {
                    val step = haversine(lastLat, lastLon, lat, lon)
                    if (step < 0.5) continue  // GPS jitter on the spot
                    acc += step
                }
                d += acc; e += ele; lastLat = lat; lastLon = lon
            }
            require(d.size >= 2) { "the GPX file has no track with elevations" }
            return Route(name, d.toDoubleArray(), e.toDoubleArray())
        }
    }
}
