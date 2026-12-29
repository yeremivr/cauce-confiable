package app.descargas.boveda

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

/** Error de integridad: un objeto alterado, truncado, reordenado o ajeno. Nunca se «arregla»: se avisa. */
class BovedaCorrupta(mensaje: String) : Exception(mensaje)

/** Identificador de 16 bytes de un objeto (trozo o manifiesto): un HMAC truncado; sin la llave, a la PC le parece azar. */
class Id(val b: ByteArray) : Comparable<Id> {
    init {
        require(b.size == LARGO) { "un Id tiene $LARGO bytes" }
    }

    override fun equals(other: Any?) = other is Id && b.contentEquals(other.b)
    override fun hashCode() = b.contentHashCode()
    override fun compareTo(other: Id): Int {
        for (i in 0 until LARGO) {
            val c = (b[i].toInt() and 0xff) - (other.b[i].toInt() and 0xff)
            if (c != 0) return c
        }
        return 0
    }

    override fun toString() = b.joinToString("") { "%02x".format(it) }

    companion object {
        const val LARGO = 16
        fun de(texto: String) = Id(ByteArray(LARGO) { texto.substring(2 * it, 2 * it + 2).toInt(16).toByte() })
    }
}

/** Subclaves de la llave maestra MK: HKDF-SHA256 con un `info` por uso, para que ninguna sirva en otro papel. */
class Llaves(mk: ByteArray) {
    init {
        require(mk.size == 32) { "la llave maestra tiene 32 bytes" }
    }

    val id = derivar(mk, "id")
    val trozo = derivar(mk, "trozo")
    val manifiesto = derivar(mk, "manifiesto")
    val merkle = derivar(mk, "merkle")
    val troceo = derivar(mk, "troceo")

    companion object {
        val SAL = "cauce-boveda-v1".toByteArray()
        private fun derivar(mk: ByteArray, uso: String) = Cripto.hkdf(mk, SAL, uso.toByteArray())
    }
}

/**
 * Padmé (Nikitin et al., PETS 2019): redondea un largo L hacia arriba dejando libres solo los ⌊log₂⌊log₂ L⌋⌋+1 bits altos.
 * Filtra O(log log L) bits del tamaño con ≤ 12 % de sobrecosto (1–3 % en fotos y videos). El troceado seguro deja ver el
 * largo total del archivo (suma de sus trozos); Truong et al. (§5) recomiendan rellenar para ocultarlo, y Padmé lo hace sin
 * azar (un relleno al azar se cancela observando varias veces, como pasó con el de Borg).
 */
fun padme(largo: Long): Long {
    if (largo < 4) return largo
    val e = 63 - java.lang.Long.numberOfLeadingZeros(largo)
    val s = 32 - Integer.numberOfLeadingZeros(e)
    val mascara = (1L shl (e - s)) - 1
    return (largo + mascara) and mascara.inv()
}

/** La ficha cifrada de UN archivo: sus datos y la lista ordenada de trozos. Llegar al destino es el «commit» del archivo. */
class Manifiesto(
    val nombre: String,
    val tipo: String,
    val tamano: Long,
    val creado: Long,
    val modificado: Long,
    val banderas: Int,
    val sha256: ByteArray,
    val trozos: List<Trozo>,
) {
    class Trozo(val id: Id, val largo: Int)

    val favorito get() = banderas and FAVORITO != 0
    val grabacion get() = banderas and GRABACION != 0

    fun aBytes(): ByteArray {
        val b = ByteArrayOutputStream(96 + 3 * nombre.length + 20 * trozos.size)
        DataOutputStream(b).run {
            writeByte(VERSION)
            escribirTexto(nombre)
            escribirTexto(tipo)
            writeLong(tamano)
            writeLong(creado)
            writeLong(modificado)
            writeByte(banderas)
            write(sha256)
            writeInt(trozos.size)
            for (t in trozos) {
                write(t.id.b)
                writeInt(t.largo)
            }
        }
        return b.toByteArray()
    }

    companion object {
        const val VERSION = 1
        const val FAVORITO = 1
        const val GRABACION = 2

        /** Lectura estricta: cualquier byte de más, de menos o incoherente es [BovedaCorrupta]. */
        fun desdeBytes(b: ByteArray): Manifiesto = try {
            val e = DataInputStream(ByteArrayInputStream(b))
            if (e.readUnsignedByte() != VERSION) throw BovedaCorrupta("versión de manifiesto desconocida")
            val nombre = e.leerTexto()
            val tipo = e.leerTexto()
            val tamano = e.readLong()
            val creado = e.readLong()
            val modificado = e.readLong()
            val banderas = e.readUnsignedByte()
            val sha = ByteArray(32).also { e.readFully(it) }
            val n = e.readInt()
            if (n < 0 || n.toLong() * 20 > b.size) throw BovedaCorrupta("cantidad de trozos imposible")
            val trozos = List(n) { Trozo(Id(ByteArray(Id.LARGO).also { e.readFully(it) }), e.readInt()) }
            if (e.available() != 0) throw BovedaCorrupta("bytes de más al final del manifiesto")
            if (trozos.any { it.largo <= 0 } || trozos.sumOf { it.largo.toLong() } != tamano) {
                throw BovedaCorrupta("los trozos no suman el tamaño del archivo")
            }
            Manifiesto(nombre, tipo, tamano, creado, modificado, banderas, sha, trozos)
        } catch (x: EOFException) {
            throw BovedaCorrupta("manifiesto truncado")
        }
    }
}

/**
 * Qué manifiestos forman la copia (ordenados por Id, así dos listas con el mismo conjunto dan la misma raíz) y su
 * generación, que crece con cada publicación. La raíz de Merkle compromete el conjunto exacto: ni uno más ni uno menos.
 */
class Indice(val generacion: Long, manifiestos: Collection<Id>) {
    val manifiestos: List<Id> = manifiestos.toSortedSet().toList()
    private val hojas by lazy { this.manifiestos.map { Merkle.hoja(it.b) } }
    val raiz: ByteArray by lazy { Merkle.raiz(hojas) }

    /** Prueba de inclusión de un manifiesto (⌈log₂ n⌉ hashes); null si no está. */
    fun prueba(id: Id): List<ByteArray>? {
        val i = manifiestos.binarySearch(id)
        return if (i < 0) null else Merkle.prueba(hojas, i)
    }

    fun posicion(id: Id): Int = manifiestos.binarySearch(id)
}

/** Los tres tipos de objeto que viajan al dispositivo de confianza: trozo, manifiesto e índice. */
object Formato {
    private val PREFIJO_TROZO = byteArrayOf(1)
    private val PREFIJO_MANIFIESTO = byteArrayOf(2)
    private val ASOCIADO_INDICE = "cauce-indice-v1".toByteArray()
    private val MAGIA_INDICE = "CBI1".toByteArray()

    fun idTrozo(hmacId: Hmac, datos: ByteArray, desde: Int, largo: Int) =
        Id(hmacId.calcular(PREFIJO_TROZO, datos, desde, largo).copyOf(Id.LARGO))

    /**
     * Objeto de un trozo: AES-256-GCM con llave = HKDF-Expand(K_trozo, "trozo" ‖ Id), dato asociado = Id y nonce = el largo
     * cifrado. Una llave cifra un único texto claro por largo (el mismo trozo con el mismo relleno): nunca se repite
     * (llave, nonce) con textos distintos, que es lo que GCM prohíbe. Trozos iguales dan objetos iguales: la PC deduplica
     * sin entender nada. [relleno] ceros al final, solo en el último trozo de un archivo (Padmé del total).
     */
    fun sellarTrozo(llaves: Llaves, id: Id, datos: ByteArray, desde: Int, largo: Int, relleno: Int = 0): ByteArray {
        val total = largo + relleno
        if (relleno == 0) return Cripto.sellar(llaveTrozo(llaves, id), nonceTrozo(total), datos, id.b, desde, largo)
        val claro = ByteArray(total)
        System.arraycopy(datos, desde, claro, 0, largo)
        return Cripto.sellar(llaveTrozo(llaves, id), nonceTrozo(total), claro, id.b)
    }

    /** Abre y verifica un trozo: etiqueta GCM, relleno en cero y que su contenido dé su propio Id (como un SIV). */
    fun abrirTrozo(llaves: Llaves, hmacId: Hmac, id: Id, objeto: ByteArray, largo: Int): ByteArray {
        val total = objeto.size - Cripto.ETIQUETA
        if (total < largo) throw BovedaCorrupta("el trozo $id es más corto que su largo")
        val claro = Cripto.abrir(llaveTrozo(llaves, id), nonceTrozo(total), objeto, id.b)
            ?: throw BovedaCorrupta("el trozo $id está alterado o es ajeno")
        for (i in largo until total) if (claro[i].toInt() != 0) throw BovedaCorrupta("relleno distinto de cero en $id")
        if (!Cripto.iguales(idTrozo(hmacId, claro, 0, largo).b, id.b)) throw BovedaCorrupta("el contenido de $id no es el de su Id")
        return claro
    }

    /** Manifiesto: Id = HMAC(K_id, 2 ‖ claro); objeto = nonce al azar ‖ GCM(K_manifiesto, claro, asociado = Id). */
    fun sellarManifiesto(llaves: Llaves, hmacId: Hmac, m: Manifiesto): Pair<Id, ByteArray> {
        val claro = m.aBytes()
        val id = Id(hmacId.calcular(PREFIJO_MANIFIESTO, claro, 0, claro.size).copyOf(Id.LARGO))
        val nonce = Cripto.azar(Cripto.NONCE)
        return id to (nonce + Cripto.sellar(llaves.manifiesto, nonce, claro, id.b))
    }

    fun abrirManifiesto(llaves: Llaves, hmacId: Hmac, id: Id, objeto: ByteArray): Manifiesto {
        if (objeto.size < Cripto.NONCE + Cripto.ETIQUETA) throw BovedaCorrupta("el manifiesto $id está truncado")
        val claro = Cripto.abrir(llaves.manifiesto, objeto.copyOf(Cripto.NONCE), objeto, id.b, Cripto.NONCE, objeto.size - Cripto.NONCE)
            ?: throw BovedaCorrupta("el manifiesto $id está alterado o es ajeno")
        if (!Cripto.iguales(hmacId.calcular(PREFIJO_MANIFIESTO, claro, 0, claro.size).copyOf(Id.LARGO), id.b)) {
            throw BovedaCorrupta("el manifiesto $id no corresponde a su Id")
        }
        return Manifiesto.desdeBytes(claro)
    }

    /** Índice: "CBI1" ‖ generación ‖ n ‖ n Ids ‖ raíz ‖ HMAC(K_merkle, asociado ‖ todo lo anterior). La PC no lo puede falsificar. */
    fun sellarIndice(llaves: Llaves, indice: Indice): ByteArray {
        val b = ByteArrayOutputStream(64 + Id.LARGO * indice.manifiestos.size)
        DataOutputStream(b).run {
            write(MAGIA_INDICE)
            writeLong(indice.generacion)
            writeInt(indice.manifiestos.size)
            indice.manifiestos.forEach { write(it.b) }
            write(indice.raiz)
        }
        val cuerpo = b.toByteArray()
        return cuerpo + Cripto.hmac(llaves.merkle, ASOCIADO_INDICE, cuerpo)
    }

    fun abrirIndice(llaves: Llaves, objeto: ByteArray): Indice {
        if (objeto.size < 4 + 8 + 4 + 32 + 32) throw BovedaCorrupta("índice truncado")
        val cuerpo = objeto.copyOf(objeto.size - 32)
        if (!Cripto.iguales(Cripto.hmac(llaves.merkle, ASOCIADO_INDICE, cuerpo), objeto.copyOfRange(objeto.size - 32, objeto.size))) {
            throw BovedaCorrupta("índice alterado o ajeno")
        }
        val e = DataInputStream(ByteArrayInputStream(cuerpo))
        if (!ByteArray(4).also { e.readFully(it) }.contentEquals(MAGIA_INDICE)) throw BovedaCorrupta("no es un índice de Cauce")
        val generacion = e.readLong()
        val n = e.readInt()
        if (n < 0 || cuerpo.size != 4 + 8 + 4 + Id.LARGO * n + 32) throw BovedaCorrupta("índice de largo incoherente")
        val ids = List(n) { Id(ByteArray(Id.LARGO).also { e.readFully(it) }) }
        if ((1 until n).any { ids[it - 1] >= ids[it] }) throw BovedaCorrupta("índice desordenado o con repetidos")
        val indice = Indice(generacion, ids)
        if (!Cripto.iguales(indice.raiz, ByteArray(32).also { e.readFully(it) })) throw BovedaCorrupta("la raíz de Merkle no cuadra")
        return indice
    }

    private fun llaveTrozo(llaves: Llaves, id: Id) = Cripto.expandir(llaves.trozo, "trozo".toByteArray() + id.b, 32)

    private fun nonceTrozo(total: Int) = ByteArray(Cripto.NONCE).also { for (i in 0 until 4) it[11 - i] = (total ushr (8 * i)).toByte() }
}

private fun DataOutputStream.escribirTexto(s: String) {
    val b = s.toByteArray(Charsets.UTF_8)
    writeInt(b.size)
    write(b)
}

private fun DataInputStream.leerTexto(): String {
    val n = readInt()
    if (n < 0 || n > 1 shl 16) throw BovedaCorrupta("texto de largo imposible")
    return String(ByteArray(n).also { readFully(it) }, Charsets.UTF_8)
}
