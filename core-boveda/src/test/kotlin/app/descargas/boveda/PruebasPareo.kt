package app.descargas.boveda

import kotlin.random.Random

/** El vector conocido del emparejamiento: el receptor de la PC exige estos mismos valores. */
private const val KAT_K = "f661ae360a0db0dbca7fef0a0dd9892d"
private const val KAT_NUMERO = "458136"

/**
 * X25519 contra los vectores del RFC 7748 (§5.2 y §6.1) y el emparejamiento por número: honesto, con alguien en medio,
 * con la llave cambiada después del compromiso y con públicas de orden bajo. El vector conocido lo repite la PC
 * (receptor_boveda.py --autoprueba): así se sabe que teléfono y PC derivan la misma K y el mismo número.
 */
internal fun probarPareo() {
    fun x(k: String, u: String) = X25519.multiplicar(hex(k), hex(u)).hex()
    comprobar("x25519 §5.2 (1)", x("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4",
        "e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c") == "c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552")
    comprobar("x25519 §5.2 (2)", x("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d",
        "e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493") == "95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957")
    // §5.2 iterado: k = u = 9 y en cada vuelta (k, u) ← (X25519(k, u), k).
    var k = X25519.BASE.copyOf()
    var u = X25519.BASE.copyOf()
    var tras1 = ""
    for (i in 1..1000) {
        val r = X25519.multiplicar(k, u)
        u = k
        k = r
        if (i == 1) tras1 = k.hex()
    }
    comprobar("x25519 §5.2 iterado ×1", tras1 == "422c8e7a6227d7bca1350b3e2bb7279f7897b87bb6854b783c60e80311ae3079") { tras1 }
    comprobar("x25519 §5.2 iterado ×1000", k.hex() == "684cf59ba83309552800ef566f2f4d3c1c3887c49360e3875f2eb94d99532c51") { k.hex() }
    val alicia = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
    val beto = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
    val pa = X25519.publica(alicia)
    val pb = X25519.publica(beto)
    comprobar("x25519 §6.1 pública A", pa.hex() == "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
    comprobar("x25519 §6.1 pública B", pb.hex() == "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
    val ab = X25519.multiplicar(alicia, pb).hex()
    comprobar("x25519 §6.1 compartido", ab == "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742" &&
        X25519.multiplicar(beto, pa).hex() == ab)

    class Lado(val privada: ByteArray = X25519.privada(), val n: ByteArray = Cripto.azar(Pareo.NONCE)) {
        val publica = X25519.publica(privada)
    }

    // Honesto, extremo a extremo: los mismos pasos que ServidorBoveda (teléfono) y receptor_boveda.py (PC).
    var honestos = 0
    repeat(20) {
        val pc = Lado()
        val tel = Lado()
        val dPc = Pareo.derivar(pc.privada, tel.publica, pc.publica, tel.publica, pc.n, tel.n)!!
        val dTel = Pareo.derivar(tel.privada, pc.publica, pc.publica, tel.publica, pc.n, tel.n)!!
        if (dPc.k.contentEquals(dTel.k) && dPc.numero == dTel.numero && dPc.numero.length == 6 &&
            Pareo.listo(dTel.k, "tel").contentEquals(Pareo.listo(dPc.k, "tel"))) honestos++
    }
    comprobar("pareo honesto: misma K y mismo número", honestos == 20) { "$honestos de 20" }

    // Alguien en medio (M): una conversación con el teléfono (M hace de PC) y otra con la PC (M hace de teléfono).
    var distintas = 0
    var iguales = 0
    repeat(30) {
        val pc = Lado()
        val tel = Lado()
        val m1 = Lado()
        val m2 = Lado()
        val dTel = Pareo.derivar(tel.privada, m1.publica, m1.publica, tel.publica, m1.n, tel.n)!!
        val dPc = Pareo.derivar(pc.privada, m2.publica, pc.publica, m2.publica, pc.n, m2.n)!!
        if (!dTel.k.contentEquals(dPc.k)) distintas++
        if (dTel.numero == dPc.numero) iguales++
    }
    comprobar("pareo con alguien en medio: las dos K difieren", distintas == 30) { "$distintas de 30" }
    comprobar("pareo con alguien en medio: los números no coinciden", iguales == 0) { "$iguales coincidencias" }

    // Cambiar la llave o el nonce después de comprometerse se nota: el compromiso ya no cuadra con lo revelado.
    val pc = Lado()
    val otra = Lado()
    val c = Pareo.compromiso(pc.publica, pc.n)
    comprobar("pareo: el compromiso atrapa la llave cambiada", Cripto.iguales(c, Pareo.compromiso(pc.publica, pc.n)) &&
        !Cripto.iguales(c, Pareo.compromiso(otra.publica, pc.n)) && !Cripto.iguales(c, Pareo.compromiso(pc.publica, otra.n)))

    // Públicas de orden bajo: u = 0, u = 1 y p + 1 sin reducir (≡ 1). El compartido sale cero y se rechaza.
    val cero = ByteArray(32)
    val uno = ByteArray(32).also { it[0] = 1 }
    val pMasUno = ByteArray(32) { 0xff.toByte() }.also { it[0] = 0xee.toByte(); it[31] = 0x7f }
    comprobar("pareo: rechaza públicas de orden bajo", listOf(cero, uno, pMasUno).all { Pareo.derivar(Lado().privada, it, it, it, pc.n, pc.n) == null })

    // El número: 6 cifras y parejo. 100 000 llaves al azar: cada primera cifra, cerca del 10 %.
    val primeras = IntArray(10)
    val azar = Random(7)
    repeat(100_000) { primeras[Pareo.numero(azar.nextBytes(16))[0] - '0']++ }
    val chi2 = primeras.sumOf { val d = it - 10_000.0; d * d / 10_000.0 }
    comprobar("pareo: número parejo (χ² con 9 g.l. < 27,9; p = 0,001)", chi2 < 27.9) { "χ² = ${f(chi2)} ${primeras.toList()}" }

    // Vector conocido: claves de §6.1 (Alicia = PC, Beto = teléfono), nPC = 00…0f, nTel = 10…1f.
    val nPc = ByteArray(16) { it.toByte() }
    val nTel = ByteArray(16) { (16 + it).toByte() }
    val kat = Pareo.derivar(alicia, pb, pa, pb, nPc, nTel)!!
    comprobar("pareo: vector conocido (el mismo de la PC)", kat.k.hex() == KAT_K && kat.numero == KAT_NUMERO) {
        "K = ${kat.k.hex()} · número = ${kat.numero} · compromiso = ${Pareo.compromiso(pa, nPc).hex()}"
    }

    println("   x25519: ${f(medianaMs(5) { X25519.publica(X25519.privada()) }, 2)} ms por multiplicación (mediana de 5, en la PC)")
}
