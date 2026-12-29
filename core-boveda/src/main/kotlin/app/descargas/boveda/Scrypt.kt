package app.descargas.boveda

/**
 * scrypt (Percival 2009; RFC 7914), implementado aquí para probarlo pieza por pieza contra el RFC: Salsa20/8 (§3) → BlockMix
 * (§4) → ROMix (§5), con PBKDF2-HMAC-SHA256 (§11) a los dos lados. Trabaja en palabras de 32 bits little-endian para no
 * convertir bytes en el bucle caliente: N·2·2r llamadas a Salsa20/8 (≈ 1 millón con los parámetros de Cauce).
 *
 * Memory-hard: ROMix guarda las N versiones de X (128·r·N bytes = 32 MiB) y después las visita en un orden que depende de
 * los datos. Quien quiera gastar menos memoria tiene que recalcular, y el costo área×tiempo no baja (Percival 2009, §5).
 */
object Scrypt {
    /** Parámetros de Cauce: 128·8·2¹⁵ B = 32 MiB por intento. */
    const val N = 1 shl 15
    const val R = 8
    const val P = 1

    /** Las memorias de trabajo: X y su copia Y (2r bloques de 64 B), T (un bloque) y V (las N versiones de X). */
    internal class Memoria(val r: Int, val n: Int) {
        val x = IntArray(32 * r)
        val y = IntArray(32 * r)
        val t = IntArray(16)
        val v = IntArray(32 * r * n)
    }

    fun derivar(frase: ByteArray, sal: ByteArray, n: Int = N, r: Int = R, p: Int = P, largo: Int = 32): ByteArray {
        require(n >= 2 && n and (n - 1) == 0) { "N debe ser potencia de 2 y ≥ 2" }
        require(r >= 1 && p >= 1 && r.toLong() * p < (1 shl 30)) { "r·p fuera de rango (RFC 7914 §2)" }
        require(32L * r * n <= Int.MAX_VALUE) { "V no cabe en un arreglo: baja N o r" }
        val b = pbkdf2(frase, sal, 1, p * 128 * r)
        val m = Memoria(r, n)
        for (i in 0 until p) {
            aPalabras(b, i * 128 * r, m.x)
            romix(m)
            aBytes(m.x, b, i * 128 * r)
        }
        // V[0] = PBKDF2(frase, sal, 1): si quedara en la RAM, un volcado permitiría probar frases con UN solo HMAC cada una,
        // saltándose todo el costo de memoria. Se borra antes de soltarla.
        m.v.fill(0)
        m.x.fill(0)
        m.y.fill(0)
        return pbkdf2(frase, b, 1, largo).also { b.fill(0) }
    }

    /** PBKDF2-HMAC-SHA256 (RFC 8018 §5.2): T_i = U_1 ⊕ … ⊕ U_c, U_1 = HMAC(P, S ‖ INT(i)), U_j = HMAC(P, U_{j−1}). */
    fun pbkdf2(clave: ByteArray, sal: ByteArray, c: Int, largo: Int): ByteArray {
        require(c >= 1 && largo >= 0)
        val h = Hmac(clave)
        val salida = ByteArray(largo)
        var bloque = 1
        var p = 0
        while (p < largo) {
            val indice = byteArrayOf((bloque ushr 24).toByte(), (bloque ushr 16).toByte(), (bloque ushr 8).toByte(), bloque.toByte())
            var u = h.calcular(sal, indice)
            val t = u.copyOf()
            for (k in 2..c) {
                u = h.calcular(u)
                for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
            }
            val n = minOf(Cripto.HASH, largo - p)
            System.arraycopy(t, 0, salida, p, n)
            p += n
            bloque++
        }
        return salida
    }

    /** ROMix (§5): llena V con X, X←BlockMix(X), N veces; luego N veces j = Integerify(X) mod N, X←BlockMix(X ⊕ V[j]). */
    internal fun romix(m: Memoria) {
        val x = m.x
        val v = m.v
        val largo = 32 * m.r
        val mascara = m.n - 1
        for (i in 0 until m.n) {
            System.arraycopy(x, 0, v, i * largo, largo)
            blockMix(m)
        }
        val ultimo = (2 * m.r - 1) * 16 // Integerify: la primera palabra del último bloque de 64 B
        for (i in 0 until m.n) {
            val base = (x[ultimo] and mascara) * largo
            for (k in 0 until largo) x[k] = x[k] xor v[base + k]
            blockMix(m)
        }
    }

    /** BlockMix (§4): T = B[2r−1]; para cada i, T = Salsa20/8(T ⊕ B[i]) = Y[i]; salida Y pares y después Y impares. */
    internal fun blockMix(m: Memoria) {
        val b = m.x
        val y = m.y
        val t = m.t
        val r = m.r
        System.arraycopy(b, (2 * r - 1) * 16, t, 0, 16)
        for (i in 0 until 2 * r) {
            val o = i * 16
            for (k in 0 until 16) t[k] = t[k] xor b[o + k]
            salsa8(t)
            System.arraycopy(t, 0, y, (if (i and 1 == 0) i / 2 else r + i / 2) * 16, 16)
        }
        System.arraycopy(y, 0, b, 0, 32 * r)
    }

    /** Salsa20/8 (§3): 4 rondas dobles (columnas y filas) y la suma de la entrada. En su lugar, sobre 16 palabras. */
    internal fun salsa8(b: IntArray) {
        var x0 = b[0]; var x1 = b[1]; var x2 = b[2]; var x3 = b[3]
        var x4 = b[4]; var x5 = b[5]; var x6 = b[6]; var x7 = b[7]
        var x8 = b[8]; var x9 = b[9]; var x10 = b[10]; var x11 = b[11]
        var x12 = b[12]; var x13 = b[13]; var x14 = b[14]; var x15 = b[15]
        repeat(4) {
            x4 = x4 xor (x0 + x12).rotateLeft(7); x8 = x8 xor (x4 + x0).rotateLeft(9)
            x12 = x12 xor (x8 + x4).rotateLeft(13); x0 = x0 xor (x12 + x8).rotateLeft(18)
            x9 = x9 xor (x5 + x1).rotateLeft(7); x13 = x13 xor (x9 + x5).rotateLeft(9)
            x1 = x1 xor (x13 + x9).rotateLeft(13); x5 = x5 xor (x1 + x13).rotateLeft(18)
            x14 = x14 xor (x10 + x6).rotateLeft(7); x2 = x2 xor (x14 + x10).rotateLeft(9)
            x6 = x6 xor (x2 + x14).rotateLeft(13); x10 = x10 xor (x6 + x2).rotateLeft(18)
            x3 = x3 xor (x15 + x11).rotateLeft(7); x7 = x7 xor (x3 + x15).rotateLeft(9)
            x11 = x11 xor (x7 + x3).rotateLeft(13); x15 = x15 xor (x11 + x7).rotateLeft(18)
            x1 = x1 xor (x0 + x3).rotateLeft(7); x2 = x2 xor (x1 + x0).rotateLeft(9)
            x3 = x3 xor (x2 + x1).rotateLeft(13); x0 = x0 xor (x3 + x2).rotateLeft(18)
            x6 = x6 xor (x5 + x4).rotateLeft(7); x7 = x7 xor (x6 + x5).rotateLeft(9)
            x4 = x4 xor (x7 + x6).rotateLeft(13); x5 = x5 xor (x4 + x7).rotateLeft(18)
            x11 = x11 xor (x10 + x9).rotateLeft(7); x8 = x8 xor (x11 + x10).rotateLeft(9)
            x9 = x9 xor (x8 + x11).rotateLeft(13); x10 = x10 xor (x9 + x8).rotateLeft(18)
            x12 = x12 xor (x15 + x14).rotateLeft(7); x13 = x13 xor (x12 + x15).rotateLeft(9)
            x14 = x14 xor (x13 + x12).rotateLeft(13); x15 = x15 xor (x14 + x13).rotateLeft(18)
        }
        b[0] += x0; b[1] += x1; b[2] += x2; b[3] += x3
        b[4] += x4; b[5] += x5; b[6] += x6; b[7] += x7
        b[8] += x8; b[9] += x9; b[10] += x10; b[11] += x11
        b[12] += x12; b[13] += x13; b[14] += x14; b[15] += x15
    }

    // ── Envolturas en bytes, solo para comparar cada pieza con su vector del RFC (§8, §9, §10) ──

    internal fun salsa8(entrada: ByteArray): ByteArray {
        val w = IntArray(16)
        aPalabras(entrada, 0, w)
        salsa8(w)
        return ByteArray(64).also { aBytes(w, it, 0) }
    }

    internal fun blockMix(entrada: ByteArray, r: Int): ByteArray {
        val m = Memoria(r, 2)
        aPalabras(entrada, 0, m.x)
        blockMix(m)
        return ByteArray(128 * r).also { aBytes(m.x, it, 0) }
    }

    internal fun romix(entrada: ByteArray, r: Int, n: Int): ByteArray {
        val m = Memoria(r, n)
        aPalabras(entrada, 0, m.x)
        romix(m)
        return ByteArray(128 * r).also { aBytes(m.x, it, 0) }
    }

    private fun aPalabras(b: ByteArray, desde: Int, x: IntArray) {
        for (i in x.indices) {
            val o = desde + 4 * i
            x[i] = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
                ((b[o + 2].toInt() and 0xff) shl 16) or (b[o + 3].toInt() shl 24)
        }
    }

    private fun aBytes(x: IntArray, b: ByteArray, desde: Int) {
        for (i in x.indices) {
            val o = desde + 4 * i
            val w = x[i]
            b[o] = w.toByte(); b[o + 1] = (w ushr 8).toByte(); b[o + 2] = (w ushr 16).toByte(); b[o + 3] = (w ushr 24).toByte()
        }
    }
}
