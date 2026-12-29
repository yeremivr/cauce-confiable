package app.descargas.comprobantes

/** Mini-arnés sin dependencias (igual que los otros núcleos). Fixtures SINTÉTICAS: ninguna captura real. */
private var aciertos = 0
private val fallos = ArrayList<String>()

private fun comprobar(nombre: String, condicion: Boolean, detalle: () -> String = { "" }) {
    if (condicion) aciertos++ else fallos += "FALLA  $nombre  ${detalle()}"
}

private const val MORADO = 0xFF6A008A.toInt()
private const val BLANCO = 0xFFFFFFFF.toInt()
private const val TINTA = 0xFF2B2B3A.toInt()
private const val TURQUESA = 0xFF00BEAA.toInt()
private const val GRIS_CASILLA = 0xFFF0F0F5.toInt()

private fun lienzo(w: Int, h: Int, fondo: Int) = Lienzo(w, h, IntArray(w * h) { fondo })
private fun Lienzo.rect(y0: Int, y1: Int, x0: Int, x1: Int, color: Int) {
    for (y in y0 until y1) for (x in x0 until x1) px[y * ancho + x] = color
}

/** Un "glifo" pseudoaleatorio pero determinista (semilla) dentro de una caja. */
private fun Lienzo.glifo(y0: Int, x0: Int, alto: Int, ancho: Int, semilla: Int) {
    val r = java.util.Random(semilla.toLong())
    for (y in y0 until y0 + alto step 4) for (x in x0 until x0 + ancho step 4) if (r.nextBoolean()) rect(y, y + 4, x, x + 4, TINTA)
}

private fun filas(vararg f: List<String>) = f.toList()

fun main() {
    // ── 0. App por el nombre del archivo ─────────────────────────────────────────────────────────────────────────────
    comprobar("captura de Yape", Plantilla.app("Screenshot_20261025_202921_com_bcp_innovacxion_yapeapp_mWLPs6.jpg") == AppPago.YAPE)
    comprobar("Xiaomi Yape", Plantilla.app("Screenshot_2026-10-25-20-29-21-123_com.bcp.innovacxion.yapeapp.jpg") == AppPago.YAPE)
    comprobar("Samsung Yape (etiqueta)", Plantilla.app("Screenshot_20261025-202921_Yape.jpg") == AppPago.YAPE)
    comprobar("Interbank", Plantilla.app("Screenshot_20261025_202921_pe_com_interbank_mobilebanking.jpg") == AppPago.INTERBANK)
    comprobar("BCP banca", Plantilla.app("Screenshot_20261025_202921_com_bcp_bank_bcp_MainActivity.jpg") == AppPago.BCP)
    comprobar("Banco de la Nación", Plantilla.app("Screenshot_20261025_202921_pe_com_bn_app_bancodelanacion.jpg") == AppPago.BANCO_NACION)
    comprobar("YouTube no es de pagos", Plantilla.app("Screenshot_20260108_085230_YouTube ReVanced.jpg") == null)
    comprobar("Cauce no es de pagos", Plantilla.app("Screenshot_20261025_200210_app_descargas_cauce_CompartirActivity.jpg") == null)

    // ── 1. Tarjeta en la miniatura (135 × 302, como 1080 × 2412 a 1/8) ───────────────────────────────────────────────
    val chico = lienzo(135, 302, MORADO).apply {
        rect(78, 204, 6, 130, BLANCO)
        rect(90, 96, 12, 60, TINTA)       // "texto" adentro: no toca las franjas del margen interior
        rect(120, 128, 70, 115, TINTA)
    }
    comprobar("tarjeta encontrada", Plantilla.tarjeta(chico) == Caja(78, 204, 6, 130)) { "${Plantilla.tarjeta(chico)}" }
    comprobar("todo blanco no es tarjeta (sin fondo de color)", Plantilla.tarjeta(lienzo(135, 302, BLANCO)) == null)
    comprobar("todo morado no es tarjeta", Plantilla.tarjeta(lienzo(135, 302, MORADO)) == null)
    val corta = lienzo(135, 302, MORADO).apply { rect(100, 150, 6, 130, BLANCO) }
    comprobar("tarjeta < 25 % del alto no cuenta", Plantilla.tarjeta(corta) == null)

    // ── 2. Segmentos por proyección (1080 de ancho, escala 1) ───────────────────────────────────────────────────────
    val img = lienzo(1080, 1800, MORADO).apply {
        rect(700, 1700, 36, 1044, BLANCO)
        rect(760, 800, 70, 330, TINTA)                      // título
        rect(760, 800, 800, 1000, TURQUESA)                 // "Compartir": el canal verde no lo ve
        rect(850, 895, 70, 200, TINTA); rect(850, 895, 215, 400, TINTA)   // dos palabras: un solo segmento
        rect(950, 990, 70, 360, TINTA); rect(950, 990, 780, 1010, TINTA)  // etiqueta | valor: dos segmentos
        rect(1030, 1032, 36, 1044, TINTA)                   // separador de 2 px: fuera
        rect(1100, 1160, 900, 960, GRIS_CASILLA); rect(1110, 1150, 920, 940, TINTA)  // casilla gris con un dígito
    }
    val segs = Plantilla.segmentos(img, Caja(700, 1700, 36, 1044), 1.0)
    val esperados = listOf(Caja(760, 800, 70, 330), Caja(850, 895, 70, 400), Caja(950, 990, 70, 360), Caja(950, 990, 780, 1010),
        Caja(1110, 1150, 920, 940))
    comprobar("segmentos por proyección", segs == esperados) { "$segs" }
    comprobar("filas: etiqueta y valor en la misma fila", Plantilla.filas(segs) == listOf(listOf(0), listOf(1), listOf(2, 3), listOf(4))) { "${Plantilla.filas(segs)}" }
    // A media resolución (escala 0,5) los umbrales se ajustan solos: mismo número de segmentos.
    val medio = lienzo(540, 900, MORADO).apply {
        rect(350, 850, 18, 522, BLANCO); rect(380, 400, 35, 165, TINTA); rect(475, 495, 35, 180, TINTA); rect(475, 495, 390, 505, TINTA)
        rect(515, 516, 18, 522, TINTA)
    }
    comprobar("media resolución", Plantilla.segmentos(medio, Caja(350, 850, 18, 522), 0.5).size == 3) { "${Plantilla.segmentos(medio, Caja(350, 850, 18, 522), 0.5)}" }

    // ── 3. Memoria de huellas ────────────────────────────────────────────────────────────────────────────────────────
    val m = Memoria()
    val g = lienzo(800, 300, BLANCO).apply { glifo(20, 20, 48, 240, 7); glifo(20, 400, 48, 240, 7); glifo(150, 20, 48, 240, 99) }
    val h1 = m.huella(g, Caja(20, 68, 20, 260))
    m.guardar(h1, "Nro. de operación", 0.98f)
    comprobar("misma etiqueta en otra posición: de la memoria", m.buscar(m.huella(g, Caja(20, 68, 400, 640)))?.first == "Nro. de operación")
    comprobar("otra etiqueta: no", m.buscar(m.huella(g, Caja(150, 198, 20, 260))) == null)
    g.rect(30, 33, 30, 33, BLANCO)                          // ruido tipo JPEG: unos pocos píxeles
    comprobar("con ruido leve: sigue siendo la misma", m.buscar(m.huella(g, Caja(20, 68, 20, 260)))?.first == "Nro. de operación")
    val m2 = Memoria().apply { cargar(m.guardarComo()) }
    comprobar("guardar y cargar la memoria", m2.tamano == 1 && m2.buscar(h1)?.first == "Nro. de operación")

    // ── 4. Campos (textos de OCR anonimizados, con las confusiones reales) ───────────────────────────────────────────
    val p2p = Campos.de(filas(listOf("iYapeaste!"), listOf("S/1"), listOf("Ana Per*"), listOf("白24oct.2026 | ① 08:01p.m."),
        listOf("CÓDIGO DE SEGURIDAD0", "3", "8", "1"), listOf("DATOS DE LA TRANSACCIÓN"), listOf("Nro. de celular", "*** *** 111"),
        listOf("Destino", "Yape"), listOf("Nro. de operación", "12345678")), AppPago.YAPE)
    comprobar("persona: dirección", p2p?.direccion == Direccion.ENVIADO)
    comprobar("persona: monto S/1 = 100 céntimos", p2p?.centimos == 100L) { "${p2p?.centimos}" }
    comprobar("persona: nombre enmascarado", p2p?.nombre == "Ana Per*") { "${p2p?.nombre}" }
    comprobar("persona: fecha y hora 24 h", p2p?.fecha == "2026-10-24" && p2p.hora == "20:01") { "${p2p?.fecha} ${p2p?.hora}" }
    comprobar("persona: código (el ícono se lee 0)", p2p?.codigo == "381") { "${p2p?.codigo}" }
    comprobar("persona: celular y operación", p2p?.celular == "111" && p2p.operacion == "12345678" && p2p.destino == "Yape")
    comprobar("persona: completo", p2p?.completo == true && p2p.tipo == "persona")
    val rec = Campos.de(filas(listOf("iTe Yapearon!"), listOf("S/20"), listOf("Luis Gar*"), listOf("24 oct. 2026 | 09:37 a. m."),
        listOf("DATOS DE LA TRANSACCIÓN"), listOf("Nro. de operación", "07654321")))
    comprobar("recibido, 09:37, cero inicial", rec?.direccion == Direccion.RECIBIDO && rec.centimos == 2000L && rec.hora == "09:37" &&
        rec.operacion == "07654321") { "$rec" }
    val serv = Campos.de(filas(listOf("iYapeaste!"), listOf("S/3"), listOf("Metropolitano y Corredores"),
        listOf("25oct.2026 | 03:39p.m."), listOf("DATOS DE LA TRANSACCIÓN"), listOf("Servicio:", "Recarga de Tarjetas"),
        listOf("Código de cliente:", "1111222233"), listOf("Titular:", "Tarj. Preferencial Estudiante"),
        listOf("Nº de operación:", "00112233")))
    comprobar("servicio: tipo, nombre y pares", serv?.tipo == "servicio" && serv.nombre == "Metropolitano y Corredores" &&
        serv.pares["cliente"] == "1111222233" && serv.operacion == "00112233" && serv.completo) { "$serv" }
    val qr = Campos.de(filas(listOf("iYapeaste!"), listOf("S/ 1.50"), listOf("Bodega Rosita"), listOf("07 oct. 2026 | 06:48 p. m."),
        listOf("DATOS DE LA TRANSACCIÓN"), listOf("Destino", "Niubiz"), listOf("Nro. de operación", "00998877")))
    comprobar("negocio por QR", qr?.tipo == "negocio" && qr.centimos == 150L && qr.destino == "Niubiz" && qr.completo) { "$qr" }
    comprobar("no es comprobante", Campos.de(filas(listOf("Hola, Ana"), listOf("Saldo S/ 150.00"))) == null)
    comprobar("5/ leído por S/", Campos.aCentimos("11.30") == 1130L && Campos.de(filas(listOf("iYapeaste!"), listOf("5/ 11.30")))?.centimos == 1130L)
    comprobar("S1 leído por S/", Campos.de(filas(listOf("iYapeaste!"), listOf("S1 4")))?.centimos == 400L)
    comprobar("miles y decimales", Campos.aCentimos("1,250.50") == 125050L && Campos.aCentimos("11,30") == 1130L &&
        Campos.aCentimos("1.250") == 125000L && Campos.aCentimos("1 250") == 125000L)

    // ── 5. Personas (unión-búsqueda con clave compuesta) ─────────────────────────────────────────────────────────────
    fun pc(nombre: String, cel: String?, oper: String) = Comprobante(AppPago.YAPE, Direccion.ENVIADO, 100, nombre, "2026-10-24", "10:00",
        "123", cel, "Yape", oper)
    val gente = listOf(pc("Ana Per*", "111", "1"), pc("Ana Per*", "111", "2"), pc("Ana Per*", "999", "3"), pc("Ana Per*", null, "4"),
        pc("Luis Gar*", "222", "5"), pc("Luis Gar*", null, "6"), serv!!, serv.copy(operacion = "7"))
    val grupos = Personas.agrupar(gente).map { it.sorted() }.sortedBy { it.first() }
    comprobar("personas: dos 'Ana Per*' distintas por celular; la sin celular queda aparte (ambigua)",
        grupos == listOf(listOf(0, 1), listOf(2), listOf(3), listOf(4, 5), listOf(6, 7))) { "$grupos" }

    // ── 6. Búsqueda ──────────────────────────────────────────────────────────────────────────────────────────────────
    val docs = listOf(p2p!!, rec!!, serv, Comprobante(AppPago.YAPE, Direccion.ENVIADO, 400, "Jose Qui*", "2026-10-25", "12:52", "456",
        "333", "Yape", "22334455"))
    val ix = Indice(docs)
    fun primero(q: String) = ix.buscar(q).firstOrNull()?.doc
    comprobar("busca 'jose'", primero("jose") == 3)
    comprobar("busca con tipeo 'jse qui'", primero("jse qui") == 3) { "${ix.buscar("jse qui")}" }
    comprobar("busca 'José' con tilde", primero("José") == 3)
    comprobar("busca 'luis 20 soles'", primero("luis 20 soles") == 1)
    comprobar("busca 's/ 3'", primero("s/ 3") == 2) { "${ix.buscar("s/ 3")}" }
    comprobar("busca '111' (final del celular)", primero("111") == 0)
    comprobar("busca 'metro'", primero("metro") == 2)
    comprobar("busca 'recibidos'", ix.buscar("recibidos").map { it.doc } == listOf(1))
    comprobar("busca n.º de operación parcial", primero("12345678") == 0)
    comprobar("sin resultados para lo que no está", ix.buscar("zzz qqq").isEmpty())

    // ── 6-bis. Lector: memoria + salida temprana, con un OCR falso (sin ONNX) ────────────────────────────────────────
    val tarjetaImg = lienzo(1080, 900, BLANCO).apply {
        glifo(40, 60, 48, 240, 1)           // "iYapeaste!"
        glifo(140, 60, 48, 120, 2)          // "S/1"
        glifo(240, 60, 48, 200, 3); glifo(240, 700, 48, 200, 4)   // "Destino" | "Yape"
        glifo(340, 60, 48, 200, 3); glifo(340, 700, 48, 200, 4)   // la MISMA fila otra vez: debe salir de la memoria
    }
    val segsT = listOf(Caja(40, 88, 60, 300), Caja(140, 188, 60, 180), Caja(240, 288, 60, 260), Caja(240, 288, 700, 900),
        Caja(340, 388, 60, 260), Caja(340, 388, 700, 900))
    val textosFalsos = mapOf(segsT[0] to "iYapeaste!", segsT[1] to "S/1", segsT[2] to "Destino", segsT[3] to "Yape")
    val cuenta = Plantilla.Cuenta()
    val leidas = Plantilla.leer(tarjetaImg, segsT, Memoria(), cuenta) { c -> (textosFalsos[c] ?: "?") to 0.9f }
    comprobar("lector: filas en orden", leidas == listOf(listOf("iYapeaste!"), listOf("S/1"), listOf("Destino", "Yape"), listOf("Destino", "Yape"))) { "$leidas" }
    comprobar("lector: la fila repetida sale de la memoria", cuenta.red == 4 && cuenta.memoria == 2) { "red ${cuenta.red} memoria ${cuenta.memoria}" }
    val cuenta2 = Plantilla.Cuenta()
    val otra = Plantilla.leer(tarjetaImg, segsT, Memoria(), cuenta2) { c -> (if (c == segsT[0]) "Tus movimientos" else "x") to 0.9f }
    comprobar("variable: fecha, monto y operación sí; dígito suelto y etiqueta no",
        Plantilla.variable("26 set. 2026") && Plantilla.variable("S/ 5") && Plantilla.variable("87654321") && !Plantilla.variable("5") && !Plantilla.variable("Destino"))
    val cuentaVar = Plantilla.Cuenta()
    Plantilla.leer(tarjetaImg, segsT, Memoria(), cuentaVar) { _ -> "iYapeaste! 28 set. 2026" to 0.9f }
    comprobar("lector: una fecha repetida NUNCA sale de la memoria (26 vs 28 set.)", cuentaVar.memoria == 0 && cuentaVar.red == segsT.size) {
        "red ${cuentaVar.red} memoria ${cuentaVar.memoria}" }
    comprobar("lector: salida temprana si no es un comprobante", otra == null && cuenta2.cortes == 1 && cuenta2.red == 1) { "red ${cuenta2.red}" }

    // ── 7. Rendimiento (JVM de la PC) ───────────────────────────────────────────────────────
    val r = java.util.Random(1)
    val nombres = listOf("Ana", "Luis", "Jose", "Maria", "Diego", "Rosa", "Kevin", "Milagros", "Jhon", "Xiomara")
    val ap = listOf("Per", "Vil", "Qui", "Flo", "Rod", "Hua", "Mam", "Cha", "Var", "Sal")
    val muchos = List(5000) { i -> Comprobante(AppPago.YAPE, Direccion.ENVIADO, (r.nextInt(5000) + 1).toLong() * 10,
        "${nombres[r.nextInt(10)]} ${ap[r.nextInt(10)]}*", "2026-%02d-%02d".format(r.nextInt(12) + 1, r.nextInt(28) + 1), "10:00",
        "%03d".format(r.nextInt(1000)), "%03d".format(r.nextInt(1000)), "Yape", "%08d".format(i)) }
    var t0 = System.nanoTime()
    val grande = Indice(muchos)
    val msIndice = (System.nanoTime() - t0) / 1e6
    repeat(50) { grande.buscar("maria flo") }
    val tiempos = LongArray(200) { k -> val t = System.nanoTime(); grande.buscar(if (k % 2 == 0) "maria flo" else "kvin hua 20 soles"); System.nanoTime() - t }
    tiempos.sort()
    val usMediana = tiempos[100] / 1000.0
    comprobar("consulta < 1 ms con 5 000 comprobantes", usMediana < 1000) { "$usMediana µs" }
    val grandeImg = lienzo(540, 1206, MORADO).apply {
        rect(350, 860, 18, 522, BLANCO)
        for (k in 0 until 12) rect(380 + k * 38, 400 + k * 38, 35, 35 + 60 + (k * 37) % 400, TINTA)
    }
    repeat(20) { Plantilla.segmentos(grandeImg, Caja(350, 860, 18, 522), 0.5) }
    t0 = System.nanoTime()
    repeat(100) { Plantilla.segmentos(grandeImg, Caja(350, 860, 18, 522), 0.5) }
    val msSeg = (System.nanoTime() - t0) / 1e6 / 100
    t0 = System.nanoTime()
    repeat(1000) { Plantilla.tarjeta(chico) }
    val usTarjeta = (System.nanoTime() - t0) / 1e3 / 1000

    // ── 8. F4: cursor de generaciones, registro y resumen (fixtures inventadas) ─────────────────────────────────────────
    val caps = listOf(Captura(10, 100, false, "a"), Captura(11, 101, true, "b"), Captura(12, 102, false, "c"))
    val p1 = Cursor.planear(caps, 99, emptySet())
    comprobar("cursor: lee lo listo y espera a la pendiente", p1.leer.map { it.id } == listOf(10L, 12L) && p1.cursor == 100L) { "${p1.leer.map { it.id }} ${p1.cursor}" }
    val p2 = Cursor.planear(listOf(Captura(11, 101, false, "b"), Captura(12, 102, false, "c")), p1.cursor, setOf(10L, 12L))
    comprobar("cursor: al soltarse la pendiente, solo ella", p2.leer.map { it.id } == listOf(11L) && p2.cursor == 102L) { "${p2.leer.map { it.id }} ${p2.cursor}" }
    comprobar("cursor: sin nada nuevo no retrocede", Cursor.planear(emptyList(), 102, emptySet()).cursor == 102L)
    val falsa = Comprobante(AppPago.YAPE, Direccion.ENVIADO, 2050, "Zoe Tes*", "2026-10-21", "09:15", "123", "999", "Yape", "00012345",
        mapOf("destino" to "Yape", "nota\tcon tab" to "x"))
    val filasReg = listOf(Fila(5, 50, "Screenshot_x_com_bcp_innovacxion_yapeapp.jpg", "comprobante", falsa), Fila(6, 51, "y.jpg", "otra", null),
        Fila(7, 52, "z.jpg", "comprobante", falsa.copy(hora = "09:16")))
    val texto = filasReg.joinToString("\n") { Registro.linea(it) }
    val vuelta = Registro.leer(texto)
    comprobar("registro: ida y vuelta", vuelta.size == 3 && vuelta[0].comprobante == falsa.copy(pares = mapOf("destino" to "Yape", "nota con tab" to "x")) &&
        vuelta[1].comprobante == null && vuelta[1].clase == "otra") { "${vuelta.map { it.comprobante }}" }
    comprobar("registro: la misma operación capturada dos veces cuenta una", Registro.unicos(vuelta).size == 1)
    comprobar("días: 1970-01-01 = 0 y fue jueves", Dias.desdeCivil(1970, 1, 1) == 0L && Dias.diaSemana(0) == 3)
    comprobar("días: 2026-10-25 fue domingo", Dias.diaSemana(Dias.desdeCivil(2026, 10, 25)) == 6)
    val hoy = Dias.desdeCivil(2026, 10, 23)  // viernes
    val sem = Resumen.semana(listOf(falsa, falsa.copy(fecha = "2026-10-19", centimos = 1000), falsa.copy(fecha = "2026-10-18"),
        falsa.copy(direccion = Direccion.RECIBIDO, centimos = 700)), hoy)
    comprobar("semana: desde el lunes, sin el domingo anterior", sem == Semana(3050, 700, 3)) { "$sem" }
    val barras = Resumen.porDia(listOf(falsa, falsa.copy(fecha = "2026-10-19", centimos = 1000), falsa.copy(direccion = Direccion.RECIBIDO)), hoy)
    comprobar("barras: lunes 10, martes 0, miércoles 20.50", barras.toList() == listOf(1000L, 0L, 2050L, 0L, 0L, 0L, 0L)) { barras.toList().toString() }
    val minEsperado = Capturas.minuto("Screenshot_20261025_223311_com_bcp_innovacxion_yapeapp_x.jpg")
    comprobar("captura: minuto del nombre (dos formatos)", minEsperado == Dias.desdeCivil(2026, 10, 25) * 1440 + 22 * 60 + 33 &&
        Capturas.minuto("Screenshot_2026-10-25-22-33-11-123_com.bcp.innovacxion.yapeapp.jpg") == minEsperado && Capturas.minuto("foto.jpg") == null &&
        Capturas.minuto("Aviso_20261025_223311") == minEsperado) { "$minEsperado" }
    val viejaPago = falsa.copy(fecha = "2026-09-26", operacion = "111")
    val recien = Capturas.recientes(listOf(Fila(1, 1, "Screenshot_20261020_100000_yapeapp.jpg", "comprobante", falsa),
        Fila(2, 2, "Screenshot_20261025_223045_yapeapp.jpg", "comprobante", viejaPago),
        Fila(3, 3, "Screenshot_20261025_223311_yapeapp.jpg", "comprobante", viejaPago), Fila(4, 4, "Screenshot_20261025_223400_yapeapp.jpg", "otra", null)),
        minEsperado!! + 2)
    comprobar("recientes: lo capturado hoy arriba aunque el pago sea de septiembre, sin repetir", recien.map { it.id } == listOf(3L)) { recien.map { it.id }.toString() }
    // ── 9. Tono: el color de la app desde la captura y la mezcla en Oklab ────────────────────────────────────────────
    val capturaMorada = lienzo(135, 301, MORADO).apply { rect(80, 250, 8, 127, BLANCO); rect(10, 60, 30, 100, TINTA) }
    comprobar("tono: el morado del margen, no la tarjeta ni la ilustración", Tono.deCaptura(capturaMorada, Caja(80, 250, 8, 127)) == MORADO) {
        Integer.toHexString(Tono.deCaptura(capturaMorada, Caja(80, 250, 8, 127)) ?: 0) }
    comprobar("tono: sin fondo de color, null", Tono.deCaptura(lienzo(135, 301, BLANCO), null) == null)
    val ida = Tono.aOklab(MORADO)
    comprobar("oklab: ida y vuelta exacta", Tono.deOklab(ida[0], ida[1], ida[2]) == MORADO)
    comprobar("oklab: extremos de la mezcla", Tono.mezclar(BLANCO, MORADO, 0f) == BLANCO && Tono.mezclar(BLANCO, MORADO, 1f) == MORADO)
    val gris = 0xFF808080.toInt()
    val medioOk = Tono.aOklab(Tono.mezclar(0xFF2E7D32.toInt(), MORADO, 0.5f))
    comprobar("oklab: el medio de verde→morado es más claro que en sRGB (no se ensucia)",
        medioOk[0] > Tono.aOklab((0xFF shl 24) or (((0x2E + 0x6A) / 2) shl 16) or (((0x7D + 0x00) / 2) shl 8) or ((0x32 + 0x8A) / 2))[0]) { medioOk.toList().toString() }
    comprobar("contraste: blanco/negro = 21 y blanco sobre el morado ≥ 4,5", kotlin.math.abs(Tono.contraste(BLANCO, 0xFF000000.toInt()) - 21) < 0.01 &&
        Tono.contraste(BLANCO, MORADO) >= 4.5 && Tono.contraste(BLANCO, gris) < 4.5) { "%.2f".format(Tono.contraste(BLANCO, MORADO)) }
    // ── 10. Avisos de Yape (una forma comprobada en un teléfono real + las formas habituales inventadas) ─────
    val av1 = Avisos.leer("¡Te yapearon!", "Zoe T. te yapeó S/ 5.50", "2026-10-25", "21:10")
    comprobar("aviso: recibido con nombre y monto", av1?.direccion == Direccion.RECIBIDO && av1.centimos == 550L && av1.nombre == "Zoe T.") { "$av1" }
    val av2 = Avisos.leer("Yape", "Yapeaste S/ 12 a Luis Q.", "2026-10-25", "21:12")
    comprobar("aviso: enviado", av2?.direccion == Direccion.ENVIADO && av2.centimos == 1200L && av2.nombre == "Luis Q.") { "$av2" }
    val av3 = Avisos.leer("Yape", "Recibiste S/ 3 de Ana R.", "2026-10-25", "21:13")
    comprobar("aviso: recibiste … de …", av3?.direccion == Direccion.RECIBIDO && av3.centimos == 300L && av3.nombre == "Ana R.") { "$av3" }
    // FORMA real de Yape con valores INVENTADOS. El aviso da el monto con un decimal ("2.5" → 250).
    val av4 = Avisos.leer("Confirmación de Pago", "Rosa Qui* te envió un pago por S/ 2.5. El cód. de seguridad es: 482", "2026-10-26", "09:15")
    comprobar("aviso con la forma real de Yape: recibido, monto, nombre y código", av4?.direccion == Direccion.RECIBIDO && av4.centimos == 250L && av4.nombre == "Rosa Qui*" && av4.codigo == "482") { "$av4" }
    comprobar("aviso: promoción sin pago no se anota", Avisos.leer("Yape", "¡Gana S/ 50 invitando a tus amigos!", "2026-10-25", "10:00") == null)
    val captura5 = falsa.copy(direccion = Direccion.RECIBIDO, centimos = 550, fecha = "2026-10-25", hora = "21:11", operacion = "777")
    val unico = Registro.unicos(listOf(Fila(-1, 0, "aviso:1", "aviso", av1!!), Fila(20, 20, "Screenshot_x.jpg", "comprobante", captura5)))
    comprobar("aviso + captura del mismo pago = uno (gana la captura)", unico.size == 1 && unico[0].clase == "comprobante") { unico.map { it.clase }.toString() }
    comprobar("soles al estilo de Yape", Resumen.soles(2050) == "S/ 20.50" && Resumen.soles(2000) == "S/ 20" && Resumen.soles(125050) == "S/ 1,250.50") {
        "${Resumen.soles(2050)} ${Resumen.soles(2000)} ${Resumen.soles(125050)}" }

    println("comprobantes: $aciertos aciertos, ${fallos.size} fallos")
    println("  índice de 5 000: %.1f ms al construir · consulta mediana %.0f µs".format(msIndice, usMediana))
    println("  tarjeta en la miniatura: %.1f µs · segmentos de una tarjeta a 1/2: %.2f ms".format(usTarjeta, msSeg))
    fallos.forEach(::println)
    if (fallos.isNotEmpty()) kotlin.system.exitProcess(1)
}
