package app.descargas.boveda

/**
 * Código en papel de una parte de Shamir: 16 bytes → 26 símbolos de datos + 6 de control
 * = 32 símbolos en 8 grupos de 4.
 *
 * Alfabeto de 32 pensado para dictarse en Perú: dígitos y letras sin I, L ni O (se confunden con 1 y 0) y sin V, porque
 * «be» y «ve» suenan igual aquí. Al leer, I/L→1, O→0, V→B, minúsculas, espacios y guiones se normalizan solos.
 *
 * Control: el código BCH de bech32m (BIP-173 y BIP-350) sobre símbolos de 5 bits, con «cauce» mezclado como prefijo (un
 * código de otro sistema no valida). Garantía del BIP-173: detecta CUALQUIER error en hasta 4 caracteres, o sea distancia
 * mínima ≥ 5, así que un error de 1 o 2 caracteres tiene UNA sola corrección posible. El control es lineal sobre GF(2):
 * polymod(v ⊕ e) = polymod(v) ⊕ polymod₀(e). Por eso la corrección sale de una tabla de síndromes de los 32·31 errores
 * simples: uno se encuentra en O(1) y dos en O(992), en vez de probar los 476 656 pares de cambios.
 */
object CodigoPapel {
    const val ALFABETO = "0123456789ABCDEFGHJKMNPQRSTUWXYZ"
    const val BYTES = 16
    private const val DATOS = (BYTES * 8 + 4) / 5
    private const val CONTROL = 6
    const val LARGO = DATOS + CONTROL
    private const val CONSTANTE = 0x2bc830a3
    private val GEN = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
    private val PREFIJO = expandir("cauce")

    /** Lo leído: los 16 bytes y qué posiciones (0..31) se corrigieron, para decirle a la persona dónde se equivocó. */
    class Lectura(val datos: ByteArray, val corregidas: List<Int>)

    fun escribir(datos: ByteArray): String {
        require(datos.size == BYTES) { "el código en papel lleva $BYTES bytes" }
        val s = aCinco(datos)
        return (s + control(PREFIJO, s)).joinToString("") { ALFABETO[it].toString() }.chunked(4).joinToString("-")
    }

    /** Lee lo tecleado; si el control no cuadra, corrige hasta 2 caracteres (la única corrección posible) o devuelve null. */
    fun leer(texto: String): Lectura? {
        val s = normalizar(texto) ?: return null
        if (s.size != LARGO) return null
        val r = polymod(PREFIJO + s) xor CONSTANTE
        if (r == 0) return aBytes(s)?.let { Lectura(it, emptyList()) }
        sindromes[r]?.let { e ->
            s[e ushr 5] = s[e ushr 5] xor (e and 31)
            return aBytes(s)?.let { Lectura(it, listOf(e ushr 5)) }
        }
        for ((sind, e1) in sindromes) {
            val e2 = sindromes[r xor sind] ?: continue
            if (e1 ushr 5 == e2 ushr 5) continue
            s[e1 ushr 5] = s[e1 ushr 5] xor (e1 and 31)
            s[e2 ushr 5] = s[e2 ushr 5] xor (e2 and 31)
            return aBytes(s)?.let { Lectura(it, listOf(e1 ushr 5, e2 ushr 5).sorted()) }
        }
        return null
    }

    /** Síndrome de cada error simple (posición p, cambio δ ≠ 0) → p·32 + δ. Distintos entre sí porque la distancia es ≥ 5. */
    private val sindromes: HashMap<Int, Int> by lazy {
        val m = HashMap<Int, Int>(2 * LARGO * 31)
        val e = IntArray(PREFIJO.size + LARGO)
        for (p in 0 until LARGO) for (d in 1..31) {
            e[PREFIJO.size + p] = d
            m[polymod(e, 0)] = p * 32 + d
            e[PREFIJO.size + p] = 0
        }
        m
    }

    /** El polinomio de control del BIP-173: 6 símbolos de 5 bits de un BCH sobre GF(32). [inicio] = 0 da la parte lineal. */
    internal fun polymod(valores: IntArray, inicio: Int = 1): Int {
        var chk = inicio
        for (v in valores) {
            val b = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor GEN[i]
        }
        return chk
    }

    /** hrp_expand del BIP-173: los 3 bits altos de cada carácter, un 0 y luego los 5 bits bajos. */
    internal fun expandir(hrp: String): IntArray = IntArray(2 * hrp.length + 1) { i ->
        when {
            i < hrp.length -> hrp[i].code ushr 5
            i == hrp.length -> 0
            else -> hrp[i - hrp.length - 1].code and 31
        }
    }

    internal fun valido(prefijo: IntArray, simbolos: IntArray): Boolean = polymod(prefijo + simbolos) == CONSTANTE

    internal fun control(prefijo: IntArray, datos: IntArray): IntArray {
        val p = polymod(prefijo + datos + IntArray(CONTROL)) xor CONSTANTE
        return IntArray(CONTROL) { i -> (p ushr (5 * (CONTROL - 1 - i))) and 31 }
    }

    private fun normalizar(texto: String): IntArray? {
        val r = ArrayList<Int>(LARGO)
        for (c in texto.uppercase()) {
            val d = when (c) {
                ' ', '-', '.', '_' -> continue
                'I', 'L' -> '1'
                'O' -> '0'
                'V' -> 'B'
                else -> c
            }
            val v = ALFABETO.indexOf(d)
            if (v < 0) return null
            r += v
        }
        return r.toIntArray()
    }

    private fun aCinco(b: ByteArray): IntArray {
        val r = IntArray(DATOS)
        var acc = 0
        var bits = 0
        var j = 0
        for (x in b) {
            acc = ((acc shl 8) or (x.toInt() and 0xff)) and 0x1fff
            bits += 8
            while (bits >= 5) {
                bits -= 5
                r[j++] = (acc ushr bits) and 31
            }
        }
        if (bits > 0) r[j] = (acc shl (5 - bits)) and 31
        return r
    }

    /** 26 símbolos = 130 bits → 16 bytes; los 2 bits de relleno deben ser 0 (si no, el código no es de Cauce). */
    private fun aBytes(s: IntArray): ByteArray? {
        val r = ByteArray(BYTES)
        var acc = 0
        var bits = 0
        var j = 0
        for (i in 0 until DATOS) {
            acc = ((acc shl 5) or s[i]) and 0xfff
            bits += 5
            if (bits >= 8) {
                bits -= 8
                r[j++] = (acc ushr bits).toByte()
            }
        }
        return if (acc and ((1 shl bits) - 1) == 0) r else null
    }
}
