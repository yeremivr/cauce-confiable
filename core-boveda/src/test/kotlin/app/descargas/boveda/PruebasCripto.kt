package app.descargas.boveda

import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/** HMAC (RFC 4231), HKDF (RFC 5869), AES-256-GCM (McGrew–Viega 2004) y diferencial contra JCA. */
internal fun probarCripto() {
    val aa131 = ByteArray(131) { 0xaa.toByte() }
    val casos = listOf(
        "1" to Triple(ByteArray(20) { 0x0b }, "Hi There".toByteArray(),
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"),
        "2" to Triple("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray(),
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"),
        "3" to Triple(ByteArray(20) { 0xaa.toByte() }, ByteArray(50) { 0xdd.toByte() },
            "773ea91e36800e46854db8ebd09181a72959098b3ef8c122d9635514ced565fe"),
        "4" to Triple(ByteArray(25) { (it + 1).toByte() }, ByteArray(50) { 0xcd.toByte() },
            "82558a389a443c0ea4cc819899f2083a85f0faa3e578f8077a2e3ff46729665b"),
        "6" to Triple(aa131, "Test Using Larger Than Block-Size Key - Hash Key First".toByteArray(),
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54"),
        "7" to Triple(aa131, ("This is a test using a larger than block-size key and a larger than block-size data. " +
            "The key needs to be hashed before being used by the HMAC algorithm.").toByteArray(),
            "9b09ffa71b942fcb27635fbcd5b0e944bfdc63644f0713938a7f51535c3a35e2"),
    )
    for ((n, c) in casos) {
        val h = Cripto.hmac(c.first, c.second).hex()
        comprobar("HMAC RFC 4231 caso $n", h == c.third) { h }
    }
    val t5 = Cripto.hmac(ByteArray(20) { 0x0c }, "Test With Truncation".toByteArray()).copyOf(16).hex()
    comprobar("HMAC RFC 4231 caso 5 (truncado a 128 bits)", t5 == "a3b6167473100ee06e0c796c2955552b") { t5 }
    // Clave vacía: JCA no la deja; el valor lo dio el hmac de Python (segunda fuente) y debe ser igual a 64 ceros (RFC 2104).
    val vacia = Cripto.hmac(ByteArray(0), ByteArray(0)).hex()
    comprobar("HMAC clave vacía = Python", vacia == "b613679a0814d9ec772f95d778c35fc5ff1697c493715653c6c712144292c5ad") { vacia }
    val ceros = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(ByteArray(64), "HmacSHA256")) }.doFinal(ByteArray(0))
    comprobar("HMAC clave vacía = JCA con 64 ceros", ceros.hex() == vacia)

    val azar = Random(7)
    var iguales = 0
    repeat(500) {
        val k = azar.nextBytes(1 + azar.nextInt(150))
        val m = azar.nextBytes(azar.nextInt(301))
        val jca = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(m)
        val h = Hmac(k)
        if (jca.contentEquals(h.calcular(m)) && jca.contentEquals(h.calcular(m, 0, m.size))) iguales++
    }
    comprobar("HMAC = JCA en 500 claves y mensajes al azar (y por tramo)", iguales == 500) { "$iguales/500" }
    val largo = azar.nextBytes(5000)
    comprobar("HMAC de un tramo = HMAC del tramo copiado",
        Hmac(largo.copyOf(40)).calcular(largo, 1000, 3000).contentEquals(Cripto.hmac(largo.copyOf(40), largo.copyOfRange(1000, 4000))))

    data class Hk(val ikm: ByteArray, val sal: ByteArray, val info: ByteArray, val l: Int, val prk: String, val okm: String)
    val hk = listOf(
        Hk(ByteArray(22) { 0x0b }, hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42,
            "077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5",
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
        Hk(ByteArray(80) { it.toByte() }, ByteArray(80) { (0x60 + it).toByte() }, ByteArray(80) { (0xb0 + it).toByte() }, 82,
            "06a6b88c5853361a06104c9ceb35b45cef760014904671014a193f40c15fc244",
            "b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c59045a99cac7827271cb41c65e590e09" +
                "da3275600c2f09b8367793a9aca3db71cc30c58179ec3e87c14c01d5c1f3434f1d87"),
        Hk(ByteArray(22) { 0x0b }, ByteArray(0), ByteArray(0), 42,
            "19ef24a32c717b167f33a91d6f648bdf96596776afdb6377ac434c1c293ccb04",
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"),
    )
    hk.forEachIndexed { i, c ->
        val prk = Cripto.extraer(c.sal, c.ikm).hex()
        val okm = Cripto.hkdf(c.ikm, c.sal, c.info, c.l).hex()
        comprobar("HKDF RFC 5869 A.${i + 1} PRK", prk == c.prk) { prk }
        comprobar("HKDF RFC 5869 A.${i + 1} OKM", okm == c.okm) { okm }
    }

    // GCM: casos 13 y 14 de McGrew y Viega (llave, nonce y texto en cero; confirmados con `cryptography` de Python).
    val k0 = ByteArray(32)
    val n0 = ByteArray(12)
    comprobar("GCM caso 13 (texto vacío)", Cripto.sellar(k0, n0, ByteArray(0)).hex() == "530f8afbc74536b9a963b4f1c4cb738b")
    comprobar("GCM caso 14", Cripto.sellar(k0, n0, ByteArray(16)).hex() ==
        "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919")
    val k = azar.nextBytes(32)
    val n = azar.nextBytes(12)
    val ad = "asociado".toByteArray()
    val claro = azar.nextBytes(1000)
    val c = Cripto.sellar(k, n, claro, ad)
    comprobar("GCM ida y vuelta", Cripto.abrir(k, n, c, ad)?.contentEquals(claro) == true)
    comprobar("GCM determinista con la misma llave y nonce (lo que permite deduplicar)", Cripto.sellar(k, n, claro, ad).contentEquals(c))
    fun voltear(b: ByteArray, bit: Int) = b.copyOf().also { it[bit / 8] = (it[bit / 8].toInt() xor (1 shl (bit % 8))).toByte() }
    val intentos = listOf(
        Cripto.abrir(k, n, voltear(c, 0), ad), Cripto.abrir(k, n, voltear(c, 4000), ad),
        Cripto.abrir(k, n, voltear(c, c.size * 8 - 1), ad), Cripto.abrir(k, voltear(n, 5), c, ad),
        Cripto.abrir(voltear(k, 100), n, c, ad), Cripto.abrir(k, n, c, voltear(ad, 3)),
        Cripto.abrir(k, n, c.copyOf(c.size - 1), ad), Cripto.abrir(k, n, c, null),
    )
    comprobar("GCM rechaza: bit en cifrado/etiqueta, nonce, llave, asociado; truncado; sin asociado",
        intentos.all { it == null }) { intentos.map { it == null }.toString() }

    val grande = azar.nextBytes(4 shl 20)
    // El JIT activa las instrucciones AES/CLMUL solo al compilar el método: con 6 llamadas grandes no llega (medido: 73 MiB/s).
    val chico = azar.nextBytes(16 shl 10)
    repeat(3000) { Cripto.abrir(k, n, Cripto.sellar(k, n, chico)) }
    val msSha = medianaMs(5) { Cripto.sha256(grande) }
    val msHmac = medianaMs(5) { Hmac(k).calcular(grande, 0, grande.size) }
    val msGcm = medianaMs(5) { Cripto.sellar(k, n, grande) }
    val msAbrir = medianaMs(5) { Cripto.abrir(k, n, Cripto.sellar(k, n, grande)) }
    println("    PC · 4 MiB: SHA-256 ${f(4000 / msSha, 0)} MiB/s · HMAC ${f(4000 / msHmac, 0)} MiB/s · " +
        "GCM sellar ${f(4000 / msGcm, 0)} MiB/s · sellar+abrir ${f(4000 / msAbrir, 0)} MiB/s")
}

/** scrypt pieza por pieza contra el RFC 7914 (§8 a §12), un vector de Cauce de Python/OpenSSL y PBKDF2 contra JCA. */
internal fun probarScrypt(gigante: Boolean) {
    val sIn = hex("7e879a214f3ec9867ca940e641718f26baee555b8c61c1b50df846116dcd3b1d" +
        "ee24f319df9b3d8514121e4b5ac5aa3276021d2909c74829edebc68db8b8c25e")
    val sOut = "a41f859c6608cc993b81cacb020cef05044b2181a2fd337dfd7b1c6396682f29" +
        "b4393168e3c9e6bcfe6bc5b7a06d96bae424cc102c91745c24ad673dc7618f81"
    comprobar("Salsa20/8 RFC 7914 §8", Scrypt.salsa8(sIn).hex() == sOut) { Scrypt.salsa8(sIn).hex() }

    val bIn = hex("f7ce0b653d2d72a4108cf5abe912ffdd777616dbbb27a70e8204f3ae2d0f6fad" +
        "89f68f4811d1e87bcc3bd7400a9ffd29094f0184639574f39ae5a1315217bcd7" +
        "894991447213bb226c25b54da86370fbcd984380374666bb8ffcb5bf40c254b0" +
        "67d27c51ce4ad5fed829c90b505a571b7f4d1cad6a523cda770e67bceaaf7e89")
    val bOut = sOut + "20edc975323881a80540f64c162dcd3c21077cfe5f8d5fe2b1a4168f953678b7" +
        "7d3b3d803b60e4ab920996e59b4d53b65d2a225877d5edf5842cb9f14eefe425"
    comprobar("BlockMix RFC 7914 §9 (r=1)", Scrypt.blockMix(bIn, 1).hex() == bOut) { Scrypt.blockMix(bIn, 1).hex() }

    val rOut = "79ccc193629debca047f0b70604bf6b62ce3dd4a9626e355fafc6198e6ea2b46" +
        "d58413673b99b029d665c357601fb426a0b2f4bba200ee9f0a43d19b571a9c71" +
        "ef1142e65d5a266fddca832ce59faa7cac0b9cf1be2bffca300d01ee387619c4" +
        "ae12fd4438f203a0e4e1c47ec314861f4e9087cb33396a6873e8f9d2539a4b8e"
    comprobar("ROMix RFC 7914 §10 (r=1, N=16)", Scrypt.romix(bIn, 1, 16).hex() == rOut) { Scrypt.romix(bIn, 1, 16).hex() }

    val p1 = Scrypt.pbkdf2("passwd".toByteArray(), "salt".toByteArray(), 1, 64).hex()
    comprobar("PBKDF2-HMAC-SHA256 RFC 7914 §11 (c=1)", p1 == "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
        "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783") { p1 }
    val p2 = Scrypt.pbkdf2("Password".toByteArray(), "NaCl".toByteArray(), 80000, 64).hex()
    comprobar("PBKDF2-HMAC-SHA256 RFC 7914 §11 (c=80000)", p2 == "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56" +
        "a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d") { p2 }

    val v1 = Scrypt.derivar(ByteArray(0), ByteArray(0), 16, 1, 1, 64).hex()
    comprobar("scrypt RFC 7914 §12 (\"\", N=16, r=1, p=1)", v1 == "77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442" +
        "fcd0069ded0948f8326a753a0fc81f17e8d3e0fb2e0d3628cf35e20c38d18906") { v1 }
    val v2 = Scrypt.derivar("password".toByteArray(), "NaCl".toByteArray(), 1024, 8, 16, 64).hex()
    comprobar("scrypt RFC 7914 §12 (N=1024, r=8, p=16)", v2 == "fdbabe1c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b373162" +
        "2eaf30d92e22a3886ff109279d9830dac727afb94a83ee6d8360cbdfa2cc0640") { v2 }
    val v3 = Scrypt.derivar("pleaseletmein".toByteArray(), "SodiumChloride".toByteArray(), 16384, 8, 1, 64).hex()
    comprobar("scrypt RFC 7914 §12 (N=16384, r=8, p=1)", v3 == "7023bdcb3afd7348461c06cd81fd38ebfda8fbba904f8e3ea9b543f6545da1f2" +
        "d5432955613f0fcf62d49705242a9af9e61e85dc0d651e40dfcf017b45575887") { v3 }
    if (gigante) {
        val v4 = Scrypt.derivar("pleaseletmein".toByteArray(), "SodiumChloride".toByteArray(), 1 shl 20, 8, 1, 64).hex()
        comprobar("scrypt RFC 7914 §12 (N=2^20, 1 GiB)", v4 == "2101cb9b6a511aaeaddbbe09cf70f881ec568d574a2ffd4dabe5ee9820adaa47" +
            "8e56fd8f4ba5d09ffa1c6d927c40f4c337304049e8a952fbcbf45c6fa77a41a4") { v4 }
    }
    // Los parámetros de Cauce no tienen vector en el RFC: segunda fuente = hashlib.scrypt de Python (OpenSSL).
    val vc = Scrypt.derivar("cauce".toByteArray(), "boveda-v1".toByteArray()).hex()
    comprobar("scrypt de Cauce (N=2^15, r=8, p=1) = Python/OpenSSL",
        vc == "93fe41c29e27afa6ac87a5e3d8212052fb02af3a98629c5eb9716440facd0a8d") { vc }

    val fabrica = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
    val azar = Random(11)
    var iguales = 0
    repeat(60) {
        val frase = String(CharArray(1 + azar.nextInt(20)) { '!' + azar.nextInt(94) })
        val sal = azar.nextBytes(1 + azar.nextInt(32))
        val c = 1 + azar.nextInt(40)
        val l = 1 + azar.nextInt(80)
        val jca = fabrica.generateSecret(PBEKeySpec(frase.toCharArray(), sal, c, l * 8)).encoded
        if (jca.contentEquals(Scrypt.pbkdf2(frase.toByteArray(), sal, c, l))) iguales++
    }
    comprobar("PBKDF2 = JCA en 60 casos al azar", iguales == 60) { "$iguales/60" }

    // Costo en esta PC (en el teléfono se mide desde la app). Referencia: PBKDF2 de 5 000 vueltas, lo que usa la copia de un fabricante.
    val frase = "una frase de prueba".toByteArray()
    val sal = ByteArray(16) { it.toByte() }
    val costos = listOf(14, 15, 16).map { e -> e to medianaMs(3) { Scrypt.derivar(frase, sal, 1 shl e, 8, 1, 32) } }
    val msReferencia = medianaMs(5) { fabrica.generateSecret(PBEKeySpec("una frase de prueba".toCharArray(), sal, 5000, 256)).encoded }
    println("    PC · scrypt r=8 p=1: " + costos.joinToString(" · ") { (e, ms) -> "N=2^$e ${f(ms, 0)} ms (${(128 * 8) shl e shr 20} MiB)" })
    println("    PC · PBKDF2-SHA256 de 5 000 vueltas (referencia): ${f(msReferencia, 1)} ms → scrypt de Cauce cuesta " +
        "${f(costos[1].second / msReferencia, 0)}× más tiempo y 32 MiB por intento")
    comprobar("scrypt escala lineal en N (2^16 ≈ 2·2^15 ± 35 %)", costos[2].second / costos[1].second in 1.3..2.7) {
        f(costos[2].second / costos[1].second, 2)
    }
}
