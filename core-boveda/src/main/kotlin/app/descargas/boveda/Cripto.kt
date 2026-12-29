package app.descargas.boveda

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Primitivas de la Bóveda, sobre JCA y sin Android: SHA-256, HMAC-SHA256 propio,
 * HKDF-SHA256 (RFC 5869) y AES-256-GCM. El HMAC es propio porque JCA rechaza la clave vacía, y los vectores de scrypt
 * (RFC 7914 §12, frase "") y de HKDF (RFC 5869 A.3, sal vacía) la usan.
 */
object Cripto {
    const val HASH = 32
    const val NONCE = 12
    const val ETIQUETA = 16

    private val fuente = SecureRandom()

    fun azar(n: Int): ByteArray = ByteArray(n).also(fuente::nextBytes)

    fun sha256(vararg partes: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        for (p in partes) md.update(p)
        return md.digest()
    }

    fun hmac(clave: ByteArray, vararg partes: ByteArray): ByteArray = Hmac(clave).calcular(*partes)

    /** Comparación en tiempo constante: no corta en el primer byte distinto (no revela cuántos bytes acertó un atacante). */
    fun iguales(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** HKDF-Extract: PRK = HMAC(sal, ikm). La sal vacía equivale a 32 ceros: las dos se rellenan con ceros hasta 64 B. */
    fun extraer(sal: ByteArray, ikm: ByteArray): ByteArray = Hmac(sal).calcular(ikm)

    /** HKDF-Expand: T(i) = HMAC(PRK, T(i−1) ‖ info ‖ i), concatenadas hasta [largo] bytes (como mucho 255·32). */
    fun expandir(prk: ByteArray, info: ByteArray, largo: Int): ByteArray {
        require(largo in 0..255 * HASH) { "HKDF no da más de ${255 * HASH} bytes" }
        val h = Hmac(prk)
        val okm = ByteArray(largo)
        var t = ByteArray(0)
        var p = 0
        var i = 1
        while (p < largo) {
            t = h.calcular(t, info, byteArrayOf(i++.toByte()))
            val n = minOf(HASH, largo - p)
            System.arraycopy(t, 0, okm, p, n)
            p += n
        }
        return okm
    }

    fun hkdf(ikm: ByteArray, sal: ByteArray, info: ByteArray, largo: Int = HASH): ByteArray = expandir(extraer(sal, ikm), info, largo)

    /**
     * AES-256-GCM con etiqueta de 128 bits: devuelve cifrado ‖ etiqueta. Un Cipher nuevo por llamada: JCA prohíbe repetir
     * llave+nonce en la misma instancia, y la Bóveda repite a propósito (un trozo idéntico se cifra idéntico).
     */
    fun sellar(clave: ByteArray, nonce: ByteArray, claro: ByteArray, asociado: ByteArray? = null,
               desde: Int = 0, largo: Int = claro.size): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(ETIQUETA * 8, nonce))
        if (asociado != null) c.updateAAD(asociado)
        return c.doFinal(claro, desde, largo)
    }

    /** Abre lo que [sellar] produjo; `null` si la etiqueta no cuadra (un bit distinto en cifrado, nonce, llave o dato asociado). */
    fun abrir(clave: ByteArray, nonce: ByteArray, cifrado: ByteArray, asociado: ByteArray? = null,
              desde: Int = 0, largo: Int = cifrado.size): ByteArray? {
        if (largo < ETIQUETA) return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(ETIQUETA * 8, nonce))
        if (asociado != null) c.updateAAD(asociado)
        return try {
            c.doFinal(cifrado, desde, largo)
        } catch (e: AEADBadTagException) {
            null
        }
    }
}

/**
 * HMAC-SHA256 (RFC 2104) con la clave preparada una vez: K' = la clave rellena con ceros hasta 64 B, o SHA-256(clave) si
 * pasa de 64 B; luego H((K' ⊕ opad) ‖ H((K' ⊕ ipad) ‖ m)). Admite clave vacía. No es seguro entre hilos (un MessageDigest).
 */
class Hmac(clave: ByteArray) {
    private val md = MessageDigest.getInstance("SHA-256")
    private val ipad: ByteArray
    private val opad: ByteArray

    init {
        val k = if (clave.size > BLOQUE) Cripto.sha256(clave) else clave
        ipad = ByteArray(BLOQUE) { i -> ((if (i < k.size) k[i].toInt() else 0) xor 0x36).toByte() }
        opad = ByteArray(BLOQUE) { i -> ((if (i < k.size) k[i].toInt() else 0) xor 0x5c).toByte() }
    }

    fun calcular(vararg partes: ByteArray): ByteArray {
        md.update(ipad)
        for (p in partes) md.update(p)
        return cerrar()
    }

    /** HMAC de un tramo de un arreglo grande (un trozo de 1 MiB) sin copiarlo. */
    fun calcular(datos: ByteArray, desde: Int, largo: Int): ByteArray {
        md.update(ipad)
        md.update(datos, desde, largo)
        return cerrar()
    }

    /** HMAC(prefijo ‖ tramo): el prefijo separa dominios (IDs de trozo y de manifiesto no pueden coincidir). */
    fun calcular(prefijo: ByteArray, datos: ByteArray, desde: Int, largo: Int): ByteArray {
        md.update(ipad)
        md.update(prefijo)
        md.update(datos, desde, largo)
        return cerrar()
    }

    private fun cerrar(): ByteArray {
        val interno = md.digest()
        md.update(opad)
        md.update(interno)
        return md.digest()
    }

    private companion object {
        const val BLOQUE = 64
    }
}
