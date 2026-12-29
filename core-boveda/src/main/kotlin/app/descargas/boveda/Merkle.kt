package app.descargas.boveda

/**
 * Árbol de Merkle del índice con la estructura de Certificate Transparency (RFC 6962
 * §2.1; verificación de RFC 9162 §2.1.3.2). Hoja = SHA-256(0x00 ‖ dato) y nodo = SHA-256(0x01 ‖ izq ‖ der): los prefijos
 * distintos impiden hacer pasar un nodo por hoja. Se corta en la mayor potencia de 2 menor que n, lo que evita el fallo de
 * duplicar la última hoja (CVE-2012-2459 de Bitcoin: dos listas distintas con la misma raíz). La raíz compromete el conjunto
 * completo; una prueba de inclusión demuestra que un manifiesto está en él con ⌈log₂ n⌉ hashes.
 */
object Merkle {
    fun hoja(dato: ByteArray): ByteArray = Cripto.sha256(byteArrayOf(0), dato)

    fun nodo(izq: ByteArray, der: ByteArray): ByteArray = Cripto.sha256(byteArrayOf(1), izq, der)

    /** MTH de RFC 6962 sobre hashes de hoja ya calculados. Árbol vacío: SHA-256 de la cadena vacía. O(n) hashes. */
    fun raiz(hojas: List<ByteArray>): ByteArray = if (hojas.isEmpty()) Cripto.sha256() else mth(hojas, 0, hojas.size)

    /** Camino de inclusión de la hoja [m] (PATH de RFC 6962 §2.1.1), de abajo hacia arriba. */
    fun prueba(hojas: List<ByteArray>, m: Int): List<ByteArray> {
        require(m in hojas.indices) { "la hoja $m no está en un árbol de ${hojas.size}" }
        val r = ArrayList<ByteArray>()
        camino(hojas, 0, hojas.size, m, r)
        return r
    }

    /** Verificación de RFC 9162 §2.1.3.2: recompone la raíz desde la hoja y el camino, sin ver las demás hojas. */
    fun verificar(hoja: ByteArray, m: Int, n: Int, camino: List<ByteArray>, raiz: ByteArray): Boolean {
        if (m < 0 || m >= n) return false
        var fn = m.toLong()
        var sn = n - 1L
        var r = hoja
        for (p in camino) {
            if (sn == 0L) return false
            if (fn and 1L == 1L || fn == sn) {
                r = nodo(p, r)
                while (fn and 1L == 0L && fn != 0L) {
                    fn = fn shr 1
                    sn = sn shr 1
                }
            } else {
                r = nodo(r, p)
            }
            fn = fn shr 1
            sn = sn shr 1
        }
        return sn == 0L && Cripto.iguales(r, raiz)
    }

    private fun mth(h: List<ByteArray>, desde: Int, hasta: Int): ByteArray {
        val n = hasta - desde
        if (n == 1) return h[desde]
        val k = Integer.highestOneBit(n - 1)
        return nodo(mth(h, desde, desde + k), mth(h, desde + k, hasta))
    }

    private fun camino(h: List<ByteArray>, desde: Int, hasta: Int, m: Int, r: MutableList<ByteArray>) {
        val n = hasta - desde
        if (n == 1) return
        val k = Integer.highestOneBit(n - 1)
        if (m < k) {
            camino(h, desde, desde + k, m, r)
            r += mth(h, desde + k, hasta)
        } else {
            camino(h, desde + k, hasta, m - k, r)
            r += mth(h, desde, desde + k)
        }
    }
}
