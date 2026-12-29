package app.descargas.boveda

/**
 * Aritmética en GF(2⁸) con el polinomio de AES x⁸+x⁴+x³+x+1 (0x11b) y, encima, el reparto de secretos de Shamir
 *. Sin tablas ni ramas que dependan de los datos: el tiempo no revela el secreto (las
 * tablas log/exp dejan huella en la caché del procesador). Las tablas viven solo en las pruebas, como oráculo independiente.
 */
object Gf256 {
    /** a·b: multiplicación «del campesino ruso» con máscaras en vez de if, siempre 8 vueltas. */
    fun mul(a: Int, b: Int): Int {
        var r = 0
        var x = a
        var y = b
        repeat(8) {
            r = r xor (-(y and 1) and x)                 // si el bit bajo de b es 1, suma a (sin rama)
            x = (x shl 1) xor (-(x ushr 7) and 0x11b)   // a·x, reducido módulo 0x11b (sin rama)
            y = y ushr 1
        }
        return r
    }

    /** a⁻¹ = a²⁵⁴, porque el grupo multiplicativo tiene orden 255 (a²⁵⁵ = 1); 0 ↦ 0. Secuencia fija de 13 productos. */
    fun inv(a: Int): Int {
        var p = mul(a, a)
        var r = p
        repeat(6) {
            p = mul(p, p)
            r = mul(r, p)
        }
        return r
    }

    fun div(a: Int, b: Int): Int {
        require(b != 0) { "división entre 0 en GF(2⁸)" }
        return mul(a, inv(b))
    }
}

/**
 * Shamir k-de-n byte a byte sobre GF(2⁸): cada byte del secreto es el término independiente a₀ de un polinomio de grado
 * k−1 con los demás coeficientes al azar; la parte x es (x, P(x)). Con k partes se recupera a₀ (Lagrange en 0); con k−1, el
 * secreto queda uniforme: cualquier valor es igual de probable (secreto perfecto, Shamir 1979).
 */
object Shamir {
    class Parte(val x: Int, val y: ByteArray)

    fun partir(secreto: ByteArray, n: Int = 3, k: Int = 2, azar: (Int) -> ByteArray = Cripto::azar): List<Parte> {
        require(k in 2..n && n <= 255) { "se pide 2 ≤ k ≤ n ≤ 255" }
        val m = secreto.size
        val coef = azar((k - 1) * m)
        val partes = (1..n).map { x ->
            Parte(x, ByteArray(m) { i ->
                var y = 0 // Horner: P(x) = a₀ + x·(a₁ + x·(a₂ + …))
                for (j in k - 1 downTo 1) y = Gf256.mul(y xor (coef[(j - 1) * m + i].toInt() and 0xff), x)
                (y xor (secreto[i].toInt() and 0xff)).toByte()
            })
        }
        coef.fill(0)
        return partes
    }

    /** Lagrange en x = 0: a₀ = Σⱼ yⱼ·Πₘ≠ⱼ xₘ/(xⱼ ⊕ xₘ) (en GF(2⁸) restar es ⊕). Una parte alterada da OTRO secreto, sin aviso. */
    fun combinar(partes: List<Parte>): ByteArray {
        require(partes.size >= 2) { "hacen falta al menos 2 partes" }
        val xs = IntArray(partes.size) { partes[it].x }
        require(xs.all { it in 1..255 } && xs.distinct().size == xs.size) { "x repetidas o fuera de 1..255" }
        val m = partes[0].y.size
        require(partes.all { it.y.size == m }) { "partes de largos distintos" }
        val l = IntArray(partes.size) { j ->
            var num = 1
            var den = 1
            for (t in xs.indices) if (t != j) {
                num = Gf256.mul(num, xs[t])
                den = Gf256.mul(den, xs[j] xor xs[t])
            }
            Gf256.div(num, den)
        }
        return ByteArray(m) { i ->
            var s = 0
            for (j in partes.indices) s = s xor Gf256.mul(l[j], partes[j].y[i].toInt() and 0xff)
            s.toByte()
        }
    }
}
