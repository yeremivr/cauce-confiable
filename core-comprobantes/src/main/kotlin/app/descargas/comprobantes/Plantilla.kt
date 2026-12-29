package app.descargas.comprobantes

/**
 * Lectura de un comprobante por PLANTILLA, sin detector neuronal (medido en la PC con 40
 * capturas de Yape). El comprobante no es texto libre: es
 * una tarjeta blanca sobre el fondo de color de la app, con filas de texto. Cada etapa le quita trabajo a la siguiente:
 *  0. el NOMBRE del archivo dice la app (varias marcas escriben el paquete): ni se abre la imagen si no es de pagos;
 *  1. en la miniatura a 1/8 (la da la DCT del JPEG: `inSampleSize=8`), la tarjeta sale de dos franjas por fila;
 *  2. dentro de la tarjeta, las líneas salen de PROYECCIONES de tinta (suma por fila, huecos por columna).
 * Quien llama decodifica (Android) y lee cada segmento con el reconocedor; este núcleo no sabe de Android ni de ONNX.
 */

/** Imagen en memoria: píxeles ARGB por filas (lo que da `Bitmap.getPixels`). */
class Lienzo(val ancho: Int, val alto: Int, val px: IntArray) {
    init { require(px.size >= ancho * alto) }
    fun verde(x: Int, y: Int) = (px[y * ancho + x] shr 8) and 0xFF
}

/** Rectángulo [y0, y1) × [x0, x1) en píxeles de la imagen a la que se refiere. */
data class Caja(val y0: Int, val y1: Int, val x0: Int, val x1: Int) {
    val alto get() = y1 - y0
    val ancho get() = x1 - x0
}

enum class AppPago { YAPE, PLIN, BCP, INTERBANK, BBVA, SCOTIABANK, BANCO_NACION }

object Plantilla {
    /** Fragmentos del NOMBRE del archivo de captura por app. Algunas marcas: `Screenshot_…_com_bcp_innovacxion_yapeapp_…`; Xiaomi:
     *  `…_com.bcp.innovacxion.yapeapp.jpg`; Samsung escribe la etiqueta (`…_Yape.jpg`). Lista blanca. */
    private val NOMBRES = listOf(
        AppPago.YAPE to Regex("yapeapp|_yape[._]", RegexOption.IGNORE_CASE),
        AppPago.PLIN to Regex("plin", RegexOption.IGNORE_CASE),
        AppPago.INTERBANK to Regex("interbank", RegexOption.IGNORE_CASE),
        AppPago.BBVA to Regex("bbva", RegexOption.IGNORE_CASE),
        AppPago.SCOTIABANK to Regex("scotiabank", RegexOption.IGNORE_CASE),
        AppPago.BANCO_NACION to Regex("bancodelanacion|pe[._]com[._]bn[._]|banco ?de ?la ?naci", RegexOption.IGNORE_CASE),
        AppPago.BCP to Regex("com[._]bcp[._]bank|_bcp[._]", RegexOption.IGNORE_CASE),
    )

    /** App de pagos según el nombre del archivo, o null (la captura no es de una app de pagos: no se abre). */
    fun app(nombreArchivo: String): AppPago? = NOMBRES.firstOrNull { it.second.containsMatchIn(nombreArchivo) }?.first

    private fun blanco(p: Int) = ((p shr 16) and 0xFF) > 235 && ((p shr 8) and 0xFF) > 235 && (p and 0xFF) > 235

    /**
     * La tarjeta blanca en la MINIATURA (a 1/8): filas donde las dos franjas del margen interior (5,5 % y 94,5 % del ancho,
     * antes de que empiece el texto) son blancas; el tramo más largo gana y debe cubrir ≥ 25 % del alto; afuera, a la
     * izquierda, el fondo es de color saturado (el morado de Yape). O(alto): ~3 píxeles por franja y fila.
     */
    fun tarjeta(chico: Lienzo): Caja? {
        val w = chico.ancho
        val h = chico.alto
        val xi = (w * 0.055).toInt()
        val xd = (w * 0.945).toInt()
        if (xi < 1 || xd + 1 >= w) return null
        fun franja(y: Int, x: Int) = blanco(chico.px[y * w + x - 1]) && blanco(chico.px[y * w + x]) && blanco(chico.px[y * w + x + 1])
        var mejorIni = 0
        var mejorFin = 0
        var ini = -1
        for (y in 0 until h) {
            if (franja(y, xi) && franja(y, xd)) {
                if (ini < 0) ini = y
                if (y + 1 - ini > mejorFin - mejorIni) { mejorIni = ini; mejorFin = y + 1 }
            } else ini = -1
        }
        if (mejorFin - mejorIni < h * 0.25) return null
        val xf = maxOf(1, (w * 0.015).toInt())
        var sat = 0L
        for (y in mejorIni until mejorFin) {
            val p = chico.px[y * w + xf]
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            sat += maxOf(r, g, b) - minOf(r, g, b)
        }
        if (sat < 60L * (mejorFin - mejorIni)) return null
        val ym = (mejorIni + mejorFin) / 2
        var x0 = 0
        while (x0 < w && !blanco(chico.px[ym * w + x0])) x0++
        var x1 = w
        while (x1 > 0 && !blanco(chico.px[ym * w + x1 - 1])) x1--
        return Caja(mejorIni, mejorFin, x0, x1)
    }

    /** Tinta = canal verde < 160: texto oscuro y morado sí; el turquesa de "Compartir", las casillas grises y los
     *  separadores claros, no (medido: así "Compartir" ni se lee). */
    private const val TINTA = 160

    /**
     * Segmentos de texto dentro de `caja` (en coordenadas de `img`), por proyección. `escala` = píxeles de `img` por píxel
     * de una pantalla de 1080 de ancho (1/2 resolución = 0,5): los umbrales están medidos a 1080.
     * Fila con tinta → banda; banda de < 8 px (separador) o con tinta en > 85 % de las columnas (borde) → fuera; en cada
     * banda, un hueco de tinta mayor que ~1 letra (0,9 × alto) separa segmentos ("Nro. de celular" | "*** *** 111").
     */
    fun segmentos(img: Lienzo, caja: Caja, escala: Double = img.ancho / 1080.0): List<Caja> {
        val y0 = caja.y0.coerceIn(0, img.alto); val y1 = caja.y1.coerceIn(y0, img.alto)
        val x0 = caja.x0.coerceIn(0, img.ancho); val x1 = caja.x1.coerceIn(x0, img.ancho)
        val ancho = x1 - x0
        if (ancho <= 0) return emptyList()
        val conTinta = BooleanArray(y1 - y0) { dy ->
            val fila = (y0 + dy) * img.ancho
            var x = x0
            var hay = false
            while (x < x1) { if ((img.px[fila + x] shr 8) and 0xFF < TINTA) { hay = true; break }; x++ }
            hay
        }
        val salida = ArrayList<Caja>()
        val columnas = BooleanArray(ancho)
        var y = 0
        while (y < conTinta.size) {
            if (!conTinta[y]) { y++; continue }
            val ya = y
            while (y < conTinta.size && conTinta[y]) y++
            val alto = y - ya
            java.util.Arrays.fill(columnas, false)
            var usadas = 0
            for (yy in y0 + ya until y0 + y) {
                val fila = yy * img.ancho
                for (dx in 0 until ancho) if (!columnas[dx] && (img.px[fila + x0 + dx] shr 8) and 0xFF < TINTA) { columnas[dx] = true; usadas++ }
            }
            if (alto < 8 * escala || usadas > 0.85 * ancho) continue
            val hueco = maxOf((10 * escala).toInt(), (alto * 0.9).toInt())
            var x = 0
            while (x < ancho) {
                if (!columnas[x]) { x++; continue }
                val xa = x
                var vacio = 0
                while (x < ancho && vacio < hueco) { vacio = if (columnas[x]) 0 else vacio + 1; x++ }
                val xb = x - vacio
                if (xb - xa >= 4 * escala) salida += Caja(y0 + ya, y0 + y, x0 + xa, x0 + xb)
            }
        }
        return salida
    }

    /** Cuánto trabajo se ahorró (para los bancos): segmentos por la red, por la memoria y tarjetas cortadas temprano. */
    class Cuenta { var red = 0; var memoria = 0; var cortes = 0 }

    /**
     * Texto que cambia de un comprobante a otro por UN dígito (fecha, hora, monto, n.º de operación): su huella difiere en
     * ≤ 3 % de los bits y la memoria confundió "26 set. 2026" con "28 set. 2026" (confusión real).
     * Nunca sale de la memoria ni se guarda en ella: siempre la red. Los dígitos sueltos del código de seguridad (1–2
     * caracteres) sí: dos dígitos distintos difieren en mucho más del 3 %.
     */
    fun variable(t: String) = t.length > 2 && t.any { it.isDigit() }

    private val TITULO = Regex("yape|pagaste|plin|transferencia|enviaste|recibiste", RegexOption.IGNORE_CASE)

    /**
     * Lee los segmentos de arriba abajo: primero la MEMORIA (huella), si no `ocr`, que además se guarda. SALIDA TEMPRANA:
     * al pasar de la primera fila, si lo leído no parece el título de un comprobante, se corta (pantallas de Yape que no
     * lo son: inicio, movimientos). Devuelve las filas de texto, o null si se cortó.
     */
    fun leer(img: Lienzo, segs: List<Caja>, memoria: Memoria, cuenta: Cuenta, ocr: (Caja) -> Pair<String, Float>): List<List<String>>? {
        val textos = arrayOfNulls<String>(segs.size)
        val orden = segs.indices.sortedWith(compareBy({ segs[it].y0 }, { segs[it].x0 }))
        var revisar = true
        for ((n, i) in orden.withIndex()) {
            val c = segs[i]
            if (revisar && n > 0 && c.y0 > segs[orden[0]].y0 + 2 * c.alto) {
                val primeras = orden.subList(0, n).joinToString(" ") { textos[it] ?: "" }
                if (!TITULO.containsMatchIn(primeras)) { cuenta.cortes++; return null }
                revisar = false
            }
            val h = memoria.huella(img, c)
            val visto = memoria.buscar(h)?.takeUnless { variable(it.first) }
            textos[i] = if (visto != null) { cuenta.memoria++; visto.first } else {
                val (t, conf) = ocr(c)
                if (!variable(t)) memoria.guardar(h, t, conf)
                cuenta.red++
                t
            }
        }
        return filas(segs).map { f -> f.map { textos[it] ?: "" } }
    }

    /** Segmentos de la misma fila (centros a menos de 0,6 × alto), de izquierda a derecha. Índices sobre `cajas`. */
    fun filas(cajas: List<Caja>): List<List<Int>> {
        val orden = cajas.indices.sortedWith(compareBy({ cajas[it].y0 }, { cajas[it].x0 }))
        val filas = ArrayList<MutableList<Int>>()
        var centro = Double.NaN
        for (i in orden) {
            val c = cajas[i]
            val cy = (c.y0 + c.y1) / 2.0
            if (filas.isNotEmpty() && kotlin.math.abs(centro - cy) < c.alto * 0.6) filas.last() += i
            else { filas += mutableListOf(i); centro = cy }
        }
        return filas.map { f -> f.sortedBy { cajas[it].x0 } }
    }
}
