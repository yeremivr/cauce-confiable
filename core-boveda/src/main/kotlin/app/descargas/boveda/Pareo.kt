package app.descargas.boveda

import java.math.BigInteger

/**
 * X25519 (RFC 7748 §5): el acuerdo de llaves de Curve25519. Cada lado elige 32 B al azar, publica k·9 y multiplica la
 * pública del otro por su privada: los dos llegan al mismo número sin que ese número viaje. Escalera de Montgomery de 255
 * pasos sobre BigInteger, módulo p = 2²⁵⁵ − 19: alcanza para emparejar (unos ms), pero NO es de tiempo constante, así que
 * cada privada se usa una sola vez y se descarta. Oráculo: los vectores de §5.2 y §6.1 (PruebasPareo).
 */
object X25519 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24: BigInteger = BigInteger.valueOf(121665) // (486662 − 2) / 4
    val BASE: ByteArray = ByteArray(32).also { it[0] = 9 }

    fun privada(): ByteArray = Cripto.azar(32)

    fun publica(privada: ByteArray): ByteArray = multiplicar(privada, BASE)

    /** k·u. k va recortado (bits 0–2 y 255 en cero, 254 en uno: múltiplo de 8, esquiva el subgrupo pequeño); u, sin su bit 255. */
    fun multiplicar(k: ByteArray, u: ByteArray): ByteArray {
        require(k.size == 32 && u.size == 32) { "X25519 usa 32 B" }
        val e = k.copyOf()
        e[0] = (e[0].toInt() and 248).toByte()
        e[31] = ((e[31].toInt() and 127) or 64).toByte()
        val x1 = leer(u.copyOf().also { it[31] = (it[31].toInt() and 127).toByte() }).mod(P)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var cambio = 0
        for (t in 254 downTo 0) {
            val bit = (e[t ushr 3].toInt() ushr (t and 7)) and 1
            cambio = cambio xor bit
            if (cambio == 1) {
                val x = x2
                x2 = x3
                x3 = x
                val z = z2
                z2 = z3
                z3 = z
            }
            cambio = bit
            val a = x2.add(z2)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2)
            val bb = b.multiply(b).mod(P)
            val ee = aa.subtract(bb)
            val da = x3.subtract(z3).multiply(a).mod(P)
            val cb = x3.add(z3).multiply(b).mod(P)
            x3 = da.add(cb).pow(2).mod(P)
            z3 = x1.multiply(da.subtract(cb).pow(2)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = ee.multiply(aa.add(A24.multiply(ee))).mod(P)
        }
        if (cambio == 1) {
            x2 = x3
            z2 = z3
        }
        // x2 / z2 = x2 · z2^(p−2) (Fermat). Con z2 = 0 (punto de orden bajo) sale 0: Pareo lo rechaza.
        return escribir(x2.multiply(z2.modPow(P.subtract(BigInteger.valueOf(2)), P)).mod(P))
    }

    /** Little-endian, como manda §5. */
    private fun leer(b: ByteArray) = BigInteger(1, b.reversedArray())

    private fun escribir(x: BigInteger): ByteArray {
        val be = x.toByteArray()
        val r = ByteArray(32)
        for (i in 0 until minOf(32, be.size)) r[i] = be[be.size - 1 - i]
        return r
    }
}

/**
 * Emparejar la PC sin escribir códigos: tres mensajes y un número de 6 cifras.
 *   PC → teléfono   PAR_HOLA   versión ‖ C          C = SHA-256("cauce-compromiso" ‖ Ppc ‖ nPC)
 *   teléfono → PC   PAR_TEL    Ptel ‖ nTel
 *   PC → teléfono   PAR_PC     Ppc ‖ nPC            (el teléfono comprueba C)
 * Luego, cada lado por su cuenta: K = HKDF(X25519(propia, ajena), nPC ‖ nTel, "cauce-par" ‖ Ppc ‖ Ptel, 16 B) y el número =
 * los primeros 4 B de HMAC(K, "cauce-numero") módulo 10⁶. La persona mira que el teléfono y la PC muestren el MISMO número
 * y lo confirma en el teléfono, que recién entonces guarda K y entrega la parte 2.
 *
 * Por qué alcanza un número de 6 cifras: quien se meta en medio (otra máquina en la misma Wi-Fi) tiene dos conversaciones,
 * y en las dos debe fijar su llave ANTES de conocer la del otro: ante el teléfono, por el compromiso que manda primero; ante
 * la PC, porque la PC ya se comprometió y revela al final. Los dos números le salen al azar: coinciden con probabilidad
 * 10⁻⁶. Para que no pueda repetir hasta acertar, cada lado da UN intento por vez: el teléfono por cada toque de «Conectar
 * mi PC» y la PC hasta que la persona pide otro. Es el compromiso de ZRTP (RFC 6189) con la comparación numérica que usa
 * el emparejamiento seguro de Bluetooth.
 */
object Pareo {
    const val VERSION = 1
    const val NONCE = 16

    class Derivado(val k: ByteArray, val numero: String)

    fun compromiso(publicaPc: ByteArray, nPc: ByteArray): ByteArray = Cripto.sha256("cauce-compromiso".toByteArray(), publicaPc, nPc)

    /** K y el número. null si el punto compartido es cero (RFC 7748 §6.1: la pública ajena era de orden bajo). */
    fun derivar(propia: ByteArray, ajena: ByteArray, publicaPc: ByteArray, publicaTel: ByteArray, nPc: ByteArray, nTel: ByteArray): Derivado? {
        val compartido = X25519.multiplicar(propia, ajena)
        if (compartido.all { it == 0.toByte() }) return null
        val k = Cripto.hkdf(compartido, nPc + nTel, "cauce-par".toByteArray() + publicaPc + publicaTel, 16)
        compartido.fill(0)
        return Derivado(k, numero(k))
    }

    fun numero(k: ByteArray): String {
        val h = Cripto.hmac(k, "cauce-numero".toByteArray())
        val n = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
        return "%06d".format(n % 1_000_000)
    }

    /** La prueba de que el lado [quien] («tel» o «pc») terminó con la misma K. */
    fun listo(k: ByteArray, quien: String): ByteArray = Cripto.hmac(k, "cauce-listo-$quien".toByteArray()).copyOf(16)
}
