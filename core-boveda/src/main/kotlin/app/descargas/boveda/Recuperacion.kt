package app.descargas.boveda

/**
 * La llave maestra y su recuperación. MK (32 B al azar) vive envuelta dos
 * veces: D con el Android Keystore (en app/, para el uso diario; sellar = borrarla) y R con una llave derivada del secreto
 * de recuperación RS (16 B). RS se reparte con Shamir 2-de-3: parte 1 = código en papel; parte 2 = el dispositivo de
 * confianza; parte 3 = cifrada con la frase del dueño vía scrypt (32 MiB por intento), en el teléfono y con copia en la
 * confianza. Dos factores cualesquiera devuelven MK; uno solo no revela nada (secreto perfecto de Shamir).
 *
 * Quién guarda qué: teléfono → envoltura R + parte 3 cifrada; confianza → envoltura R + parte 2 + copia de la parte 3
 * cifrada; papel → parte 1. El ladrón con el teléfono (aunque sepa el PIN) tiene solo la parte 3 CIFRADA: le falta la frase
 * y otro factor. Quien se lleve la PC tiene la parte 2 y puede atacar la frase sin conexión, a 32 MiB por intento: por eso
 * la frase debe ser larga (lo exige la interfaz).
 */
object Recuperacion {
    private val ASOCIADO_R = "cauce-envoltura-R".toByteArray()
    private val ASOCIADO_3 = "cauce-parte-3".toByteArray()
    private const val VERSION_PARTE3 = 1

    /** Lo que nace al activar la Bóveda. [mk] se envuelve con el Keystore en app/ y luego se borra de aquí. */
    class Kit(val mk: ByteArray, val envolturaR: ByteArray, val papel: String, val parte2: ByteArray, val parte3: ByteArray)

    fun activar(frase: ByteArray, azar: (Int) -> ByteArray = Cripto::azar, nScrypt: Int = Scrypt.N): Kit {
        val mk = azar(32)
        val rs = azar(16)
        val nonce = azar(Cripto.NONCE)
        val envolturaR = nonce + Cripto.sellar(llaveR(rs), nonce, mk, ASOCIADO_R)
        val partes = Shamir.partir(rs, 3, 2, azar)
        val parte3 = cifrarParte3(frase, partes[2].y, azar, nScrypt)
        rs.fill(0)
        return Kit(mk, envolturaR, CodigoPapel.escribir(partes[0].y), partes[1].y, parte3)
    }

    /** Qué factor quedó mal, para decírselo a la persona sin adivinar. */
    enum class Falla { FALTAN_FACTORES, PAPEL_ILEGIBLE, FRASE_INCORRECTA, NO_CUADRAN }

    class Resultado(val mk: ByteArray?, val falla: Falla?, val papelCorregido: List<Int> = emptyList())

    /**
     * MK desde dos factores cualesquiera. Prueba cada pareja disponible y acepta la que abre la envoltura R (GCM: con una
     * parte equivocada falla siempre, nunca da un «casi»). El código en papel se corrige solo si tiene 1 o 2 errores.
     */
    fun recuperar(envolturaR: ByteArray, papel: String? = null, parte2: ByteArray? = null,
                  frase: ByteArray? = null, parte3: ByteArray? = null): Resultado {
        val partes = ArrayList<Shamir.Parte>()
        var corregido = emptyList<Int>()
        if (papel != null) {
            val l = CodigoPapel.leer(papel) ?: return Resultado(null, Falla.PAPEL_ILEGIBLE)
            corregido = l.corregidas
            partes += Shamir.Parte(1, l.datos)
        }
        if (parte2 != null) partes += Shamir.Parte(2, parte2)
        if (frase != null && parte3 != null) {
            val y3 = descifrarParte3(frase, parte3) ?: return Resultado(null, Falla.FRASE_INCORRECTA)
            partes += Shamir.Parte(3, y3)
        }
        if (partes.size < 2) return Resultado(null, Falla.FALTAN_FACTORES)
        for (i in partes.indices) for (j in i + 1 until partes.size) {
            val rs = Shamir.combinar(listOf(partes[i], partes[j]))
            val mk = abrirEnvolturaR(envolturaR, rs)
            rs.fill(0)
            if (mk != null) return Resultado(mk, null, corregido)
        }
        return Resultado(null, Falla.NO_CUADRAN)
    }

    private fun llaveR(rs: ByteArray) = Cripto.hkdf(rs, Llaves.SAL, "recuperacion".toByteArray())

    private fun abrirEnvolturaR(envolturaR: ByteArray, rs: ByteArray): ByteArray? {
        if (envolturaR.size != Cripto.NONCE + 32 + Cripto.ETIQUETA) return null
        return Cripto.abrir(llaveR(rs), envolturaR.copyOf(Cripto.NONCE), envolturaR, ASOCIADO_R, Cripto.NONCE, envolturaR.size - Cripto.NONCE)
    }

    /** Parte 3: versión ‖ log₂N ‖ sal (16) ‖ nonce (12) ‖ GCM(scrypt(frase, sal, N, 8, 1), y₃). N viaja dentro: se puede subir luego. */
    fun cifrarParte3(frase: ByteArray, y3: ByteArray, azar: (Int) -> ByteArray = Cripto::azar, nScrypt: Int = Scrypt.N): ByteArray {
        val sal = azar(16)
        val nonce = azar(Cripto.NONCE)
        val llave = Scrypt.derivar(frase, sal, nScrypt)
        val cabecera = byteArrayOf(VERSION_PARTE3.toByte(), Integer.numberOfTrailingZeros(nScrypt).toByte())
        return cabecera + sal + nonce + Cripto.sellar(llave, nonce, y3, ASOCIADO_3 + cabecera).also { llave.fill(0) }
    }

    fun descifrarParte3(frase: ByteArray, parte3: ByteArray): ByteArray? {
        if (parte3.size < 2 + 16 + Cripto.NONCE + Cripto.ETIQUETA || parte3[0].toInt() != VERSION_PARTE3) return null
        val logN = parte3[1].toInt()
        if (logN !in 10..22) return null
        val sal = parte3.copyOfRange(2, 18)
        val nonce = parte3.copyOfRange(18, 18 + Cripto.NONCE)
        val llave = Scrypt.derivar(frase, sal, 1 shl logN)
        return Cripto.abrir(llave, nonce, parte3, ASOCIADO_3 + parte3.copyOf(2), 18 + Cripto.NONCE, parte3.size - 18 - Cripto.NONCE)
            .also { llave.fill(0) }
    }
}
