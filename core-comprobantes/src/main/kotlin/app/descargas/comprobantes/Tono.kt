package app.descargas.comprobantes

import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * El color de la app de pagos, sacado de la PROPIA captura y no de un recurso de marca: el fondo saturado a
 * los lados de la tarjeta (el morado de Yape; con Plin saldría su turquesa). Así la pantalla "se siente" de la app sin copiar
 * su logo ni su diseño (una app no oficial idéntica a una de pagos es lo que hace el phishing).
 * Mezclas en Oklab (B. Ottosson, 2020, bottosson.github.io/posts/oklab): perceptualmente uniforme; el camino del color de
 * Cauce al morado no pasa por el gris sucio que da mezclar en sRGB.
 */
object Tono {
    private fun sat(p: Int): Int {
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    /**
     * Mediana por canal de los píxeles saturados (≥ 60) de las dos franjas de margen (1,5 % y 98,5 % del ancho) a la altura de
     * la tarjeta: robusta a la ilustración, al texto y a los bordes. null si no hay fondo de color (pantalla sin tarjeta).
     */
    fun deCaptura(chico: Lienzo, caja: Caja?): Int? {
        val w = chico.ancho
        val xs = intArrayOf((w * 0.015).toInt(), minOf(w - 1, (w * 0.985).toInt()))
        val y0 = caja?.y0 ?: 0
        val y1 = caja?.y1 ?: chico.alto
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (y in y0 until y1) for (x in xs) {
            val p = chico.px[y * w + x]
            if (sat(p) < 60) continue
            rs += (p shr 16) and 0xFF; gs += (p shr 8) and 0xFF; bs += p and 0xFF
        }
        if (rs.size < 8) return null
        fun med(l: MutableList<Int>) = l.sorted()[l.size / 2]
        return (0xFF shl 24) or (med(rs) shl 16) or (med(gs) shl 8) or med(bs)
    }

    private fun lineal(c: Int): Double { val v = c / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
    private fun gamma(v: Double): Int {
        val c = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055
        return (c * 255).roundToInt().coerceIn(0, 255)
    }

    /** ARGB → (L, a, b) de Oklab (matrices del artículo original). */
    fun aOklab(argb: Int): DoubleArray {
        val r = lineal((argb shr 16) and 0xFF); val g = lineal((argb shr 8) and 0xFF); val b = lineal(argb and 0xFF)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s)
    }

    fun deOklab(L: Double, A: Double, B: Double, alfa: Int = 0xFF): Int {
        val l = (L + 0.3963377774 * A + 0.2158037573 * B).pow(3)
        val m = (L - 0.1055613458 * A - 0.0638541728 * B).pow(3)
        val s = (L - 0.0894841775 * A - 1.2914855480 * B).pow(3)
        val r = gamma(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s)
        val g = gamma(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s)
        val b = gamma(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
        return (alfa shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** De `a` a `b` en Oklab; t ∈ [0, 1]. */
    fun mezclar(a: Int, b: Int, t: Float): Int {
        val x = aOklab(a); val y = aOklab(b); val u = t.coerceIn(0f, 1f).toDouble()
        return deOklab(x[0] + (y[0] - x[0]) * u, x[1] + (y[1] - x[1]) * u, x[2] + (y[2] - x[2]) * u)
    }

    /** El mismo tono con otra luminosidad perceptual (dL en [−1, 1]): el morado profundo del fondo, el claro de los títulos. */
    fun luz(c: Int, dL: Double): Int { val o = aOklab(c); return deOklab((o[0] + dL).coerceIn(0.0, 1.0), o[1], o[2]) }

    /** Contraste WCAG 2 entre dos colores (1 a 21): el texto blanco sobre el morado debe pasar 4,5. */
    fun contraste(a: Int, b: Int): Double {
        fun lum(c: Int) = 0.2126 * lineal((c shr 16) and 0xFF) + 0.7152 * lineal((c shr 8) and 0xFF) + 0.0722 * lineal(c and 0xFF)
        val x = lum(a); val y = lum(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }
}
