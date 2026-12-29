package app.descargas.boveda

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Troceado por contenido (CDC): el corte depende de los últimos 64 bytes, no de la
 * posición, así que insertar un byte al inicio de un archivo solo cambia el trozo que lo contiene y el resto se reutiliza.
 * Normalizado de nivel 2 (FastCDC, Xia et al. 2016): antes de la media se pide una condición más difícil (más bits en 0) y
 * después una más fácil, lo que concentra los tamaños alrededor de la media; y no se evalúa nada antes del mínimo.
 */
interface Troceador {
    val minimo: Int
    val media: Int
    val maximo: Int

    /**
     * Largo del trozo que empieza en [desde], con los datos disponibles hasta [hasta] (exclusivo). Quien llama garantiza
     * `hasta − desde ≥ maximo` salvo al final del archivo. Devuelve un largo entre [minimo] y [maximo] (menos solo al final).
     */
    fun corte(datos: ByteArray, desde: Int, hasta: Int): Int
}

/** Largos de los trozos de un arreglo completo (pruebas y archivos pequeños). */
fun Troceador.largos(datos: ByteArray, desde: Int = 0, hasta: Int = datos.size): List<Int> {
    val r = ArrayList<Int>()
    var p = desde
    while (p < hasta) {
        val n = corte(datos, p, hasta)
        r += n
        p += n
    }
    return r
}

/** Recorre un flujo en trozos con un búfer de 2·máximo: entrega (búfer, desde, largo) de cada trozo, en orden. */
fun Troceador.recorrer(entrada: InputStream, alTrozo: (ByteArray, Int, Int) -> Unit) {
    val buf = ByteArray(2 * maximo)
    var ini = 0
    var fin = 0
    var agotado = false
    while (true) {
        if (!agotado && fin - ini < maximo) {
            if (ini > 0) {
                System.arraycopy(buf, ini, buf, 0, fin - ini)
                fin -= ini
                ini = 0
            }
            while (fin < buf.size) {
                val n = entrada.read(buf, fin, buf.size - fin)
                if (n < 0) {
                    agotado = true
                    break
                }
                fin += n
            }
        }
        if (ini >= fin) return
        val n = corte(buf, ini, fin)
        alTrozo(buf, ini, n)
        ini += n
    }
}

private const val KIB = 1024

/**
 * FastCDC con hash Gear: h = (h ≪ 1) + G[byte], corte si h & máscara = 0. La tabla G sale de un splitmix64 con [semilla]
 * (determinista: el mismo dueño corta igual en todos sus equipos). Rápido (una suma y un desplazamiento por byte), pero el
 * hash es lineal: cada corte observado es una ecuación sobre G, y con texto conocido se recupera la tabla (Truong et al.,
 * CCS 2025; Alexeev, Percival y Zhang, ePrint 2025/532). Queda como línea base para medir; la Bóveda usa [TroceoSeguro].
 */
class Gear(semilla: Long, override val minimo: Int = 256 * KIB, override val media: Int = 1024 * KIB,
           override val maximo: Int = 4096 * KIB) : Troceador {
    private val g = LongArray(256)
    private val mascaraS = mascara(log2(media) + 2)
    private val mascaraL = mascara(log2(media) - 2)

    init {
        var x = semilla
        for (i in 0 until 256) {
            x += -0x61c8864680b583ebL
            var z = x
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            g[i] = z xor (z ushr 31)
        }
    }

    override fun corte(datos: ByteArray, desde: Int, hasta: Int): Int {
        val n = hasta - desde
        if (n <= minimo) return n
        val fin = desde + minOf(n, maximo)
        val normal = minOf(desde + media, fin)
        var h = 0L
        var i = desde + minimo
        while (i < normal) {
            h = (h shl 1) + g[datos[i].toInt() and 0xff]
            if (h and mascaraS == 0L) return i + 1 - desde
            i++
        }
        while (i < fin) {
            h = (h shl 1) + g[datos[i].toInt() and 0xff]
            if (h and mascaraL == 0L) return i + 1 - desde
            i++
        }
        return fin - desde
    }

    /** [bits] unos repartidos en los 48 bits altos: el bit k de h depende de los últimos k+1 bytes (ventana efectiva grande). */
    private fun mascara(bits: Int): Long {
        var m = 0L
        for (j in 0 until bits) m = m or (1L shl (63 - j * 48 / bits))
        return m
    }
}

/**
 * Troceado con llave demostrablemente seguro: Chk-PHTE de Truong et al. («Breaking and Fixing Content-Defined Chunking»,
 * CCS 2025, §4.2 y Fig. 4; la misma que adoptó Borg). Un hash polinomial comprime la ventana de 64 bytes, AES-128 con
 * llave secreta lo vuelve pseudoaleatorio y se corta si sus bits bajos son 0. Teorema 4.5: los largos de trozo que ve la PC
 * son indistinguibles de una geométrica independiente del contenido; no aprende nada de la llave ni puede predecir los
 * cortes de un archivo que ella conozca (lo que sí logra contra Gear, restic, Borg y Tarsnap).
 *
 * Hash universal: TRES polinomios de grado 63 en el primo de Mersenne p = 2³¹−1, con puntos secretos k₁, k₂, k₃. Dos
 * ventanas distintas chocan con probabilidad ε ≤ (63/p)³ ≈ 2⁻⁷⁵ (Lema 4.4: un polinomio no nulo de grado 63 tiene a lo más
 * 63 raíces; claves independientes). La cota del teorema, q²·ε/(2λ), sigue siendo útil hasta ~1 TiB por llave (≈ 2⁻¹⁴);
 * con dos polinomios (2⁻⁵⁰) dejaba de decir algo hacia los 10 GiB. Se desliza en O(1) por byte: h' = (h − b_sale·k⁶³)·k +
 * b_entra (mod p), con b·k⁶³ en tabla; los productos caben en 62 bits (sin aritmética de 128 bits: sirve en Android 8).
 * AES va por lotes de [LOTE] posiciones en ECB: BoringSSL y la JVM usan las instrucciones AES del procesador.
 */
class TroceoSeguro(llave: ByteArray, override val minimo: Int = 256 * KIB, override val media: Int = 1024 * KIB,
                   override val maximo: Int = 4096 * KIB) : Troceador {
    private val k1: Long
    private val k2: Long
    private val k3: Long
    private val t1 = LongArray(256)
    private val t2 = LongArray(256)
    private val t3 = LongArray(256)
    private val mascaraS = (1L shl (log2(media) + 2)) - 1
    private val mascaraL = (1L shl (log2(media) - 2)) - 1
    private val aes = Cipher.getInstance("AES/ECB/NoPadding")
    private val entrada = ByteArray(16 * LOTE)
    private val salida = ByteArray(16 * LOTE)
    private val vEntrada = ByteBuffer.wrap(entrada).order(ByteOrder.LITTLE_ENDIAN)
    private val vSalida = ByteBuffer.wrap(salida).order(ByteOrder.LITTLE_ENDIAN)

    init {
        require(llave.size == 32) { "la llave del troceado tiene 32 bytes (12 del hash + 16 de AES)" }
        require(minimo >= 64 && minimo < media && media < maximo)
        k1 = 1 + Integer.toUnsignedLong(leerInt(llave, 0)) % (P - 1)
        k2 = 1 + Integer.toUnsignedLong(leerInt(llave, 4)) % (P - 1)
        k3 = 1 + Integer.toUnsignedLong(leerInt(llave, 8)) % (P - 1)
        var p1 = 1L
        var p2 = 1L
        var p3 = 1L
        repeat(63) {
            p1 = mul(p1, k1)
            p2 = mul(p2, k2)
            p3 = mul(p3, k3)
        }
        for (b in 0 until 256) {
            t1[b] = mul(b.toLong(), p1)
            t2[b] = mul(b.toLong(), p2)
            t3[b] = mul(b.toLong(), p3)
        }
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(llave.copyOfRange(16, 32), "AES"))
    }

    override fun corte(datos: ByteArray, desde: Int, hasta: Int): Int {
        val n = hasta - desde
        if (n <= minimo) return n
        val fin = desde + minOf(n, maximo)
        val primera = desde + minimo - 1 // posición del último byte de la primera ventana evaluable (largo = mínimo)
        var h1 = 0L
        var h2 = 0L
        var h3 = 0L
        for (j in primera - 63..primera) {
            val b = datos[j].toLong() and 0xff
            h1 = red(mul(h1, k1) + b)
            h2 = red(mul(h2, k2) + b)
            h3 = red(mul(h3, k3) + b)
        }
        var i = primera
        while (i < fin) {
            val cuantos = minOf(LOTE, fin - i)
            for (t in 0 until cuantos) {
                val pos = i + t
                if (pos > primera) {
                    // (h + p − t) < 2³² y k < 2³¹: el producto < 2⁶³ cabe sin reducir antes; una sola reducción por byte.
                    val sale = datos[pos - 64].toInt() and 0xff
                    val entra = datos[pos].toLong() and 0xff
                    h1 = red((h1 + P - t1[sale]) * k1) + entra
                    if (h1 >= P) h1 -= P
                    h2 = red((h2 + P - t2[sale]) * k2) + entra
                    if (h2 >= P) h2 -= P
                    h3 = red((h3 + P - t3[sale]) * k3) + entra
                    if (h3 >= P) h3 -= P
                }
                vEntrada.putLong(16 * t, (h1 shl 31) or h2) // ftob inyectiva: 31+31 bits aquí y 31 en los bytes 8..11
                vEntrada.putInt(16 * t + 8, h3.toInt())
            }
            aes.doFinal(entrada, 0, 16 * cuantos, salida, 0)
            for (t in 0 until cuantos) {
                val largo = i + t + 1 - desde
                if (vSalida.getLong(16 * t) and (if (largo <= media) mascaraS else mascaraL) == 0L) return largo
            }
            i += cuantos
        }
        return fin - desde
    }

    private companion object {
        const val P = (1L shl 31) - 1
        const val LOTE = 4096

        /** x mod (2³¹−1) para 0 ≤ x < 2⁶³: 2³¹ ≡ 1, así que se suman los bloques de 31 bits. */
        fun red(x: Long): Long {
            var r = (x and P) + (x ushr 31)
            r = (r and P) + (r ushr 31)
            return if (r >= P) r - P else r
        }

        fun mul(a: Long, b: Long): Long = red(a * b)

        fun leerInt(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or (b[o + 3].toInt() shl 24)
    }
}

private fun log2(x: Int): Int {
    require(x > 0 && x and (x - 1) == 0) { "la media debe ser potencia de 2" }
    return 31 - Integer.numberOfLeadingZeros(x)
}
