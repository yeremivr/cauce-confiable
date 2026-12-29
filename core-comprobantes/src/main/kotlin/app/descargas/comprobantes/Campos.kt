package app.descargas.comprobantes

enum class Direccion { ENVIADO, RECIBIDO }

/**
 * Un comprobante leído. Montos en CÉNTIMOS (Long: el dinero no se redondea en coma flotante). Fecha "aaaa-mm-dd" y hora
 * "hh:mm" (24 h, hora de Lima tal como la muestra la app). `pares` = todo lo de "DATOS DE LA TRANSACCIÓN" (etiqueta → valor),
 * así una variante nueva no pierde nada aunque no tenga campo propio.
 * Variantes vistas en 40 capturas reales: PERSONA (código de seguridad, celular `*** *** 111`, destino Yape/Plin/
 * banco), SERVICIO (Metropolitano: servicio, código de cliente, titular, "Nº de operación") y NEGOCIO por QR (destino Niubiz).
 * Yape ENMASCARA el apellido: "Ana Per*" (nombre + 3 letras).
 */
data class Comprobante(
    val app: AppPago?,
    val direccion: Direccion?,
    val centimos: Long?,
    val nombre: String?,
    val fecha: String?,
    val hora: String?,
    val codigo: String?,
    val celular: String?,
    val destino: String?,
    val operacion: String?,
    val pares: Map<String, String> = emptyMap(),
) {
    val servicio get() = pares["servicio"]
    val tipo get() = when {
        servicio != null -> "servicio"
        celular != null || codigo != null -> "persona"
        else -> "negocio"
    }
    /** Lo que cada variante DEBE tener (para medir lo completo, no para rechazar). */
    val completo get() = direccion != null && centimos != null && fecha != null && hora != null && operacion != null &&
        when (tipo) { "persona" -> codigo != null && celular != null && destino != null; else -> true }
    /** aaaammddhhmm para ordenar sin fechas de Java. */
    val orden: Long get() = ((fecha ?: "0000-00-00").replace("-", "") + (hora ?: "00:00").replace(":", "")).toLongOrNull() ?: 0L
}

object Campos {
    private val MESES = mapOf("ene" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "ago" to 8,
        "set" to 9, "sep" to 9, "oct" to 10, "nov" to 11, "dic" to 12)

    // El diccionario de PP-OCRv6 no tiene "¡": "¡Yapeaste!" sale "iYapeaste!". "S/" puede salir "5/", "S1", "$/".
    private val MONTO = Regex("""(?:s|5|\$)\s*[/1l|]\s*\.?\s*(\d{1,3}(?:[ ,.]\d{3})*(?:[.,]\d{1,2})?)(?!\d)""", RegexOption.IGNORE_CASE)
    private val FECHA = Regex("""(\d{1,2})\s*(ene|feb|mar|abr|may|jun|jul|ago|set|sep|oct|nov|dic)[a-z]*\.?\s*(20\d\d)""")
    private val HORA = Regex("""(\d{1,2})\s*[:.]\s*(\d{2})\s*([ap])\.?\s*m""")
    private val ETIQUETAS = listOf("operaci" to "operacion", "celular" to "celular", "destino" to "destino",
        "servicio" to "servicio", "digo de cliente" to "cliente", "titular" to "titular", "comercio" to "comercio")

    fun normalizar(t: String) = t.replace('¡', 'i').replace(Regex("\\s+"), " ").trim()

    /** Centímos de "25", "25.50", "11,30", "1,250.00", "1 250". */
    fun aCentimos(s: String): Long? {
        var t = s.replace(" ", "")
        t = when {
            t.contains(',') && t.contains('.') -> t.replace(",", "")
            t.contains(',') -> if (Regex(",\\d{1,2}$").containsMatchIn(t)) t.replace(',', '.') else t.replace(",", "")
            Regex("\\.\\d{3}$").containsMatchIn(t) -> t.replace(".", "")
            else -> t
        }
        val partes = t.split('.')
        val entero = partes[0].toLongOrNull() ?: return null
        val frac = partes.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
        return entero * 100 + frac
    }

    /** Pares etiqueta → valor de las filas que siguen a "DATOS DE LA TRANSACCIÓN" (etiqueta a la izquierda, valor a la derecha). */
    fun pares(filas: List<List<String>>): Map<String, String> {
        val d = LinkedHashMap<String, String>()
        var dentro = false
        for (f in filas) {
            val linea = f.joinToString(" ").lowercase()
            if ("datos de la transacci" in linea) { dentro = true; continue }
            if (dentro && f.size >= 2) {
                val etiqueta = f[0].trimEnd(':', ' ').trim()
                val clave = ETIQUETAS.firstOrNull { it.first in etiqueta.lowercase() }?.second ?: etiqueta.lowercase()
                d[clave] = f.drop(1).joinToString(" ").trim()
            }
        }
        return d
    }

    /** Comprobante de las filas leídas (cada fila = sus segmentos de izquierda a derecha), o null si no lo es. */
    fun de(filasCrudas: List<List<String>>, app: AppPago? = null): Comprobante? {
        val filas = filasCrudas.map { f -> f.map(::normalizar).filter { it.isNotEmpty() } }.filter { it.isNotEmpty() }
        val lineas = filas.map { it.joinToString(" ") }
        val todo = lineas.joinToString("\n").lowercase()
        val direccion = when {
            Regex("yapeaste|pagaste|enviaste|transferiste|plineaste").containsMatchIn(todo) -> Direccion.ENVIADO
            Regex("yapearon|te yape|recibiste|te plinearon").containsMatchIn(todo) -> Direccion.RECIBIDO
            else -> return null
        }
        var centimos: Long? = null
        var nombre: String? = null
        var fecha: String? = null
        var hora: String? = null
        var codigo: String? = null
        for ((i, l) in lineas.withIndex()) {
            val ll = l.lowercase()
            if (centimos == null && !Regex("celular|operaci|c[oó]digo").containsMatchIn(ll)) {
                MONTO.find(l)?.let { m ->
                    centimos = aCentimos(m.groupValues[1])
                    val sig = lineas.getOrNull(i + 1)
                    if (sig != null && !Regex("""\d{4}|[ap]\.?\s?m\b""").containsMatchIn(sig.lowercase())) nombre = sig
                }
            }
            if (fecha == null) FECHA.find(ll)?.let { m ->
                fecha = "%s-%02d-%02d".format(m.groupValues[3], MESES.getValue(m.groupValues[2]), m.groupValues[1].toInt())
            }
            if (hora == null) HORA.find(ll)?.let { m ->
                val hh = m.groupValues[1].toInt() % 12 + if (m.groupValues[3] == "p") 12 else 0
                hora = "%02d:%s".format(hh, m.groupValues[2])
            }
            if (codigo == null && "seguridad" in ll) {
                val digitos = ll.substringAfter("seguridad").filter(Char::isDigit)
                if (digitos.length >= 3) codigo = digitos.takeLast(3)
            }
        }
        val pares = pares(filas)
        val celular = (pares["celular"] ?: lineas.firstOrNull { "celular" in it.lowercase() })
            ?.let { Regex("""(\d{3})\s*$""").find(it.trim())?.groupValues?.get(1) }
        val operacion = (pares["operacion"] ?: lineas.firstOrNull { "operaci" in it.lowercase() })
            ?.replace(" ", "")?.let { Regex("""(\d{6,12})$""").find(it)?.groupValues?.get(1) }
        return Comprobante(app, direccion, centimos, nombre, fecha, hora, codigo, celular, pares["destino"], operacion, pares)
    }
}
