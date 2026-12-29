package app.descargas.comprobantes

import java.text.Normalizer

/**
 * Personas y búsqueda ("busca tu Yape"). Medido antes de construirlo (2 400
 * comprobantes sintéticos, 3 semillas): un índice de TRIGRAMAS pone a la persona correcta entre las 5 primeras el 99,8 % de
 * las veces, también con tipeos y dictado; la clave fonética y la fusión RRF empataron (no se construyen).
 */
object Texto {
    /** minúsculas, sin tildes (la ñ se queda), sin "*" ni signos: "Ana Per*" → "ana per". */
    fun normalizar(s: String): String {
        val d = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        val b = StringBuilder(d.length)
        for ((i, c) in d.withIndex()) {
            if (c == '̃' && i > 0 && d[i - 1] == 'n') { b.setLength(b.length - 1); b.append('ñ'); continue }
            if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
            b.append(if (c.isLetterOrDigit()) c else ' ')
        }
        return ESPACIOS.replace(b.toString(), " ").trim()
    }

    private val ESPACIOS = Regex("\\s+")
}

object Personas {
    /**
     * Quién es la otra parte. Yape enmascara el apellido ("Ana Per*"), así que el nombre solo NO distingue a dos
     * "Ana Per*": la clave junta nombre normalizado + 3 últimos dígitos del celular (`*** *** 111`). Servicio y negocio
     * se agrupan por su nombre.
     */
    fun clave(c: Comprobante): String {
        val n = Texto.normalizar(c.nombre ?: c.destino ?: "?")
        return when (c.tipo) {
            "persona" -> "p:$n|${c.celular ?: ""}"
            "servicio" -> "s:$n"
            else -> "n:$n"
        }
    }

    /**
     * Álbumes por persona con unión-búsqueda: claves iguales se unen; un comprobante SIN celular se une al único grupo
     * con su mismo nombre (si hay dos "Ana Per*" con celulares distintos, queda aparte: no se adivina).
     * Devuelve listas de índices sobre `lista`.
     */
    fun agrupar(lista: List<Comprobante>): List<List<Int>> {
        val padre = IntArray(lista.size) { it }
        fun raiz(x0: Int): Int { var x = x0; while (padre[x] != x) { padre[x] = padre[padre[x]]; x = padre[x] }; return x }
        fun unir(a: Int, b: Int) { val ra = raiz(a); val rb = raiz(b); if (ra != rb) padre[maxOf(ra, rb)] = minOf(ra, rb) }
        val porClave = HashMap<String, Int>()
        for ((i, c) in lista.withIndex()) porClave.putIfAbsent(clave(c), i)?.let { unir(it, i) }
        val celularesPorNombre = HashMap<String, MutableSet<String>>()
        for (c in lista) if (c.tipo == "persona" && c.celular != null)
            celularesPorNombre.getOrPut(Texto.normalizar(c.nombre ?: "")) { HashSet() } += c.celular
        for ((i, c) in lista.withIndex()) {
            if (c.tipo != "persona" || c.celular != null) continue
            val n = Texto.normalizar(c.nombre ?: "")
            val cels = celularesPorNombre[n] ?: continue
            if (cels.size == 1) porClave["p:$n|${cels.first()}"]?.let { unir(it, i) }
        }
        return lista.indices.groupBy(::raiz).values.toList()
    }
}

/**
 * Índice invertido de trigramas sobre nombre + servicio + destino. Una consulta junta las listas de sus trigramas y cuenta
 * coincidencias (ver `buscar`); empates, lo más reciente primero. Filtros que se entienden en
 * peruano: "20 soles" / "s/ 20" → monto exacto; 3 dígitos → final del celular; 6+ dígitos → n.º de operación;
 * "yape" / "plin" → destino; "enviados" / "recibidos" → dirección.
 */
class Indice(private val docs: List<Comprobante>) {
    private val postings = HashMap<Long, IntArray>()
    private val tamanos = IntArray(docs.size)
    private val ordenes = LongArray(docs.size) { docs[it].orden }  // calculado UNA vez: en el comparador costaba 1,7 ms

    init {
        val tmp = HashMap<Long, MutableList<Int>>()
        for ((i, c) in docs.withIndex()) {
            val g = trigramas(texto(c))
            tamanos[i] = g.size
            for (t in g) tmp.getOrPut(t) { ArrayList() } += i
        }
        for ((t, l) in tmp) postings[t] = l.toIntArray()
    }

    private fun texto(c: Comprobante) = Texto.normalizar(listOfNotNull(c.nombre, c.servicio, c.destino).joinToString(" "))

    data class Acierto(val doc: Int, val puntaje: Double)

    /**
     * Puntaje = COBERTURA (qué parte de los trigramas de lo escrito aparece en el documento: buscar mientras se escribe;
     * con Jaccard, "metro" se diluía en "Metropolitano y Corredores Recarga de Tarjetas") + Jaccard × 0,001 para desempatar.
     * Contadores en un IntArray + lista de tocados: sin HashMap ni enteros en caja (2,1 ms → medido en Pruebas).
     */
    fun buscar(consulta: String, limite: Int = 20): List<Acierto> {
        var q = " " + Texto.normalizar(consulta.replace("s/", " soles ").replace("S/", " soles ")) + " "
        var monto: Long? = null
        MONTO_ANTES.find(q)?.let { m -> monto = Campos.aCentimos(m.groupValues[1]); q = q.replace(m.value, " ") }
        if (monto == null) MONTO_DESPUES.find(q)?.let { m -> monto = Campos.aCentimos(m.groupValues[1]); q = q.replace(m.value, " ") }
        val digitos = DIGITOS.findAll(q).map { it.groupValues[1] }.toList()
        for (d in digitos) q = q.replace(" $d ", " ")
        var direccion: Direccion? = null
        if (ENVIADOS.containsMatchIn(q)) direccion = Direccion.ENVIADO
        if (RECIBIDOS.containsMatchIn(q)) direccion = Direccion.RECIBIDO
        q = RELLENO.replace(q, " ").trim()
        val filtroMonto = monto
        fun pasa(c: Comprobante) = (filtroMonto == null || c.centimos == filtroMonto) && (direccion == null || c.direccion == direccion) &&
            digitos.all { d -> if (d.length == 3) c.celular == d || c.codigo == d else c.operacion?.contains(d) == true }
        val res = ArrayList<Acierto>()
        if (q.isBlank()) {
            for (d in docs.indices) if (pasa(docs[d])) res += Acierto(d, 1.0)
        } else {
            val g = trigramas(q)
            val cuenta = IntArray(docs.size)
            val tocados = IntArray(docs.size)
            var nt = 0
            for (t in g) {
                val lista = postings[t] ?: continue
                for (d in lista) if (cuenta[d]++ == 0) tocados[nt++] = d
            }
            for (k in 0 until nt) {
                val d = tocados[k]
                val n = cuenta[d]
                val cobertura = n.toDouble() / g.size
                if (cobertura < 0.34 || !pasa(docs[d])) continue
                res += Acierto(d, cobertura + 0.001 * n / (g.size + tamanos[d] - n))
            }
        }
        res.sortWith(compareByDescending<Acierto> { it.puntaje }.thenByDescending { ordenes[it.doc] })
        return if (res.size > limite) res.subList(0, limite) else res
    }

    companion object {
        private val MONTO_ANTES = Regex("""\s(\d+(?:[.,]\d{1,2})?)\s+(?:soles|sol|lucas|luquitas)\s""")
        private val MONTO_DESPUES = Regex("""\s(?:soles|sol)\s+(\d+(?:[.,]\d{1,2})?)\s""")
        private val DIGITOS = Regex("""\s(\d{3,12})\s""")
        private val ENVIADOS = Regex("""\s(enviad[oa]s?|yapee|pague)\s""")
        private val RECIBIDOS = Regex("""\s(recibid[oa]s?|me yapearon)\s""")
        private val RELLENO = Regex("""\s(enviad[oa]s?|recibid[oa]s?|yapee|pague|me|yapearon|soles|sol)(?=\s)""")

        /** Trigramas con relleno ("  m", " ma", …) empacados en un Long: sin cadenas en el camino caliente. */
        fun trigramas(s: String): Set<Long> {
            val t = "  $s "
            val r = HashSet<Long>(t.length)
            for (i in 0..t.length - 3) r += (t[i].code.toLong() shl 32) or (t[i + 1].code.toLong() shl 16) or t[i + 2].code.toLong()
            return r
        }
    }
}
