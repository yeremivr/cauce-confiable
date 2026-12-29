package app.descargas.boveda

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * El dispositivo de confianza visto desde el teléfono (la PC, u otro teléfono): guarda
 * objetos por Id y el último índice. No tiene ninguna llave: no puede leer, ni alterar sin que se note, ni inventar objetos.
 */
interface Almacen {
    /** Idempotente: guardar dos veces el mismo Id no cambia nada. */
    fun poner(id: Id, datos: ByteArray)
    fun traer(id: Id): ByteArray?
    fun ponerIndice(datos: ByteArray)
    fun traerIndice(): ByteArray?
}

/** Un archivo del teléfono para respaldar. [abrir] se llama una vez por respaldo; [tamano] debe ser el real. */
class Entrada(
    val nombre: String,
    val tipo: String,
    val tamano: Long,
    val creado: Long,
    val modificado: Long,
    val banderas: Int = 0,
    val abrir: () -> InputStream,
)

/**
 * Respaldo y restauración. Trocea con [TroceoSeguro], sube solo los trozos que el destino no tiene y al final el
 * manifiesto: el archivo está a salvo cuando su manifiesto llegó (es el «commit»). Al restaurar verifica TODO: GCM de cada
 * objeto, el Id de cada trozo, el SHA-256 del archivo completo y, en el índice, la raíz de Merkle con su HMAC.
 * No es seguro entre hilos (un troceador y un HMAC por instancia): una instancia por hilo.
 */
class Respaldo(mk: ByteArray, private val almacen: Almacen, presentes: Collection<Id> = emptyList()) {
    private val llaves = Llaves(mk)
    private val hmacId = Hmac(llaves.id)
    private val troceador = TroceoSeguro(llaves.troceo)
    /** Lo que el destino CONFIRMÓ que guardó. Solo esto viaja a presentes.bin. */
    private val presentes = HashSet(presentes)
    /**
     * Lo enviado que el destino aún no confirma (un almacén en ventana, como el Enlace con la PC, confirma después). Cuenta
     * para no reenviar dentro de la sesión, pero NO es presente: si la conexión se corta, [descartar] lo olvida. Antes se
     * marcaba presente al enviarlo; un corte real dejó 2 123 primeros trozos marcados «en la PC» sin que la
     * PC los tuviera, y el siguiente respaldo los habría saltado: archivos incompletos sin aviso.
     */
    private val pendientes = HashSet<Id>()

    private fun yaVa(id: Id) = id in presentes || !pendientes.add(id)

    var bytesLeidos = 0L
        private set
    var bytesSubidos = 0L
        private set
    var trozosNuevos = 0
        private set
    var trozosRepetidos = 0
        private set

    /** Respalda un archivo y devuelve el Id de su manifiesto. Si el archivo cambia de tamaño mientras se lee, falla. */
    fun respaldar(e: Entrada): Id {
        val sha = MessageDigest.getInstance("SHA-256")
        val trozos = ArrayList<Manifiesto.Trozo>()
        // Padmé del total, con tope de un trozo máximo: en un video de 1 GB pediría 32 MiB de relleno en un solo objeto.
        val relleno = minOf(padme(e.tamano) - e.tamano, troceador.maximo.toLong())
        var leidos = 0L
        e.abrir().use { entrada ->
            troceador.recorrer(entrada) { buf, desde, n ->
                sha.update(buf, desde, n)
                leidos += n
                val id = Formato.idTrozo(hmacId, buf, desde, n)
                if (!yaVa(id)) {
                    val objeto = Formato.sellarTrozo(llaves, id, buf, desde, n, if (leidos == e.tamano) relleno.toInt() else 0)
                    almacen.poner(id, objeto)
                    bytesSubidos += objeto.size
                    trozosNuevos++
                } else {
                    trozosRepetidos++
                }
                trozos += Manifiesto.Trozo(id, n)
            }
        }
        bytesLeidos += leidos
        if (leidos != e.tamano) throw IllegalStateException("${e.nombre} cambió mientras se leía ($leidos de ${e.tamano} B)")
        val m = Manifiesto(e.nombre, e.tipo, e.tamano, e.creado, e.modificado, e.banderas, sha.digest(), trozos)
        val (id, objeto) = Formato.sellarManifiesto(llaves, hmacId, m)
        if (!yaVa(id)) {
            almacen.poner(id, objeto)
            bytesSubidos += objeto.size
        }
        return id
    }

    /** El destino confirmó TODO lo enviado (con la PC: después de Enlace.sincronizar): lo pendiente pasa a presente. */
    fun confirmar() {
        presentes += pendientes
        pendientes.clear()
    }

    /** Se cortó: lo enviado sin confirmar puede no haber llegado. Se olvida, y la próxima sesión lo vuelve a enviar. */
    fun descartar() = pendientes.clear()

    /** Los Ids que el destino confirmó (16 B cada uno), para guardarlos y no reenviar en la próxima sesión. */
    fun presentesBytes(): ByteArray {
        val b = ByteArray(presentes.size * Id.LARGO)
        var o = 0
        for (id in presentes) {
            System.arraycopy(id.b, 0, b, o, Id.LARGO)
            o += Id.LARGO
        }
        return b
    }

    /** Publica el índice con estos manifiestos: lo que se podrá restaurar desde el destino. */
    fun publicar(generacion: Long, manifiestos: Collection<Id>): Indice {
        val indice = Indice(generacion, manifiestos)
        almacen.ponerIndice(Formato.sellarIndice(llaves, indice))
        return indice
    }

    fun leerIndice(): Indice =
        Formato.abrirIndice(llaves, almacen.traerIndice() ?: throw BovedaCorrupta("el destino no tiene índice"))

    fun manifiesto(id: Id): Manifiesto =
        Formato.abrirManifiesto(llaves, hmacId, id, almacen.traer(id) ?: throw BovedaCorrupta("falta el manifiesto $id"))

    /** Escribe el archivo en [salida] verificando cada trozo y, al final, su SHA-256 completo. */
    fun restaurar(m: Manifiesto, salida: OutputStream) {
        val sha = MessageDigest.getInstance("SHA-256")
        for (t in m.trozos) {
            val objeto = almacen.traer(t.id) ?: throw BovedaCorrupta("falta el trozo ${t.id} de ${m.nombre}")
            val claro = Formato.abrirTrozo(llaves, hmacId, t.id, objeto, t.largo)
            sha.update(claro, 0, t.largo)
            salida.write(claro, 0, t.largo)
        }
        if (!Cripto.iguales(sha.digest(), m.sha256)) throw BovedaCorrupta("${m.nombre} restaurado no coincide con su huella")
    }
}
