package app.descargas.comprobantes

/**
 * Memoria de lo que ya se leyó: el mismo teléfono dibuja la misma etiqueta ("Nro. de operación"), el mismo dígito o el mismo
 * nombre de contacto con los mismos píxeles. La 1.ª vez lo lee la red neuronal; después se reconoce por su HUELLA: la tinta
 * del segmento reducida a 12 px de alto (promedio por área, umbral 0,376), en bits. Dos huellas son la misma si difieren
 * en ≤ 3 % de sus bits (distancia de Hamming = XOR + bitCount por cada 64 bits). Cubeta = (ancho de la huella, alto del
 * segmento ÷ 4): solo se compara con lo de la misma forma.
 * Medido en la PC (40 capturas reales): 35–41 % de los segmentos salen de la memoria y, auditados contra la red, 0 distintos.
 */
class Memoria(private val tolerancia: Double = 0.03) {
    private class Entrada(val bits: LongArray, val texto: String, val confianza: Float)

    private val cubetas = HashMap<Long, MutableList<Entrada>>()
    var tamano = 0
        private set

    class Huella(val clave: Long, val bits: LongArray, val nbits: Int)

    fun huella(img: Lienzo, caja: Caja): Huella {
        val h = ALTO
        val w = maxOf(2, Math.round(h * caja.ancho.toDouble() / maxOf(1, caja.alto)).toInt())
        val bits = LongArray((w * h + 63) / 64)
        val sy = caja.alto.toDouble() / h
        val sx = caja.ancho.toDouble() / w
        for (j in 0 until h) {
            val ya = caja.y0 + (j * sy).toInt()
            val yb = maxOf(ya + 1, caja.y0 + ((j + 1) * sy).toInt()).coerceAtMost(img.alto)
            for (i in 0 until w) {
                val xa = caja.x0 + (i * sx).toInt()
                val xb = maxOf(xa + 1, caja.x0 + ((i + 1) * sx).toInt()).coerceAtMost(img.ancho)
                var tinta = 0
                var total = 0
                for (y in ya until yb) {
                    val fila = y * img.ancho
                    for (x in xa until xb) { total++; if ((img.px[fila + x] shr 8) and 0xFF < 160) tinta++ }
                }
                if (total > 0 && tinta * 255 > 96 * total) {
                    val k = j * w + i
                    bits[k ushr 6] = bits[k ushr 6] or (1L shl (k and 63))
                }
            }
        }
        val clave = (w.toLong() shl 32) or Math.round(caja.alto / 4.0)
        return Huella(clave, bits, w * h)
    }

    /** Lo leído antes para una huella casi igual, o null. */
    fun buscar(h: Huella): Pair<String, Float>? {
        val limite = (tolerancia * h.nbits).toInt()
        for (e in cubetas[h.clave] ?: return null) {
            var d = 0
            for (k in h.bits.indices) { d += java.lang.Long.bitCount(h.bits[k] xor e.bits[k]); if (d > limite) break }
            if (d <= limite) return e.texto to e.confianza
        }
        return null
    }

    fun guardar(h: Huella, texto: String, confianza: Float) {
        cubetas.getOrPut(h.clave) { ArrayList() } += Entrada(h.bits, texto, confianza)
        tamano++
    }

    /** Una línea por entrada: clave, bits en hexadecimal, confianza y texto (sin tabuladores ni saltos). */
    fun guardarComo(): String = buildString {
        for ((clave, lista) in cubetas) for (e in lista) {
            append(clave).append('\t').append(e.bits.joinToString(",") { java.lang.Long.toHexString(it) })
            append('\t').append(e.confianza).append('\t').append(e.texto.replace('\t', ' ').replace('\n', ' ')).append('\n')
        }
    }

    fun cargar(texto: String) {
        for (l in texto.lineSequence()) {
            val c = l.split('\t')
            if (c.size < 4) continue
            val bits = c[1].split(',').map { java.lang.Long.parseUnsignedLong(it, 16) }.toLongArray()
            cubetas.getOrPut(c[0].toLong()) { ArrayList() } += Entrada(bits, c[3], c[2].toFloatOrNull() ?: 0f)
            tamano++
        }
    }

    companion object { const val ALTO = 12 }
}
