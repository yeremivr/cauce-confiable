package app.descargas.boveda

import app.descargas.boveda.Protocolo.Estado as E
import app.descargas.boveda.Protocolo.Evento as ev
import java.util.PriorityQueue
import kotlin.random.Random

private class Instancia(val archivos: List<Plan.Archivo>, val tamano: IntArray, val presentes: BooleanArray, val fecha: IntArray)

private fun instancia(azar: Random, n: Int, compartir: Boolean): Instancia {
    val k = if (compartir) 4 + azar.nextInt(10) else 3 * n
    val tamano = IntArray(k) { 1 + azar.nextInt(100) * (1 + azar.nextInt(3)) }
    val archivos = List(n) { i ->
        val trozos = if (compartir) IntArray(1 + azar.nextInt(4)) { azar.nextInt(k) } else IntArray(1 + azar.nextInt(3)) { 3 * i + it }
        Plan.Archivo(Plan.valor(azar.nextInt(4) == 0, azar.nextBoolean(), azar.nextInt(5) == 0), trozos, 1 + azar.nextInt(5))
    }
    return Instancia(archivos, tamano, BooleanArray(k) { compartir && azar.nextInt(10) == 0 }, IntArray(n) { azar.nextInt(1000) })
}

/** Σ vᵢ·Bᵢ: el valor que sigue en riesgo integrado sobre los bytes enviados (menor es mejor). */
private fun riesgo(x: Instancia, orden: IntArray): Double {
    val b = Plan.commits(x.archivos, x.tamano, x.presentes, orden)
    return x.archivos.indices.sumOf { x.archivos[it].valor * b[it] }
}

/** Valor a salvo esperado si la conexión se corta en un momento uniforme: 1 − Σvᵢ·Bᵢ/(V·T). */
private fun aSalvo(x: Instancia, orden: IntArray): Double {
    val t = Plan.commits(x.archivos, x.tamano, x.presentes, orden).max().toDouble()
    return 1 - riesgo(x, orden) / (x.archivos.sumOf { it.valor } * t)
}

private fun valorConPresupuesto(x: Instancia, orden: IntArray, presupuesto: Long): Double {
    val b = Plan.commits(x.archivos, x.tamano, x.presentes, orden)
    return x.archivos.indices.filter { b[it] <= presupuesto }.sumOf { x.archivos[it].valor }
}

private fun permutaciones(n: Int): Sequence<IntArray> = sequence {
    val a = IntArray(n) { it }
    val c = IntArray(n)
    yield(a.copyOf())
    var i = 0
    while (i < n) { // Heap (1963): cada permutación a partir de la anterior con un intercambio
        if (c[i] < i) {
            if (i % 2 == 0) a[0] = a[i].also { a[i] = a[0] } else a[c[i]] = a[i].also { a[i] = a[c[i]] }
            yield(a.copyOf())
            c[i]++
            i = 0
        } else {
            c[i] = 0
            i++
        }
    }
}

/** Codicioso ingenuo: recalcula TODAS las densidades en cada paso (O(n²·K)). El oráculo del codicioso por eventos. */
private fun ingenuo(x: Instancia): IntArray {
    val enviado = x.presentes.copyOf()
    val elegido = BooleanArray(x.archivos.size)
    return IntArray(x.archivos.size) {
        var mejor = -1
        var dMejor = -1.0
        for (i in x.archivos.indices) if (!elegido[i]) {
            val c = x.archivos[i].manifiesto + x.archivos[i].trozos.distinct().filter { !enviado[it] }.sumOf { x.tamano[it] }
            val d = x.archivos[i].valor / c
            if (d > dMejor) { dMejor = d; mejor = i }
        }
        elegido[mejor] = true
        for (t in x.archivos[mejor].trozos) enviado[t] = true
        mejor
    }
}

/** CELF como lo pedía el diseño: recalcula solo el que saca del montículo y lo elige si sigue arriba. */
private fun celfDelDiseno(x: Instancia): IntArray {
    val enviado = x.presentes.copyOf()
    fun densidad(i: Int) = x.archivos[i].valor / (x.archivos[i].manifiesto + x.archivos[i].trozos.distinct().filter { !enviado[it] }.sumOf { x.tamano[it] })
    val mont = PriorityQueue<Pair<Int, Double>>(compareByDescending<Pair<Int, Double>> { it.second }.thenBy { it.first })
    x.archivos.indices.forEach { mont += it to densidad(it) }
    val orden = ArrayList<Int>()
    while (mont.isNotEmpty()) {
        val (i, _) = mont.poll()
        val d = densidad(i)
        if (mont.isEmpty() || d >= mont.peek().second) {
            orden += i
            x.archivos[i].trozos.forEach { enviado[it] = true }
        } else {
            mont += i to d
        }
    }
    return orden.toIntArray()
}

internal fun probarPlan() {
    // Contraejemplo: A (100 B, valor 10), B (el MISMO trozo de A + 1 B, valor 10) y D (20 B, valor 1,99). Al enviarse A,
    // B cuesta 1 B (densidad 10), pero su clave vieja (0,099) queda bajo la de D (0,0995): CELF manda D antes que B.
    val contra = Instancia(listOf(Plan.Archivo(10.0, intArrayOf(0), 0), Plan.Archivo(10.0, intArrayOf(0, 1), 0), Plan.Archivo(1.99, intArrayOf(2), 0)),
        intArrayOf(100, 1, 20), BooleanArray(3), IntArray(3))
    val exacto = Plan.ordenar(contra.archivos, contra.tamano, contra.presentes)
    val celf = celfDelDiseno(contra)
    comprobar("contraejemplo: el exacto manda A, B, D y el CELF del diseño A, D, B",
        exacto.toList() == listOf(0, 1, 2) && celf.toList() == listOf(0, 2, 1)) { "${exacto.toList()} / ${celf.toList()}" }
    println("    contraejemplo: valor en riesgo Σv·B exacto ${f(riesgo(contra, exacto), 0)} vs CELF ${f(riesgo(contra, celf), 0)} " +
        "(+${f(100 * (riesgo(contra, celf) / riesgo(contra, exacto) - 1), 1)} %)")

    val azar = Random(1956)
    var igualIngenuo = 0
    var smith = 0
    var dosAprox = 0
    var optDelPeor = 0.0
    val razones = ArrayList<Double>()
    val razonesCodicioso = ArrayList<Double>()
    val razonesCelf = ArrayList<Double>()
    val presupuesto = Array(3) { ArrayList<Double>() }
    val contraNuevo = DoubleArray(3)
    val contraChico = DoubleArray(3)
    val contraPlan = DoubleArray(3)
    var celfPeor = 0
    repeat(200) { r ->
        // Sin trozos compartidos: Smith dice que la densidad es óptima; se compara con TODAS las permutaciones.
        val s = instancia(azar, 3 + azar.nextInt(5), compartir = false)
        val optS = permutaciones(s.archivos.size).minOf { riesgo(s, it) }
        if (riesgo(s, Plan.ordenar(s.archivos, s.tamano, s.presentes)) <= optS * (1 + 1e-12)) smith++

        val x = instancia(azar, 3 + azar.nextInt(5), compartir = true)
        val plan = Plan.ordenar(x.archivos, x.tamano, x.presentes)
        val cod = Plan.codicioso(x.archivos, x.tamano, x.presentes)
        if (cod.contentEquals(ingenuo(x))) igualIngenuo++
        val opt = permutaciones(x.archivos.size).maxOf { aSalvo(x, it) }
        if (riesgo(x, plan) <= 2 * permutaciones(x.archivos.size).minOf { riesgo(x, it) } * (1 + 1e-12)) dosAprox++
        razones += aSalvo(x, plan) / opt
        razonesCodicioso += aSalvo(x, cod) / opt
        if (razones.last() <= razones.min()) optDelPeor = opt
        val c = celfDelDiseno(x)
        razonesCelf += aSalvo(x, c) / opt
        if (riesgo(x, c) > riesgo(x, cod) + 1e-9) celfPeor++
        val total = Plan.commits(x.archivos, x.tamano, x.presentes, plan).max()
        val nuevo = x.archivos.indices.sortedByDescending { x.fecha[it] }.toIntArray()
        val chico = x.archivos.indices.sortedBy { i -> x.archivos[i].trozos.distinct().sumOf { x.tamano[it] } }.toIntArray()
        for ((j, beta) in listOf(0.25, 0.5, 0.75).withIndex()) {
            val p = (beta * total).toLong()
            val mejor = (0 until (1 shl x.archivos.size)).maxOf { m ->
                val sel = x.archivos.indices.filter { (m shr it) and 1 == 1 }
                val costo = sel.flatMap { x.archivos[it].trozos.toList() }.distinct().filter { !x.presentes[it] }.sumOf { x.tamano[it].toLong() } +
                    sel.sumOf { x.archivos[it].manifiesto.toLong() }
                if (costo <= p) sel.sumOf { x.archivos[it].valor } else 0.0
            }
            val vPlan = valorConPresupuesto(x, plan, p)
            if (mejor > 0) presupuesto[j] += vPlan / mejor
            contraPlan[j] += vPlan
            contraNuevo[j] += valorConPresupuesto(x, nuevo, p)
            contraChico[j] += valorConPresupuesto(x, chico, p)
        }
        if (r == 0) Unit
    }
    comprobar("el codicioso por eventos = el ingenuo en 200 instancias con trozos compartidos", igualIngenuo == 200) { "$igualIngenuo/200" }
    comprobar("sin trozos compartidos = ÓPTIMO en 200 instancias (regla de Smith)", smith == 200) { "$smith/200" }
    comprobar("Sidney: Σv·B ≤ 2× el óptimo en las 200 (teorema de Chekuri–Motwani)", dosAprox == 200) { "$dosAprox/200" }
    comprobar("Sidney mejora el peor caso del codicioso", razones.min() >= razonesCodicioso.min()) { "${razones.min()} < ${razonesCodicioso.min()}" }
    comprobar("gana a «más nuevo primero» y a «más chico primero» con presupuesto de 25, 50 y 75 %",
        (0 until 3).all { contraPlan[it] >= contraNuevo[it] && contraPlan[it] >= contraChico[it] })
    println("    valor a salvo esperado (% del óptimo, promedio / peor): Sidney ${f(100 * razones.average(), 2)} / ${f(100 * razones.min(), 1)} · " +
        "codicioso ${f(100 * razonesCodicioso.average(), 2)} / ${f(100 * razonesCodicioso.min(), 1)} · " +
        "CELF del diseño ${f(100 * razonesCelf.average(), 2)} / ${f(100 * razonesCelf.min(), 1)} (peor que el codicioso en $celfPeor de 200); " +
        "en el peor caso, el ÓPTIMO salva ${f(100 * optDelPeor, 2)} %")
    println("    con presupuesto 25/50/75 %: plan ${presupuesto.joinToString("/") { f(100 * it.average(), 1) }} % del óptimo · valor total " +
        "plan ${contraPlan.joinToString("/") { f(it, 0) }} · más nuevo ${contraNuevo.joinToString("/") { f(it, 0) }} · más chico ${contraChico.joinToString("/") { f(it, 0) }}")

    // Escala realista: 100 000 archivos; 93 % únicos, 5 % duplicados exactos (la foto reenviada) y 2 % copias editadas.
    val tam = ArrayList<Int>()
    fun trozoNuevo(): Int { tam += 256 * 1024 + azar.nextInt(3 * 1024 * 1024); return tam.size - 1 }
    val grandes = ArrayList<Plan.Archivo>()
    repeat(100_000) { i ->
        val v = Plan.valor(i % 9 == 0, i % 3 == 0, i % 17 == 0)
        val dado = azar.nextInt(100)
        grandes += when {
            i > 0 && dado < 5 -> Plan.Archivo(v, grandes[azar.nextInt(i)].trozos.copyOf())
            i > 0 && dado < 7 -> Plan.Archivo(v, grandes[azar.nextInt(i)].trozos.copyOf().also { it[azar.nextInt(it.size)] = trozoNuevo() })
            else -> Plan.Archivo(v, IntArray(1 + azar.nextInt(18)) { trozoNuevo() })
        }
    }
    val (orden, ms) = medirMs { Plan.ordenar(grandes, tam.toIntArray()) }
    comprobar("100 000 archivos: el orden es una permutación", orden.toSet().size == grandes.size)
    println("    PC · plan realista de 100 000 archivos y ${grandes.sumOf { it.trozos.size }} pares (archivo, trozo): ${f(ms, 0)} ms")
    // Caso hostil: trozos compartidos al azar encadenan todo en una componente gigante; el tope evita mil cortes mínimos.
    val kHostil = 180_000
    val tamHostil = IntArray(kHostil) { 256 * 1024 + azar.nextInt(3 * 1024 * 1024) }
    val hostil = List(20_000) { Plan.Archivo(1.0 + azar.nextInt(9), IntArray(1 + azar.nextInt(18)) { azar.nextInt(kHostil) }) }
    val (ordenHostil, msHostil) = medirMs { Plan.ordenar(hostil, tamHostil) }
    comprobar("caso hostil de 20 000 archivos encadenados: termina y es permutación", ordenHostil.toSet().size == hostil.size)
    println("    PC · caso hostil (una componente gigante, 20 000 archivos): ${f(msHostil, 0)} ms")

    val ritmo = Ritmo()
    listOf(10_000_000L to 1000L, 12_000_000L to 1000L, 2_000_000L to 1000L).forEach { (b, t) -> ritmo.observar(b, t) }
    comprobar("EWMA: tras caer la red, el ritmo baja sin desplomarse (entre 2 y 10 MB/s)", ritmo.bytesPorSegundo in 2e6..10e6) { f(ritmo.bytesPorSegundo, 0) }

    // Lo que falta, en palabras («faltan 274 min» no se entiende).
    val palabras = listOf(20_000L to "menos de un minuto", 60_000L to "un minuto", 7 * 60_000L to "7 minutos",
        20 * 60_000L to "unos 20 minutos", 22 * 60_000L to "unos 20 minutos", 30 * 60_000L to "media hora", 45 * 60_000L to "unos 45 minutos",
        60 * 60_000L to "una hora", 90 * 60_000L to "una hora y media", 105 * 60_000L to "2 horas", 274 * 60_000L to "4 horas y media",
        453 * 60_000L to "7 horas y media")
    val malos = palabras.filter { (ms, t) -> tiempoEnPalabras(ms) != t }
    comprobar("tiempo en palabras: 274 min → «4 horas y media», 30 → «media hora»", malos.isEmpty()) {
        malos.joinToString { (ms, t) -> "${ms / 60_000} min → «${tiempoEnPalabras(ms)}» (esperaba «$t»)" }
    }
}

private data class Config(val estado: Protocolo.Estado, val llave: Boolean, val envolturaD: Boolean, val cuenta: Boolean)

private fun aplicar(c: Config, acciones: List<Protocolo.Accion>, nuevo: Protocolo.Estado): Config {
    var llave = c.llave
    var env = c.envolturaD
    var cuenta = c.cuenta
    for (a in acciones) when (a) {
        Protocolo.Accion.AbrirLlave -> if (env) llave = true // sin la envoltura D no hay con qué abrirla
        Protocolo.Accion.CerrarLlave -> llave = false
        is Protocolo.Accion.IniciarCuenta -> cuenta = true
        Protocolo.Accion.CancelarCuenta -> cuenta = false
        Protocolo.Accion.Sellar -> env = false
        Protocolo.Accion.Reenvolver -> env = true
        else -> Unit
    }
    return Config(nuevo, llave, env, cuenta)
}

/** Un paso del mundo: Arranque implica que el proceso murió antes (la RAM y las cuentas regresivas se pierden). */
private fun mundo(c: Config, e: Protocolo.Evento): Pair<Config, List<Protocolo.Accion>> {
    val antes = if (e == Protocolo.Evento.Arranque) c.copy(llave = false, cuenta = false) else c
    val (nuevo, acciones) = Protocolo.paso(antes.estado, e)
    return aplicar(antes, acciones, nuevo) to acciones
}

internal fun probarProtocolo() {
    val eventos: List<Protocolo.Evento> = listOf(ev.PinFallidos, ev.ChipSinBloqueo, ev.FinCuenta, ev.CancelarFuerte, ev.DesbloqueoPin, ev.AbrirBoveda,
        ev.PendientesEnviados, ev.PlazoVencido, ev.IniciarRecuperacion, ev.Recuperado, ev.RecuperacionFallida, ev.Arranque) +
        Protocolo.Fuente.entries.map { ev.Fuerte(it) }

    // Tablas de secuencias.
    fun recorrer(vararg s: Protocolo.Evento): List<Protocolo.Estado> {
        var e = E.VIGILANDO
        return s.map { e = Protocolo.paso(e, it).first; e }
    }
    comprobar("PIN fallidos → alerta; el PIN NO la cancela; vence la cuenta → protege → sella",
        recorrer(ev.PinFallidos, ev.DesbloqueoPin, ev.FinCuenta, ev.PendientesEnviados) == listOf(E.ALERTA, E.ALERTA, E.PROTEGIENDO, E.SELLADO))
    comprobar("PIN fallidos → alerta; la huella la cancela", recorrer(ev.PinFallidos, ev.CancelarFuerte) == listOf(E.ALERTA, E.VIGILANDO))
    comprobar("sacar la SIM y reiniciar para escapar → sella igual", recorrer(ev.Fuerte(Protocolo.Fuente.SIM), ev.Arranque) == listOf(E.PROTEGIENDO, E.SELLADO))
    comprobar("reiniciar en plena alerta → sella", recorrer(ev.PinFallidos, ev.Arranque) == listOf(E.ALERTA, E.SELLADO))
    comprobar("chip con la pantalla abierta → alerta de ${Protocolo.CUENTA_EN_USO_S} s (PIN: ${Protocolo.CUENTA_S} s); la huella la cancela; si no, sella",
        recorrer(ev.ChipSinBloqueo, ev.CancelarFuerte) == listOf(E.ALERTA, E.VIGILANDO) &&
            recorrer(ev.ChipSinBloqueo, ev.DesbloqueoPin, ev.FinCuenta, ev.PlazoVencido) == listOf(E.ALERTA, E.ALERTA, E.PROTEGIENDO, E.SELLADO) &&
            Protocolo.Accion.IniciarCuenta(Protocolo.CUENTA_EN_USO_S) in Protocolo.paso(E.VIGILANDO, ev.ChipSinBloqueo).second &&
            Protocolo.Accion.IniciarCuenta(Protocolo.CUENTA_S) in Protocolo.paso(E.VIGILANDO, ev.PinFallidos).second)
    comprobar("«Proteger ya» → plazo vencido → sellado → recuperación con 2 de 3 → vigilando",
        recorrer(ev.Fuerte(Protocolo.Fuente.MOSAICO), ev.PlazoVencido, ev.IniciarRecuperacion, ev.Recuperado).last() == E.VIGILANDO)

    // Exploración exhaustiva del grafo de configuraciones hasta un punto fijo, incluidas las caídas a mitad de transición.
    val inicio = Config(E.VIGILANDO, false, true, false)
    val vistos = linkedSetOf(inicio)
    val cola = ArrayDeque(listOf(inicio))
    val aristas = HashMap<Config, MutableList<Pair<Protocolo.Evento, Config>>>()
    var transiciones = 0
    var escrituraPrevia = true
    var idempotente = true
    var caidas = 0
    while (cola.isNotEmpty()) {
        val c = cola.removeFirst()
        for (e in eventos) {
            val (d, acciones) = mundo(c, e)
            transiciones++
            if (d.estado != c.estado) {
                val sube = Protocolo.nivel(d.estado) > Protocolo.nivel(c.estado)
                val persistir = Protocolo.Accion.Persistir(d.estado)
                if (if (sube) acciones.firstOrNull() != persistir else acciones.lastOrNull() != persistir) escrituraPrevia = false
            }
            if (mundo(d, e).first != d) idempotente = false
            aristas.getOrPut(c) { ArrayList() } += e to d
            if (vistos.add(d)) cola += d
            // El proceso muere tras cada prefijo de acciones: el estado persistido es el nuevo solo si ya se escribió.
            if (d.estado != c.estado) for (corte in 0 until acciones.size) {
                val hecho = acciones.take(corte)
                val persistido = if (Protocolo.Accion.Persistir(d.estado) in hecho) d.estado else c.estado
                val (r, _) = mundo(aplicar(c, hecho, persistido), ev.Arranque)
                caidas++
                aristas.getOrPut(c) { ArrayList() } += e to r // la caída es parte de la transición de [e]
                if (vistos.add(r)) cola += r
            }
        }
    }
    comprobar("P1: la llave solo está en RAM en VIGILANDO", vistos.all { !it.llave || it.estado == E.VIGILANDO }) { vistos.filter { it.llave && it.estado != E.VIGILANDO }.toString() }
    comprobar("P2: SELLADO ⇒ sin envoltura D (ni el PIN la abre)", vistos.all { it.estado != E.SELLADO || !it.envolturaD }) { vistos.toString() }
    comprobar("P3: VIGILANDO ⇒ con envoltura D; cuenta activa ⇒ ALERTA", vistos.all { (it.estado != E.VIGILANDO || it.envolturaD) && (!it.cuenta || it.estado == E.ALERTA) })
    comprobar("P4: subir la protección se persiste primero y bajarla al final", escrituraPrevia)
    comprobar("P5: todo evento es idempotente (repetirlo no cambia nada)", idempotente)
    // P6: sin las aristas de CancelarFuerte y Recuperado, desde una alerta NUNCA se vuelve a VIGILANDO (el PIN no salva).
    val desdeAlerta = vistos.filter { it.estado == E.ALERTA }
    val alcanzables = HashSet(desdeAlerta)
    val pila = ArrayDeque(desdeAlerta)
    while (pila.isNotEmpty()) for ((e, d) in aristas[pila.removeLast()].orEmpty()) {
        if (e == ev.CancelarFuerte || e == ev.Recuperado) continue
        if (alcanzables.add(d)) pila += d
    }
    comprobar("P6: desde una alerta, solo la huella o la recuperación devuelven a VIGILANDO", alcanzables.none { it.estado == E.VIGILANDO })
    // P7: desde cualquier configuración se puede volver a VIGILANDO (recuperar siempre es posible).
    val vuelven = vistos.all { c ->
        val v = hashSetOf(c)
        val p = ArrayDeque(listOf(c))
        var ok = false
        while (p.isNotEmpty() && !ok) for ((_, d) in aristas[p.removeLast()].orEmpty()) {
            if (d.estado == E.VIGILANDO) ok = true
            if (v.add(d)) p += d
        }
        ok || c.estado == E.VIGILANDO
    }
    comprobar("P7: desde toda configuración alcanzable se puede volver a VIGILANDO", vuelven)
    println("    protocolo: ${vistos.size} configuraciones alcanzables, $transiciones transiciones y $caidas caídas a medias revisadas (punto fijo)")
}
