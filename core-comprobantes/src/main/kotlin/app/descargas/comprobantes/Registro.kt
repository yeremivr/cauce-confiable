package app.descargas.comprobantes

/**
 * Lo que queda de cada captura leída y por dónde va la lectura automática. Sin Android: la app le pasa
 * las filas de MediaStore y guarda el texto que esto produce.
 */

/** Una captura según MediaStore: `_ID`, `GENERATION_ADDED` (API 30), `IS_PENDING` y el nombre del archivo. */
data class Captura(val id: Long, val generacion: Long, val pendiente: Boolean, val nombre: String)

object Cursor {
    data class Plan(val leer: List<Captura>, val cursor: Long)

    /**
     * Qué leer y hasta dónde avanzar. MediaStore numera cada inserción con una GENERACIÓN creciente: se pide solo lo de
     * generación > cursor, así una captura que llegó con Cauce cerrado (reinicio, el sistema lo cerró) se lee al volver, y
     * nada se lee dos veces. La captura de pantalla entra PENDIENTE (IS_PENDING=1 mientras se escribe): aún no se puede
     * abrir, así que el cursor se queda justo antes de la pendiente más vieja; lo ya leído por encima se salta por `id`.
     */
    fun planear(capturas: List<Captura>, cursor: Long, leidos: Set<Long>): Plan {
        val leer = capturas.filter { !it.pendiente && it.generacion > cursor && it.id !in leidos }.sortedBy { it.generacion }
        val pendiente = capturas.filter { it.pendiente }.minOfOrNull { it.generacion }
        val tope = capturas.maxOfOrNull { it.generacion } ?: cursor
        return Plan(leer, if (pendiente != null) maxOf(cursor, pendiente - 1) else maxOf(cursor, tope))
    }
}

/**
 * Una línea por captura de una app de pagos ya vista: `id`, generación, archivo, `clase` (comprobante · otra = pantalla de
 * Yape sin comprobante) y, si es comprobante, sus campos. Tabuladores y saltos dentro de un valor se vuelven espacios.
 */
class Fila(val id: Long, val generacion: Long, val archivo: String, val clase: String, val comprobante: Comprobante?)

object Registro {
    private const val SEP_PAR = '\u001F'
    private const val SEP_KV = '\u001E'

    private fun limpio(s: String?) = s?.replace('\t', ' ')?.replace('\n', ' ')?.replace(SEP_PAR, ' ')?.replace(SEP_KV, ' ') ?: ""

    fun linea(f: Fila): String = buildString {
        append(f.id).append('\t').append(f.generacion).append('\t').append(limpio(f.archivo)).append('\t').append(f.clase)
        val c = f.comprobante ?: return@buildString
        for (v in listOf(c.app?.name, c.direccion?.name, c.centimos?.toString(), c.nombre, c.fecha, c.hora, c.codigo, c.celular,
            c.destino, c.operacion)) append('\t').append(limpio(v))
        append('\t').append(c.pares.entries.joinToString(SEP_PAR.toString()) { limpio(it.key) + SEP_KV + limpio(it.value) })
    }

    fun leer(texto: String): List<Fila> = texto.lineSequence().mapNotNull { l ->
        val c = l.split('\t')
        if (c.size < 4) return@mapNotNull null
        val id = c[0].toLongOrNull() ?: return@mapNotNull null
        fun v(i: Int) = c.getOrNull(i)?.takeIf { it.isNotEmpty() }
        val comp = if (c.size >= 15) Comprobante(
            v(4)?.let { a -> AppPago.entries.firstOrNull { it.name == a } }, v(5)?.let { d -> Direccion.entries.firstOrNull { it.name == d } },
            v(6)?.toLongOrNull(), v(7), v(8), v(9), v(10), v(11), v(12), v(13),
            v(14)?.split(SEP_PAR)?.mapNotNull { p -> p.split(SEP_KV).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap().orEmpty(),
        ) else null
        Fila(id, c[1].toLongOrNull() ?: 0, c[2], c[3], comp)
    }.toList()

    /**
     * Un comprobante por pago: la misma pantalla capturada dos veces (o reenviada) tiene el mismo n.º de operación. Sin
     * n.º, cuenta cada captura. Se queda la primera vista. Ordenado de lo más reciente a lo más viejo.
     */
    fun unicos(filas: List<Fila>): List<Fila> {
        val vistos = HashSet<String>()
        val porOperacion = filas.filter { f ->
            val c = f.comprobante ?: return@filter false
            vistos.add(c.operacion?.let { "${c.app}|$it|${c.fecha}" } ?: "id:${f.id}")
        }
        // Un aviso (clase "aviso") y la captura del MISMO pago: misma dirección y monto, el mismo día y ±3 min. Gana la captura
        // (trae n.º de operación y la imagen).
        val capturas = porOperacion.filter { it.clase != "aviso" }.mapNotNull { it.comprobante }
        return porOperacion.filter { f ->
            if (f.clase != "aviso") return@filter true
            val a = f.comprobante!!
            capturas.none { c -> c.direccion == a.direccion && c.centimos == a.centimos && c.fecha == a.fecha &&
                kotlin.math.abs(minutos(c.hora) - minutos(a.hora)) <= 3 }
        }.sortedByDescending { it.comprobante!!.orden }
    }

    private fun minutos(h: String?): Int = h?.split(':')?.takeIf { it.size == 2 }?.let { (it[0].toIntOrNull() ?: 0) * 60 + (it[1].toIntOrNull() ?: 0) } ?: -999
}

/**
 * Cuándo se CAPTURÓ, según el nombre del archivo (no la fecha del pago). Quien captura hoy
 * un pago antiguo no lo veía, porque la lista ordena por fecha del pago y quedaba abajo.
 * Lo recién capturado va arriba, sea del día que sea el pago.
 */
object Capturas {
    // Un formato: "Screenshot_20261025_223311_…", otro: "Screenshot_2026-10-25-22-33-11…" (hora local del teléfono).
    private val FECHA = Regex("""(20\d\d)[-_]?(\d\d)[-_]?(\d\d)[-_ ]?(\d\d)[-_]?(\d\d)""")

    /** Minutos desde 1970-01-01 00:00 (hora local), o null si el nombre no trae la fecha. */
    fun minuto(archivo: String): Long? {
        val g = FECHA.find(archivo)?.groupValues ?: return null
        val mes = g[2].toInt(); val dia = g[3].toInt(); val h = g[4].toInt(); val m = g[5].toInt()
        if (mes !in 1..12 || dia !in 1..31 || h > 23 || m > 59) return null
        return Dias.desdeCivil(g[1].toInt(), mes, dia) * 1440 + h * 60 + m
    }

    /** Comprobantes capturados en las últimas `ventana` (minutos), lo más nuevo primero; un pago capturado dos veces, una vez. */
    fun recientes(filas: List<Fila>, ahora: Long, ventana: Long = 1440): List<Fila> {
        val vistos = HashSet<String>()
        return filas.mapNotNull { f -> if (f.comprobante == null) null else minuto(f.archivo)?.takeIf { it in ahora - ventana..ahora + 5 }?.let { it to f } }
            .sortedByDescending { it.first }
            .filter { (_, f) -> vistos.add(f.comprobante!!.operacion ?: "id:${f.id}") }
            .map { it.second }
    }
}

/** Calendario sin java.time (núcleo listo para KMP): días desde 1970-01-01 por el algoritmo civil de H. Hinnant. */
object Dias {
    fun desdeCivil(a: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) a - 1 else a
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468
    }

    /** "aaaa-mm-dd" → días, o null. */
    fun de(fecha: String?): Long? {
        val p = fecha?.split('-')?.takeIf { it.size == 3 } ?: return null
        return desdeCivil(p[0].toIntOrNull() ?: return null, p[1].toIntOrNull() ?: return null, p[2].toIntOrNull() ?: return null)
    }

    /** Lunes = 0 … domingo = 6 (el 1970-01-01 fue jueves). */
    fun diaSemana(dias: Long) = Math.floorMod(dias + 3, 7L).toInt()
}

/** Lo que dice la tarjeta del inicio: cuánto salió y entró desde el lunes (la semana peruana) y cuántos pagos fueron. */
data class Semana(val enviado: Long, val recibido: Long, val pagos: Int)

object Resumen {
    fun semana(unicos: List<Comprobante>, hoy: Long): Semana {
        val lunes = hoy - Dias.diaSemana(hoy)
        var env = 0L; var rec = 0L; var n = 0
        for (c in unicos) {
            val d = Dias.de(c.fecha) ?: continue
            if (d < lunes || d > hoy) continue
            n++
            when (c.direccion) { Direccion.ENVIADO -> env += c.centimos ?: 0; Direccion.RECIBIDO -> rec += c.centimos ?: 0; null -> {} }
        }
        return Semana(env, rec, n)
    }

    /** Lo enviado cada día de esta semana, lunes a domingo (las barras de la pantalla). */
    fun porDia(unicos: List<Comprobante>, hoy: Long): LongArray {
        val lunes = hoy - Dias.diaSemana(hoy)
        val r = LongArray(7)
        for (c in unicos) {
            val d = Dias.de(c.fecha) ?: continue
            if (d in lunes..hoy && c.direccion == Direccion.ENVIADO) r[(d - lunes).toInt()] += c.centimos ?: 0
        }
        return r
    }

    /** Céntimos → "S/ 1,250.50", como lo escriben Yape y los bancos peruanos (".00" se omite: "S/ 20"). */
    fun soles(centimos: Long): String {
        val s = Math.abs(centimos) / 100
        val c = Math.abs(centimos) % 100
        val miles = s.toString().reversed().chunked(3).joinToString(",").reversed()
        return (if (centimos < 0) "−" else "") + "S/ " + miles + (if (c != 0L) ".%02d".format(c) else "")
    }
}
