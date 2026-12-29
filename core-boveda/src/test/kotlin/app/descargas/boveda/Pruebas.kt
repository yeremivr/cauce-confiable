package app.descargas.boveda

/** Mini-arnés sin dependencias (igual que los otros núcleos). Un grupo por pieza; `probar.ps1 <grupo…>` corre solo esos. */
internal var aciertos = 0
internal val fallos = ArrayList<String>()

internal fun comprobar(nombre: String, condicion: Boolean, detalle: () -> String = { "" }) {
    if (condicion) aciertos++ else fallos += "FALLA  $nombre  ${detalle()}"
}

internal fun hex(s: String): ByteArray {
    val t = s.filter { it.isLetterOrDigit() }
    return ByteArray(t.length / 2) { t.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

internal fun f(x: Double, d: Int = 1) = "%.${d}f".format(x)

/** Mediana de [veces] mediciones en ms, tras una vuelta de calentamiento (el JIT compila durante la primera). */
internal fun medianaMs(veces: Int = 3, bloque: () -> Unit): Double {
    bloque()
    val t = DoubleArray(veces) {
        val t0 = System.nanoTime()
        bloque()
        (System.nanoTime() - t0) / 1e6
    }
    t.sort()
    return t[veces / 2]
}

fun main(args: Array<String>) {
    val gigante = "scrypt-gigante" in args
    val pedidos = args.filter { it != "scrypt-gigante" }.toSet()
    fun grupo(nombre: String, prueba: () -> Unit) {
        if (pedidos.isNotEmpty() && nombre !in pedidos) return
        val a = aciertos
        val fa = fallos.size
        val t0 = System.nanoTime()
        prueba()
        println("── $nombre: ${aciertos - a} aciertos, ${fallos.size - fa} fallos (${f((System.nanoTime() - t0) / 1e9)} s)")
    }
    grupo("cripto") { probarCripto() }
    grupo("scrypt") { probarScrypt(gigante) }
    grupo("shamir") { probarShamir() }
    grupo("trozos") { probarTrozos() }
    grupo("merkle") { probarMerkle() }
    grupo("formato") { probarFormato() }
    grupo("plan") { probarPlan() }
    grupo("protocolo") { probarProtocolo() }
    grupo("pareo") { probarPareo() }
    fallos.forEach(::println)
    println("RESULTADO: $aciertos aciertos, ${fallos.size} fallos")
    if (fallos.isNotEmpty()) kotlin.system.exitProcess(1)
}
