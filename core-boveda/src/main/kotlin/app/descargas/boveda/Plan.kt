package app.descargas.boveda

import java.util.PriorityQueue

/**
 * Qué respaldar primero cuando el tiempo apremia. Es el problema de planificación
 * 1|prec|Σ wⱼCⱼ: una sola «máquina» (la conexión), los trozos son trabajos de peso 0 y los archivos de peso = su valor, con
 * la precedencia «todos sus trozos antes que el archivo» (grafo bipartito trozos → archivos). Minimizar Σ valor·bytes hasta
 * su commit es maximizar el valor a salvo esperado si la conexión se corta en un momento cualquiera.
 *
 *  • Sin trozos compartidos, ordenar por densidad valor/bytes es ÓPTIMO (regla de Smith, 1956).
 *  • Con trozos compartidos, el costo de un archivo BAJA cuando otro sube trozos en común: su densidad SUBE. CELF (Leskovec
 *    2007) supone ganancias que solo bajan, así que aquí elegiría mal (contraejemplo en las pruebas).
 *  • El codicioso exacto por archivo ([codicioso]) llega al 97,7 % del óptimo en promedio, pero con GRUPOS que comparten un
 *    trozo grande cae al 11,6 % (medido): uno por uno parecen caros y juntos son baratos.
 *  • [ordenar] usa la descomposición de Sidney (1975): primero el CONJUNTO de archivos de mayor razón valor/bytes, luego el
 *    siguiente, etc. Todo orden que la respete queda a ≤ 2× el óptimo (Chekuri y Motwani 1999; Margot, Queyranne y Wang
 *    2003). Cada conjunto es una clausura de razón máxima: Dinkelbach + corte mínimo (Dinic) sobre trozos → archivos, solo
 *    dentro de cada componente conexa (unión-búsqueda), porque componentes distintas no comparten nada. Dentro de cada
 *    conjunto, el codicioso.
 */
object Plan {
    /** Un archivo para el plan: su valor, sus trozos (índices 0..K−1, con repetidos permitidos) y el tamaño de su manifiesto. */
    class Archivo(val valor: Double, val trozos: IntArray, val manifiesto: Int = 200)

    /** Tope de archivos por componente para Sidney (en fotos y videos reales las componentes son copias: 2 a 5 archivos). */
    const val MAX_SIDNEY = 64

    /** Valor: 1 + 4·favorito + 2·reciente (≤ 30 días) + 2·grabación. Pesos editables por el dueño. */
    fun valor(favorito: Boolean, reciente: Boolean, grabacion: Boolean, pesos: IntArray = intArrayOf(4, 2, 2)): Double =
        1.0 + (if (favorito) pesos[0] else 0) + (if (reciente) pesos[1] else 0) + (if (grabacion) pesos[2] else 0)

    /** Orden de envío (índices de [archivos]) por descomposición de Sidney; [presentes] ya están en el destino. */
    fun ordenar(archivos: List<Archivo>, tamano: IntArray, presentes: BooleanArray = BooleanArray(tamano.size)): IntArray {
        val n = archivos.size
        val faltan = Array(n) { i -> archivos[i].trozos.distinct().filter { !presentes[it] }.toIntArray() }
        val padre = IntArray(n) { it }
        fun raiz(x: Int): Int {
            var r = x
            while (padre[r] != r) r = padre[r]
            var y = x
            while (padre[y] != r) y = padre[y].also { padre[y] = r }
            return r
        }
        val primero = IntArray(tamano.size) { -1 }
        for (i in 0 until n) for (c in faltan[i]) if (primero[c] < 0) primero[c] = i else padre[raiz(i)] = raiz(primero[c])
        val componentes = (0 until n).groupBy(::raiz).values

        class Bloque(val razon: Double, val grupo: Int, val orden: Int, val archivos: IntArray)
        val bloques = ArrayList<Bloque>(n)
        val enviado = presentes.copyOf()
        for ((g, miembros) in componentes.withIndex()) {
            if (miembros.size == 1) {
                val i = miembros[0]
                bloques += Bloque(archivos[i].valor / (archivos[i].manifiesto + faltan[i].sumOf { tamano[it].toLong() }), g, 0, intArrayOf(i))
                continue
            }
            if (miembros.size > MAX_SIDNEY) {
                // Una componente enorme (miles de archivos encadenados por trozos) haría un corte mínimo por bloque: se
                // ordena con el codicioso, un bloque por archivo, con el mínimo acumulado de su densidad al elegirlo (las
                // razones deben bajar dentro de la componente para que la mezcla global respete su orden).
                val densidades = DoubleArray(miembros.size)
                var minima = Double.POSITIVE_INFINITY
                for ((k, i) in codicioso(miembros, archivos, faltan, tamano, enviado, densidades).withIndex()) {
                    minima = minOf(minima, densidades[k])
                    bloques += Bloque(minima, g, k, intArrayOf(i))
                }
                continue
            }
            var restantes = miembros
            var k = 0
            while (restantes.isNotEmpty()) {
                val (conjunto, razon) = razonMaxima(restantes, archivos, faltan, tamano, enviado)
                bloques += Bloque(razon, g, k++, codicioso(conjunto, archivos, faltan, tamano, enviado))
                val fuera = conjunto.toHashSet()
                restantes = restantes.filter { it !in fuera }
            }
        }
        bloques.sortWith(compareByDescending<Bloque> { it.razon }.thenBy { it.grupo }.thenBy { it.orden })
        return bloques.flatMap { it.archivos.asList() }.toIntArray()
    }

    /** El codicioso exacto por archivo sobre todos (referencia y piezas de [ordenar]). */
    fun codicioso(archivos: List<Archivo>, tamano: IntArray, presentes: BooleanArray = BooleanArray(tamano.size)): IntArray {
        val faltan = Array(archivos.size) { i -> archivos[i].trozos.distinct().filter { !presentes[it] }.toIntArray() }
        return codicioso(archivos.indices.toList(), archivos, faltan, tamano, presentes.copyOf())
    }

    /**
     * Codicioso por eventos sobre [miembros]: al enviarse un trozo se recorre su lista de archivos (índice invertido) y se
     * reinserta cada uno con su densidad nueva; las entradas viejas se descartan por versión. O(E log E). Marca en [enviado].
     */
    private fun codicioso(miembros: List<Int>, archivos: List<Archivo>, faltan: Array<IntArray>, tamano: IntArray,
                          enviado: BooleanArray, densidades: DoubleArray? = null): IntArray {
        if (miembros.size == 1) {
            val i = miembros[0]
            densidades?.set(0, archivos[i].valor / (archivos[i].manifiesto + faltan[i].filter { !enviado[it] }.sumOf { tamano[it].toLong() }))
            faltan[i].forEach { enviado[it] = true }
            return intArrayOf(i)
        }
        val usuarios = HashMap<Int, MutableList<Int>>()
        for (i in miembros) for (c in faltan[i]) if (!enviado[c]) usuarios.getOrPut(c) { ArrayList(2) } += i
        val costo = HashMap<Int, Long>()
        for (i in miembros) costo[i] = archivos[i].manifiesto + faltan[i].filter { !enviado[it] }.sumOf { tamano[it].toLong() }
        val version = HashMap<Int, Int>()
        val monticulo = PriorityQueue<Candidato>()
        for (i in miembros) monticulo += Candidato(i, archivos[i].valor / costo.getValue(i), 0)
        val elegido = HashSet<Int>()
        val orden = IntArray(miembros.size)
        var k = 0
        while (monticulo.isNotEmpty()) {
            val c = monticulo.poll()
            if (c.i in elegido || c.version != (version[c.i] ?: 0)) continue
            elegido += c.i
            densidades?.set(k, c.densidad)
            orden[k++] = c.i
            for (t in faltan[c.i]) {
                if (enviado[t]) continue
                enviado[t] = true
                for (j in usuarios[t].orEmpty()) {
                    if (j in elegido) continue
                    val nuevo = costo.getValue(j) - tamano[t]
                    costo[j] = nuevo
                    val v = (version[j] ?: 0) + 1
                    version[j] = v
                    monticulo += Candidato(j, archivos[j].valor / nuevo, v)
                }
            }
        }
        return orden
    }

    /**
     * Conjunto S ⊆ [restantes] que maximiza ρ(S) = valor(S) / (manifiestos(S) + bytes de los trozos que S necesita y aún no
     * se enviaron). Dinkelbach: con λ = ρ del mejor conjunto conocido, se busca la clausura de peso máximo de v − λ·costo
     * (corte mínimo: fuente → archivo con capacidad vᵢ − λ·mᵢ, archivo → trozo ∞, trozo → sumidero λ·tamaño); si alguna
     * supera 0, su razón es mayor y se repite. Converge en pocas vueltas (superlineal).
     */
    private fun razonMaxima(restantes: List<Int>, archivos: List<Archivo>, faltan: Array<IntArray>, tamano: IntArray,
                            enviado: BooleanArray): Pair<List<Int>, Double> {
        val trozos = LinkedHashMap<Int, Int>()
        for (i in restantes) for (c in faltan[i]) if (!enviado[c] && c !in trozos) trozos[c] = trozos.size
        val escala = trozos.keys.sumOf { tamano[it].toDouble() }.coerceAtLeast(1.0) / trozos.size.coerceAtLeast(1)
        fun razon(s: List<Int>): Double {
            val necesarios = HashSet<Int>()
            var v = 0.0
            var m = 0.0
            for (i in s) {
                v += archivos[i].valor
                m += archivos[i].manifiesto / escala
                for (c in faltan[i]) if (!enviado[c]) necesarios += c
            }
            return v / (m + necesarios.sumOf { tamano[it] / escala })
        }
        var mejor = restantes
        var lambda = razon(mejor)
        repeat(50) {
            val red = Red(2 + restantes.size + trozos.size)
            val fuente = 0
            val sumidero = 1
            var positivos = 0.0
            restantes.forEachIndexed { k, i ->
                val w = archivos[i].valor - lambda * archivos[i].manifiesto / escala
                if (w > 0) {
                    red.arista(fuente, 2 + k, w)
                    positivos += w
                }
                for (c in faltan[i]) if (!enviado[c]) red.arista(2 + k, 2 + restantes.size + trozos.getValue(c), Double.POSITIVE_INFINITY)
            }
            for ((c, j) in trozos) red.arista(2 + restantes.size + j, sumidero, lambda * tamano[c] / escala)
            val flujo = red.flujoMaximo(fuente, sumidero)
            if (positivos - flujo <= 1e-9 * (1 + positivos)) return mejor to lambda / escala
            val lado = red.ladoFuente(fuente)
            val s = restantes.filterIndexed { k, _ -> lado[2 + k] }
            if (s.isEmpty()) return mejor to lambda / escala
            val r = razon(s)
            if (r <= lambda * (1 + 1e-12)) return mejor to lambda / escala
            mejor = s
            lambda = r
        }
        return mejor to lambda / escala
    }

    /** Bytes acumulados hasta el commit de cada archivo al seguir [orden] (cada trozo cuenta una vez). */
    fun commits(archivos: List<Archivo>, tamano: IntArray, presentes: BooleanArray, orden: IntArray): LongArray {
        val enviado = presentes.copyOf()
        val b = LongArray(archivos.size)
        var acumulado = 0L
        for (i in orden) {
            for (t in archivos[i].trozos) if (!enviado[t]) {
                enviado[t] = true
                acumulado += tamano[t]
            }
            acumulado += archivos[i].manifiesto
            b[i] = acumulado
        }
        return b
    }

    private class Candidato(val i: Int, val densidad: Double, val version: Int) : Comparable<Candidato> {
        override fun compareTo(other: Candidato): Int {
            val c = other.densidad.compareTo(densidad)
            return if (c != 0) c else i.compareTo(other.i)
        }
    }

    /** Flujo máximo de Dinic (niveles por BFS + caminos bloqueantes por DFS) con capacidades reales. */
    private class Red(n: Int) {
        private val cabeza = IntArray(n) { -1 }
        private val nivel = IntArray(n)
        private val iter = IntArray(n)
        private var destino = IntArray(16)
        private var siguiente = IntArray(16)
        private var capacidad = DoubleArray(16)
        private var m = 0

        fun arista(u: Int, v: Int, c: Double) {
            poner(u, v, c)
            poner(v, u, 0.0)
        }

        private fun poner(u: Int, v: Int, c: Double) {
            if (m == destino.size) {
                destino = destino.copyOf(2 * m)
                siguiente = siguiente.copyOf(2 * m)
                capacidad = capacidad.copyOf(2 * m)
            }
            destino[m] = v
            capacidad[m] = c
            siguiente[m] = cabeza[u]
            cabeza[u] = m++
        }

        fun flujoMaximo(s: Int, t: Int): Double {
            var total = 0.0
            while (niveles(s, t)) {
                System.arraycopy(cabeza, 0, iter, 0, cabeza.size)
                while (true) {
                    val f = empujar(s, t, Double.POSITIVE_INFINITY)
                    if (f <= EPS) break
                    total += f
                }
            }
            return total
        }

        fun ladoFuente(s: Int): BooleanArray {
            niveles(s, -1)
            return BooleanArray(cabeza.size) { nivel[it] >= 0 }
        }

        private fun niveles(s: Int, t: Int): Boolean {
            nivel.fill(-1)
            nivel[s] = 0
            val cola = ArrayDeque<Int>()
            cola += s
            while (cola.isNotEmpty()) {
                val u = cola.removeFirst()
                var e = cabeza[u]
                while (e != -1) {
                    if (capacidad[e] > EPS && nivel[destino[e]] < 0) {
                        nivel[destino[e]] = nivel[u] + 1
                        cola += destino[e]
                    }
                    e = siguiente[e]
                }
            }
            return t >= 0 && nivel[t] >= 0
        }

        private fun empujar(u: Int, t: Int, f: Double): Double {
            if (u == t) return f
            while (iter[u] != -1) {
                val e = iter[u]
                val v = destino[e]
                if (capacidad[e] > EPS && nivel[v] == nivel[u] + 1) {
                    val d = empujar(v, t, minOf(f, capacidad[e]))
                    if (d > EPS) {
                        capacidad[e] -= d
                        capacidad[e xor 1] += d
                        return d
                    }
                }
                iter[u] = siguiente[e]
            }
            return 0.0
        }

        private companion object {
            const val EPS = 1e-12
        }
    }
}

/**
 * Cuánto falta, con el ancho de banda estimado por media móvil exponencial (EWMA, α = 0,3, como el RTT de TCP): reacciona
 * en pocos tramos a un cambio de red sin saltar con cada medición.
 */
class Ritmo(private val alfa: Double = 0.3) {
    var bytesPorSegundo = 0.0
        private set

    fun observar(bytes: Long, milisegundos: Long) {
        if (milisegundos <= 0) return
        val v = bytes * 1000.0 / milisegundos
        bytesPorSegundo = if (bytesPorSegundo == 0.0) v else alfa * v + (1 - alfa) * bytesPorSegundo
    }

    /** Milisegundos para [bytes] al ritmo actual; null si aún no hay medición. */
    fun faltaMs(bytes: Long): Long? = if (bytesPorSegundo <= 0) null else (bytes * 1000 / bytesPorSegundo).toLong()
}

/**
 * Lo que falta, dicho como lo diría una persona: «unos 20 minutos», «media hora», «una hora y media», «4 horas y media»
 * («faltan 274 min» no se entiende). Exacto hasta 9 minutos; luego, de 5 en 5 hasta media hora;
 * desde una hora, de media en media. La estimación ya es aproximada: más precisión solo parecería exacta sin serlo.
 */
fun tiempoEnPalabras(ms: Long): String {
    val min = (ms + 30_000) / 60_000
    return when {
        min < 1 -> "menos de un minuto"
        min == 1L -> "un minuto"
        min < 10 -> "$min minutos"
        min < 25 -> "unos ${(min + 2) / 5 * 5} minutos"
        min < 38 -> "media hora"
        min < 53 -> "unos 45 minutos"
        min < 75 -> "una hora"
        else -> {
            val medias = (min + 15) / 30
            val horas = medias / 2
            val y = if (medias % 2 == 1L) " y media" else ""
            if (horas == 1L) "una hora$y" else "$horas horas$y"
        }
    }
}
