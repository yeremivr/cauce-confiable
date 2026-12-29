package app.descargas.boveda

import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Modelo exacto del largo de trozo cuando cada posición corta con probabilidad 2^-bS (largo ≤ media) o 2^-bL (después),
 * desde el mínimo y forzando el máximo: lo que el teorema 4.3 de Truong et al. garantiza para Chk-PHTE. Devuelve la función
 * de distribución acumulada por largo, la media y la desviación.
 */
private class Modelo(a: Int, m: Int, mx: Int, bS: Int, bL: Int) {
    val acumulada = DoubleArray(mx - a + 1)
    val media: Double
    val desviacion: Double

    init {
        val qS = 1.0 / (1L shl bS)
        val qL = 1.0 / (1L shl bL)
        var sobrevive = 1.0
        var e = 0.0
        var e2 = 0.0
        var acum = 0.0
        for (largo in a until mx) {
            val p = sobrevive * (if (largo <= m) qS else qL)
            e += p * largo
            e2 += p * largo.toDouble() * largo
            acum += p
            acumulada[largo - a] = acum
            sobrevive -= p
        }
        e += sobrevive * mx
        e2 += sobrevive * mx.toDouble() * mx
        acumulada[mx - a] = 1.0
        media = e
        desviacion = sqrt(e2 - e * e)
    }
}

/** Corte fijo de 1 MiB: la referencia que se rompe con un solo byte insertado. */
private object CorteFijo : Troceador {
    override val minimo = 1 shl 20
    override val media = 1 shl 20
    override val maximo = 1 shl 20
    override fun corte(datos: ByteArray, desde: Int, hasta: Int) = minOf(hasta - desde, maximo)
}

/** Flujo que entrega lecturas de tamaño al azar (1 B a 100 KiB): estresa el búfer deslizante de [recorrer]. */
private class FlujoIrregular(private val datos: ByteArray, private val azar: Random) : InputStream() {
    private var p = 0
    override fun read(): Int = if (p < datos.size) datos[p++].toInt() and 0xff else -1
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (p >= datos.size) return -1
        val n = minOf(len, datos.size - p, 1 + azar.nextInt(100 * 1024))
        System.arraycopy(datos, p, b, off, n)
        p += n
        return n
    }
}

private fun huellas(t: Troceador, datos: ByteArray): List<Pair<String, Int>> {
    val md = MessageDigest.getInstance("SHA-256")
    var p = 0
    return t.largos(datos).map { n ->
        md.update(datos, p, n)
        p += n
        md.digest().hex() to n
    }
}

/** Fracción de bytes de [cambiado] que viajan en trozos que ya estaban en [original] (lo que el respaldo NO reenvía). */
private fun reutilizado(t: Troceador, original: ByteArray, cambiado: ByteArray): Double {
    val vistos = huellas(t, original).map { it.first }.toHashSet()
    return huellas(t, cambiado).filter { it.first in vistos }.sumOf { it.second.toLong() }.toDouble() / cambiado.size
}

internal fun probarTrozos() {
    val azar = Random(1987)
    val llave = azar.nextBytes(32)
    val seguro = TroceoSeguro(llave)
    val gear = Gear(0x5eed_cafeL)
    val grande = azar.nextBytes(200 shl 20)

    // Tamaños: dentro de [mínimo, máximo] y con la distribución del modelo (Chk-PHTE) en 200 MiB al azar.
    val modelo = Modelo(seguro.minimo, seguro.media, seguro.maximo, 22, 18)
    for ((nombre, t) in listOf("seguro" to seguro, "gear" to gear)) {
        val largos = t.largos(grande).dropLast(1)
        val dentro = largos.all { it in t.minimo..t.maximo }
        val media = largos.average()
        val z = (media - modelo.media) / (modelo.desviacion / sqrt(largos.size.toDouble()))
        comprobar("$nombre: trozos entre mínimo y máximo", dentro)
        println("    $nombre: ${largos.size} trozos, media ${f(media / 1048576, 3)} MiB (modelo ${f(modelo.media / 1048576, 3)}), z = ${f(z, 2)}")
        if (t === seguro) {
            comprobar("seguro: media = modelo exacto (|z| < 4)", abs(z) < 4) { "z=${f(z, 2)}" }
            // Kolmogórov–Smirnov contra la acumulada del modelo; crítico al 0,1 %: 1,95/√n.
            val orden = largos.sorted()
            var d = 0.0
            orden.forEachIndexed { i, l ->
                val fm = modelo.acumulada[l - seguro.minimo]
                d = maxOf(d, abs((i + 1.0) / orden.size - fm), abs(i.toDouble() / orden.size - fm))
            }
            val critico = 1.95 / sqrt(orden.size.toDouble())
            comprobar("seguro: la distribución de largos pasa Kolmogórov–Smirnov contra el modelo", d < critico) { "D=${f(d, 3)} > ${f(critico, 3)}" }
            println("    seguro: Kolmogórov–Smirnov D = ${f(d, 3)} (crítico al 0,1 %: ${f(critico, 3)})")
        }
    }

    // Resistencia al desplazamiento sobre 20 MiB: insertar, borrar y añadir.
    val base = grande.copyOf(20 shl 20)
    val alInicio = byteArrayOf(0x42) + base
    val alMedio = base.copyOfRange(0, 10 shl 20) + byteArrayOf(7) + base.copyOfRange(10 shl 20, base.size)
    val borrado = base.copyOfRange(0, 7 shl 20) + base.copyOfRange((7 shl 20) + 100, base.size)
    val anadido = base + azar.nextBytes(1 shl 20)
    for ((nombre, t) in listOf("seguro" to seguro, "gear" to gear, "fijo" to CorteFijo)) {
        val r = listOf(alInicio, alMedio, borrado, anadido).map { reutilizado(t, base, it) }
        println("    $nombre: reutiliza ${r.joinToString(" · ") { f(100 * it, 1) + " %" }} (1 B al inicio · 1 B al medio · −100 B · +1 MiB al final)")
        if (t !== CorteFijo) comprobar("$nombre: ≥ 90 % reutilizado en las 4 ediciones", r.all { it >= 0.90 }) { r.toString() }
        else comprobar("fijo: un byte al inicio lo arruina (< 5 %)", r[0] < 0.05) { r[0].toString() }
    }
    comprobar("el mismo archivo dos veces: 0 bytes nuevos", reutilizado(seguro, base, base.copyOf()) == 1.0)
    comprobar("determinista (dos instancias, misma llave)", TroceoSeguro(llave).largos(base) == seguro.largos(base))
    val otra = TroceoSeguro(azar.nextBytes(32)).largos(base)
    val cortesA = seguro.largos(base).runningFold(0, Int::plus).toSet()
    val cortesB = otra.runningFold(0, Int::plus).toSet()
    comprobar("otra llave corta en otras posiciones", (cortesA intersect cortesB).size <= 2) { "${(cortesA intersect cortesB).size} comunes" }

    // Flujo con lecturas irregulares = arreglo completo.
    for ((nombre, t) in listOf("seguro" to seguro, "gear" to gear)) {
        val porFlujo = ArrayList<Int>()
        t.recorrer(FlujoIrregular(base, azar)) { _, _, n -> porFlujo += n }
        comprobar("$nombre: recorrer un flujo irregular = trocear el arreglo", porFlujo == t.largos(base))
    }
    // Datos sin entropía (ceros): cortes deterministas y todos iguales (mínimo, media+1 o máximo).
    val ceros = seguro.largos(ByteArray(20 shl 20)).dropLast(1)
    comprobar("20 MiB de ceros: todos los trozos del mismo largo", ceros.toSet().size == 1) { ceros.toSet().toString() }

    val muestra = grande.copyOf(64 shl 20)
    val msSeguro = medianaMs(3) { seguro.largos(muestra) }
    val msGear = medianaMs(3) { gear.largos(muestra) }
    println("    PC · troceo de 64 MiB: seguro ${f(64000 / msSeguro, 0)} MiB/s · gear ${f(64000 / msGear, 0)} MiB/s " +
        "(costo de la seguridad: ${f(msSeguro / msGear, 1)}×)")
}
