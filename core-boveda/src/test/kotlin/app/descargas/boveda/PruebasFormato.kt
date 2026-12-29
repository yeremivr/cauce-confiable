package app.descargas.boveda

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.random.Random

/** El dispositivo de confianza en memoria: guarda bytes por Id, como receptor_boveda.py. */
internal class AlmacenMemoria : Almacen {
    val objetos = LinkedHashMap<Id, ByteArray>()
    var indice: ByteArray? = null
    override fun poner(id: Id, datos: ByteArray) {
        objetos.putIfAbsent(id, datos.copyOf())
    }
    override fun traer(id: Id) = objetos[id]?.copyOf()
    override fun ponerIndice(datos: ByteArray) {
        indice = datos.copyOf()
    }
    override fun traerIndice() = indice?.copyOf()
}

private fun corrupta(bloque: () -> Unit): Boolean = try {
    bloque()
    false
} catch (e: BovedaCorrupta) {
    true
}

/** Árbol de Merkle: vectores de Certificate Transparency, «la raíz cambia si y solo si…», pruebas de inclusión. */
internal fun probarMerkle() {
    val ct = listOf(byteArrayOf(), byteArrayOf(0), byteArrayOf(0x10), byteArrayOf(0x20, 0x21), byteArrayOf(0x30, 0x31),
        byteArrayOf(0x40, 0x41, 0x42, 0x43), ByteArray(8) { (0x50 + it).toByte() }, ByteArray(16) { (0x60 + it).toByte() })
    val raicesCt = listOf("6e340b9cffb37a989ca544e6bb780a2c78901d3fb33738768511a30617afa01d",
        "fac54203e7cc696cf0dfcb42c92a1d9dbaf70ad9e621f4bd8d98662f00e3c125",
        "aeb6bcfe274b70a14fb067a5e5578264db0fa9b51af5e0ba159158f329e06e77",
        "d37ee418976dd95753c1c73862b9398fa2a2cf9b4ff0fdfe8b30cd95209614b7",
        "4e3bbb1f7b478dcfe71fb631631519a3bca12c9aefca1612bfce4c13a86264d4",
        "76e67dadbcdf1e10e1b74ddc608abd2f98dfb16fbce75277b5232a127f2087ef",
        "ddb89be403809e325750d3d263cd78929c2942b7942a34b77e122c9594a74c8c",
        "5dc9da79a70659a9ad559cb701ded9a2ab9d823aad2f4960cfe370eff4604328")
    comprobar("Merkle = vectores de Certificate Transparency (8 tamaños; confirmados con Python)",
        (1..8).all { n -> Merkle.raiz(ct.take(n).map(Merkle::hoja)).hex() == raicesCt[n - 1] })
    comprobar("Merkle vacío = SHA-256 de la cadena vacía", Merkle.raiz(emptyList()).hex() ==
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")

    val azar = Random(6962)
    var siYsolo = true
    var pruebasBien = 0
    var pruebasTotal = 0
    var rechazos = 0
    var intentosFalsos = 0
    var largoMaximoOk = true
    for (n in 1..130) {
        val ids = List(n) { Id(azar.nextBytes(16)) }
        val indice = Indice(1, ids)
        if (!Indice(1, ids.shuffled(azar)).raiz.contentEquals(indice.raiz)) siYsolo = false
        val hojas = indice.manifiestos.map { Merkle.hoja(it.b) }
        for (m in 0 until n) {
            val otro = indice.manifiestos.toMutableList().also { val b = it[m].b.copyOf(); b[azar.nextInt(16)] = (b[0] + 1).toByte(); it[m] = Id(b) }
            if (Merkle.raiz(otro.map { Merkle.hoja(it.b) }).contentEquals(indice.raiz) && otro[m] != indice.manifiestos[m]) siYsolo = false
            val p = Merkle.prueba(hojas, m)
            pruebasTotal++
            if (Merkle.verificar(hojas[m], m, n, p, indice.raiz)) pruebasBien++
            if (p.size > ceil(log2(n.toDouble())).toInt()) largoMaximoOk = false
            // El tamaño no lo fija la prueba sino el HMAC del índice, que firma (n, raíz) juntos (como el STH de CT): lo
            // que debe fallar es verificar contra la raíz de OTRO árbol.
            val otraRaiz = Merkle.raiz(hojas + Merkle.hoja(azar.nextBytes(16)))
            val falsos = mutableListOf(
                Merkle.verificar(Merkle.hoja(azar.nextBytes(16)), m, n, p, indice.raiz),
                Merkle.verificar(hojas[m], m, n + 1, p, otraRaiz),
            )
            if (n > 1) {
                falsos += Merkle.verificar(hojas[m], (m + 1) % n, n, p, indice.raiz)
                falsos += Merkle.verificar(hojas[m], m, n, p.toMutableList().also { it[azar.nextInt(it.size)] = azar.nextBytes(32) }, indice.raiz)
            }
            intentosFalsos += falsos.size
            rechazos += falsos.count { !it }
        }
    }
    comprobar("la raíz cambia si cambia una hoja y no depende del orden de entrada (n = 1…130)", siYsolo)
    comprobar("todas las pruebas de inclusión verifican ($pruebasTotal)", pruebasBien == pruebasTotal) { "$pruebasBien/$pruebasTotal" }
    comprobar("hoja, posición, tamaño o camino falsos se rechazan ($intentosFalsos)", rechazos == intentosFalsos) { "$rechazos/$intentosFalsos" }
    comprobar("prueba de inclusión de a lo más ⌈log₂ n⌉ hashes", largoMaximoOk)

    val cien = List(100_000) { Id(azar.nextBytes(16)) }
    val ms = medianaMs(3) { Indice(1, cien).raiz }
    println("    PC · raíz de un índice de 100 000 archivos desde cero: ${f(ms, 0)} ms (reconstruir entero basta; un árbol incremental no se justifica)")
}

/** Objetos cifrados, Padmé, recuperación con 2 de 3 y la prueba de punta a punta. */
internal fun probarFormato() {
    val azar = Random(2025)

    // Padmé: sobrecosto ≤ 12 % y cuántos tamaños distintos quedan (lo que filtra).
    var peor = 0.0
    for (i in 0 until 200_000) {
        val l = 4 + (azar.nextDouble() * azar.nextDouble() * 2e9).toLong()
        peor = maxOf(peor, (padme(l) - l).toDouble() / l)
    }
    val distintos = (1L shl 20 until (1L shl 21)).asSequence().map(::padme).distinct().count()
    val fotos = List(2000) { 1_500_000L + azar.nextLong(4_000_000) }
    val medioFoto = fotos.sumOf { (padme(it) - it).toDouble() / it } / fotos.size
    comprobar("Padmé: sobrecosto ≤ 12 % en 200 000 largos", peor <= 0.12) { f(100 * peor, 2) }
    comprobar("Padmé: entre 1 y 2 MiB quedan 33 tamaños (32 múltiplos de 2¹⁵ y el borde 2²¹: log₂ 33 ≈ 5 bits)", distintos == 33) { "$distintos" }
    println("    Padmé: peor ${f(100 * peor, 1)} % · fotos de 1,5–5,5 MB ${f(100 * medioFoto, 2)} % en promedio · 1–2 MiB → $distintos tamaños (de 1 048 576)")

    // Objetos sueltos: cualquier alteración es BovedaCorrupta, nunca un archivo distinto.
    val mk = azar.nextBytes(32)
    val llaves = Llaves(mk)
    val h = Hmac(llaves.id)
    val datos = azar.nextBytes(300_000)
    val id = Formato.idTrozo(h, datos, 0, datos.size)
    val objeto = Formato.sellarTrozo(llaves, id, datos, 0, datos.size, 777)
    comprobar("trozo con relleno: ida y vuelta", Formato.abrirTrozo(llaves, h, id, objeto, datos.size).copyOf(datos.size).contentEquals(datos))
    val datos2 = azar.nextBytes(300_000)
    val id2 = Formato.idTrozo(h, datos2, 0, datos2.size)
    val objeto2 = Formato.sellarTrozo(llaves, id2, datos2, 0, datos2.size)
    val volteado = objeto.copyOf().also { it[12345] = (it[12345].toInt() xor 4).toByte() }
    comprobar("trozo: bit volteado, truncado, objeto de otro Id, largo mayor y otra llave → BovedaCorrupta", listOf(
        corrupta { Formato.abrirTrozo(llaves, h, id, volteado, datos.size) },
        corrupta { Formato.abrirTrozo(llaves, h, id, objeto.copyOf(objeto.size - 1), datos.size) },
        corrupta { Formato.abrirTrozo(llaves, h, id, objeto2, datos.size) },
        corrupta { Formato.abrirTrozo(llaves, h, id, objeto, datos.size + 778) },
        corrupta { Formato.abrirTrozo(Llaves(azar.nextBytes(32)), h, id, objeto, datos.size) },
    ).all { it })
    val m = Manifiesto("foto.jpg", "image/jpeg", 300_000, 1, 2, Manifiesto.FAVORITO, Cripto.sha256(datos), listOf(Manifiesto.Trozo(id, 300_000)))
    val (idM, objM) = Formato.sellarManifiesto(llaves, h, m)
    val leido = Formato.abrirManifiesto(llaves, h, idM, objM)
    comprobar("manifiesto: ida y vuelta", leido.nombre == "foto.jpg" && leido.favorito && leido.trozos.single().id == id && leido.sha256.contentEquals(m.sha256))
    val (idM2, objM2) = Formato.sellarManifiesto(llaves, h, Manifiesto("otro", "x", 0, 0, 0, 0, ByteArray(32), emptyList()))
    comprobar("manifiesto: alterado o cambiado por el de otro Id → BovedaCorrupta", corrupta {
        Formato.abrirManifiesto(llaves, h, idM, objM.copyOf().also { it[40] = (it[40] + 1).toByte() })
    } && corrupta { Formato.abrirManifiesto(llaves, h, idM, objM2) } && idM != idM2)
    comprobar("manifiesto: bytes de más o trozos que no suman → BovedaCorrupta",
        corrupta { Manifiesto.desdeBytes(m.aBytes() + byteArrayOf(0)) } &&
            corrupta { Manifiesto.desdeBytes(Manifiesto("x", "y", 5, 0, 0, 0, ByteArray(32), listOf(Manifiesto.Trozo(id, 4))).aBytes()) })

    val indice = Indice(7, List(50) { Id(azar.nextBytes(16)) })
    val sellado = Formato.sellarIndice(llaves, indice)
    comprobar("índice: ida y vuelta con su raíz", Formato.abrirIndice(llaves, sellado).raiz.contentEquals(indice.raiz))
    val sinUno = Formato.sellarIndice(Llaves(azar.nextBytes(32)), Indice(7, indice.manifiestos.drop(1)))
    comprobar("índice: alterado, de otra llave o con un Id de menos → BovedaCorrupta", listOf(
        corrupta { Formato.abrirIndice(llaves, sellado.copyOf().also { it[20] = (it[20] + 1).toByte() }) },
        corrupta { Formato.abrirIndice(llaves, sinUno) },
        corrupta { Formato.abrirIndice(llaves, sellado.copyOfRange(0, 16 + 16 * 49) + sellado.copyOfRange(16 + 16 * 50, sellado.size)) },
    ).all { it })

    // ── Punta a punta en la PC: biblioteca sintética → respaldo → «perder» el teléfono → recuperar → SHA-256 idénticos.
    val video = azar.nextBytes(20 shl 20)
    val biblioteca = linkedMapOf(
        "vacío.txt" to ByteArray(0), "un-byte.bin" to byteArrayOf(42), "nota.txt" to "Clase de redes, martes".toByteArray(),
        "foto-1.jpg" to azar.nextBytes(3_200_000), "foto-2.jpg" to azar.nextBytes(2_700_000), "audio.m4a" to azar.nextBytes(900_000),
        "video.mp4" to video, "video-copia.mp4" to video.copyOf(), "video-editado.mp4" to byteArrayOf(9) + video,
        "foto-1 (WhatsApp).jpg" to azar.nextBytes(3_200_000),
    )
    biblioteca["foto-1-otra-vez.jpg"] = biblioteca.getValue("foto-1.jpg").copyOf()
    val frase = "chaufa con huevo frito y plátano".toByteArray()
    val kit = Recuperacion.activar(frase, nScrypt = 1 shl 12)
    val pc = AlmacenMemoria()
    val telefono = Respaldo(kit.mk, pc)
    val ids = LinkedHashMap<String, Id>()
    val (_, msRespaldo) = medirMs { for ((nombre, b) in biblioteca) ids[nombre] = telefono.respaldar(entrada(nombre, b)) }
    telefono.publicar(1, ids.values)
    val total = biblioteca.values.sumOf { it.size.toLong() }
    println("    respaldo: ${biblioteca.size} archivos, ${f(total / 1048576.0, 1)} MiB leídos → ${f(telefono.bytesSubidos / 1048576.0, 1)} MiB subidos " +
        "(${telefono.trozosNuevos} trozos nuevos, ${telefono.trozosRepetidos} repetidos) en ${f(msRespaldo, 0)} ms")
    comprobar("dedup: el video copiado y el editado casi no suben nada (< 52 % del total)", telefono.bytesSubidos < 0.52 * total) {
        "${telefono.bytesSubidos} de $total"
    }
    val antes = telefono.bytesSubidos
    val idsOtraVez = biblioteca.map { (n, b) -> telefono.respaldar(entrada(n, b)) }
    comprobar("respaldar de nuevo sin cambios: 0 bytes nuevos y los mismos manifiestos", telefono.bytesSubidos == antes && idsOtraVez == ids.values.toList())

    // Corte a mitad (caso real: cerrar la PC dejó 2 123 primeros trozos marcados «en la PC» sin estarlo). Lo
    // enviado sin confirmar no puede quedar presente: la sesión siguiente debe reenviarlo y todo debe restaurarse idéntico.
    val inestable = AlmacenQueSeCae(cae = 7)
    val cortado = Respaldo(kit.mk, inestable)
    var cortados = 0
    for ((n, b) in biblioteca) {
        runCatching { cortado.respaldar(entrada(n, b)); cortado.confirmar() }.onFailure { cortado.descartar(); cortados++ }
    }
    val tras = cortado.presentesBytes().let { bs -> List(bs.size / Id.LARGO) { Id(bs.copyOfRange(it * Id.LARGO, (it + 1) * Id.LARGO)) } }
    comprobar("corte a mitad: solo lo que el destino confirmó queda presente ($cortados archivos cortados, ${tras.size} presentes)",
        cortados > 0 && tras.isNotEmpty() && tras.all { it in inestable.objetos })
    val disco = inestable.sano()
    val reanudado = Respaldo(kit.mk, disco, tras)
    val idsReanudados = biblioteca.map { (n, b) -> n to reanudado.respaldar(entrada(n, b)).also { reanudado.confirmar() } }
    val enteros = idsReanudados.count { (n, idM) ->
        val salida = ByteArrayOutputStream()
        reanudado.restaurar(reanudado.manifiesto(idM), salida)
        Cripto.sha256(salida.toByteArray()).contentEquals(Cripto.sha256(biblioteca.getValue(n)))
    }
    comprobar("tras el corte, la sesión siguiente completa todo: ${biblioteca.size} SHA-256 idénticos", enteros == biblioteca.size) { "$enteros" }

    // Se pierde el teléfono: en uno nuevo, cada pareja de factores devuelve la misma MK.
    val conPapelYPc = Recuperacion.recuperar(kit.envolturaR, papel = kit.papel, parte2 = kit.parte2)
    val conFraseYPc = Recuperacion.recuperar(kit.envolturaR, parte2 = kit.parte2, frase = frase, parte3 = kit.parte3)
    val conFraseYPapel = Recuperacion.recuperar(kit.envolturaR, papel = kit.papel, frase = frase, parte3 = kit.parte3)
    comprobar("recuperar: papel+PC, frase+PC y frase+papel devuelven MK",
        listOf(conPapelYPc, conFraseYPc, conFraseYPapel).all { it.mk?.contentEquals(kit.mk) == true })
    val conErrores = kit.papel.toCharArray().also { it[3] = if (it[3] == 'X') 'Y' else 'X'; it[20] = if (it[20] == '7') '8' else '7' }
    val r2 = Recuperacion.recuperar(kit.envolturaR, papel = String(conErrores).lowercase(), parte2 = kit.parte2)
    comprobar("recuperar: papel en minúsculas con 2 errores → corrige y dice dónde", r2.mk?.contentEquals(kit.mk) == true && r2.papelCorregido.size == 2) {
        "${r2.falla} ${r2.papelCorregido}"
    }
    val otroKit = Recuperacion.activar("otra frase cualquiera".toByteArray(), nScrypt = 1 shl 12)
    comprobar("recuperar: frase equivocada, un solo factor o una parte ajena → falla con su motivo", listOf(
        Recuperacion.recuperar(kit.envolturaR, parte2 = kit.parte2, frase = "chaufa con huevo".toByteArray(), parte3 = kit.parte3).falla == Recuperacion.Falla.FRASE_INCORRECTA,
        Recuperacion.recuperar(kit.envolturaR, parte2 = kit.parte2).falla == Recuperacion.Falla.FALTAN_FACTORES,
        Recuperacion.recuperar(kit.envolturaR, papel = kit.papel, parte2 = otroKit.parte2).falla == Recuperacion.Falla.NO_CUADRAN,
    ).all { it })

    val nuevo = Respaldo(conPapelYPc.mk!!, pc)
    val indiceLeido = nuevo.leerIndice()
    var identicos = 0
    for ((nombre, b) in biblioteca) {
        val man = nuevo.manifiesto(ids.getValue(nombre))
        val salida = ByteArrayOutputStream()
        nuevo.restaurar(man, salida)
        if (Cripto.sha256(salida.toByteArray()).contentEquals(Cripto.sha256(b)) && man.nombre == nombre) identicos++
    }
    comprobar("restaurar en el teléfono nuevo: índice verificado y ${biblioteca.size} SHA-256 idénticos",
        identicos == biblioteca.size && indiceLeido.manifiestos.size == ids.values.toSet().size) { "$identicos/${biblioteca.size}" }

    // El almacén se altera: el archivo afectado falla con aviso; los demás siguen intactos.
    val victima = pc.objetos.keys.first { k -> biblioteca.keys.any { ids[it] == k }.not() && pc.objetos.getValue(k).size > 100_000 }
    pc.objetos[victima] = pc.objetos.getValue(victima).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
    var fallidos = 0
    var sanos = 0
    for ((nombre, idM) in ids) {
        val man = nuevo.manifiesto(idM)
        if (corrupta { nuevo.restaurar(man, ByteArrayOutputStream()) }) fallidos++ else sanos++
        if (man.trozos.any { it.id == victima }) Unit
    }
    val afectados = ids.values.count { idM -> nuevo.manifiesto(idM).trozos.any { it.id == victima } }
    comprobar("un byte cambiado en la PC: fallan solo los archivos que usan ese trozo ($afectados)", fallidos == afectados && sanos == ids.size - afectados) {
        "$fallidos fallidos, $afectados afectados"
    }
    pc.indice = Formato.sellarIndice(Llaves(azar.nextBytes(32)), Indice(2, ids.values))
    comprobar("un índice que no firmó el dueño → BovedaCorrupta", corrupta { nuevo.leerIndice() })
}

/** Un destino que se cae después de [cae] objetos (como la PC al cerrar «Cauce en tu PC»); [sano] es el mismo disco sin cortes. */
private class AlmacenQueSeCae(private val cae: Int) : Almacen {
    val objetos = LinkedHashMap<Id, ByteArray>()
    private var puestos = 0
    override fun poner(id: Id, datos: ByteArray) {
        if (++puestos > cae) throw java.io.IOException("Broken pipe")
        objetos.putIfAbsent(id, datos.copyOf())
    }
    override fun traer(id: Id) = objetos[id]?.copyOf()
    override fun ponerIndice(datos: ByteArray) = Unit
    override fun traerIndice(): ByteArray? = null
    fun sano() = AlmacenMemoria().also { it.objetos.putAll(objetos) }
}

private fun entrada(nombre: String, b: ByteArray) =
    Entrada(nombre, "application/octet-stream", b.size.toLong(), 0, 0, if (nombre.startsWith("foto-1")) Manifiesto.FAVORITO else 0) { ByteArrayInputStream(b) }

internal inline fun <T> medirMs(bloque: () -> T): Pair<T, Double> {
    val t0 = System.nanoTime()
    val r = bloque()
    return r to (System.nanoTime() - t0) / 1e6
}
