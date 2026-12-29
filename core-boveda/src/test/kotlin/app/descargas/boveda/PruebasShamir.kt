package app.descargas.boveda

import java.math.BigInteger
import kotlin.random.Random

/** Valor crítico de χ² con 255 grados de libertad al 0,1 % (Wilson–Hilferty): sobre esto, «no es uniforme». */
private const val CHI2_255_999 = 330.5

/** GF(2⁸) contra tablas log/exp; Shamir 2-de-3 (reconstrucción, secreto perfecto exacto y medido, parte alterada → GCM falla). */
internal fun probarShamir() {
    // Oráculo independiente: tablas log/exp con el generador 3, construidas con xtime y ramas (lo que Gf256 evita).
    val exp = IntArray(255)
    val log = IntArray(256) { -1 }
    var v = 1
    for (i in 0 until 255) {
        exp[i] = v
        log[v] = i
        val x2 = (v shl 1) xor (if (v and 0x80 != 0) 0x11b else 0)
        v = x2 xor v
    }
    comprobar("3 genera los 255 elementos no nulos (es primitivo para 0x11b)", (1..255).all { log[it] >= 0 } && v == 1)
    var orden2 = 1
    var p2 = 2
    while (p2 != 1) { p2 = Gf256.mul(p2, 2); orden2++ }
    comprobar("2 NO genera: su orden es 51 (por eso el generador es 3)", orden2 == 51) { "orden $orden2" }
    var malos = 0
    for (a in 0..255) for (b in 0..255) {
        val t = if (a == 0 || b == 0) 0 else exp[(log[a] + log[b]) % 255]
        if (Gf256.mul(a, b) != t) malos++
    }
    comprobar("mul = tabla log/exp en los 65 536 pares", malos == 0) { "$malos distintos" }
    comprobar("a·a⁻¹ = 1 para los 255 no nulos, y 0⁻¹ = 0", (1..255).all { Gf256.mul(it, Gf256.inv(it)) == 1 } && Gf256.inv(0) == 0)
    val azar = Random(2026)
    comprobar("distributiva y asociativa en 10 000 tríos", (1..10_000).all {
        val a = azar.nextInt(256); val b = azar.nextInt(256); val c = azar.nextInt(256)
        Gf256.mul(a, b xor c) == Gf256.mul(a, b) xor Gf256.mul(a, c) && Gf256.mul(Gf256.mul(a, b), c) == Gf256.mul(a, Gf256.mul(b, c))
    })

    // Reconstrucción: cualquier pareja de las 3 partes (y las 3 juntas) devuelve el secreto, en 1 000 secretos al azar.
    val azarSemilla: (Int) -> ByteArray = { n -> azar.nextBytes(n) }
    var bien = 0
    repeat(1000) {
        val s = azar.nextBytes(1 + azar.nextInt(64))
        val p = Shamir.partir(s, 3, 2, azarSemilla)
        val grupos = listOf(listOf(p[0], p[1]), listOf(p[0], p[2]), listOf(p[1], p[2]), p)
        if (grupos.all { Shamir.combinar(it).contentEquals(s) }) bien++
    }
    comprobar("2-de-3: las 3 parejas y el trío reconstruyen (1 000 secretos)", bien == 1000) { "$bien/1000" }
    val s35 = azar.nextBytes(32)
    val p35 = Shamir.partir(s35, 5, 3, azarSemilla)
    comprobar("3-de-5: un trío reconstruye y una pareja NO", Shamir.combinar(listOf(p35[4], p35[1], p35[2])).contentEquals(s35) &&
        !Shamir.combinar(listOf(p35[0], p35[3])).contentEquals(s35))

    // Secreto perfecto, EXACTO para k=2: para cada x y cada byte secreto s, a ↦ s ⊕ a·x recorre los 256 valores una vez.
    comprobar("una parte es uniforme para todo secreto (enumeración de 3·256·256 casos)", (1..3).all { x ->
        (0..255).all { s -> (0..255).map { a -> s xor Gf256.mul(a, x) }.toSet().size == 256 }
    })
    // …y medido sobre la implementación real: la parte 1 del secreto 0x00 y la del 0xFF son indistinguibles de la uniforme.
    val muestras = 51_200
    val cuentas = Array(2) { IntArray(256) }
    for ((i, byte) in listOf(0x00, 0xff).withIndex()) repeat(muestras) {
        cuentas[i][Shamir.partir(byteArrayOf(byte.toByte()), 3, 2, azarSemilla)[0].y[0].toInt() and 0xff]++
    }
    val esperado = muestras / 256.0
    val chi = cuentas.map { c -> c.sumOf { (it - esperado) * (it - esperado) / esperado } }
    val chiDos = (0..255).sumOf { val a = cuentas[0][it]; val b = cuentas[1][it]; if (a + b == 0) 0.0 else (a - b) * (a - b) / (a + b).toDouble() }
    comprobar("χ² de la parte 1 contra uniforme (secreto 0x00 y 0xFF) < $CHI2_255_999", chi.all { it < CHI2_255_999 }) { chi.toString() }
    comprobar("χ² de dos muestras (0x00 contra 0xFF) < $CHI2_255_999", chiDos < CHI2_255_999) { f(chiDos) }
    println("    χ² (gl=255): parte de 0x00 ${f(chi[0])}, de 0xFF ${f(chi[1])}, entre ellas ${f(chiDos)} (crítico al 0,1 %: $CHI2_255_999)")

    // Una parte alterada da OTRO secreto sin aviso; la envoltura GCM de MK es la que lo detecta (nunca un «casi»).
    val mk = azar.nextBytes(32)
    val rs = azar.nextBytes(16)
    val nonce = azar.nextBytes(12)
    fun llaveR(r: ByteArray) = Cripto.hkdf(r, "cauce-boveda-v1".toByteArray(), "recuperacion".toByteArray())
    val envolturaR = Cripto.sellar(llaveR(rs), nonce, mk, "envoltura-R".toByteArray())
    val partes = Shamir.partir(rs, 3, 2, azarSemilla)
    val parejas = listOf(0 to 1, 0 to 2, 1 to 2)
    comprobar("las 3 parejas abren la envoltura R y devuelven MK", parejas.all { (a, b) ->
        Cripto.abrir(llaveR(Shamir.combinar(listOf(partes[a], partes[b]))), nonce, envolturaR, "envoltura-R".toByteArray())
            ?.contentEquals(mk) == true
    })
    var rechazos = 0
    repeat(300) {
        val (a, b) = parejas[azar.nextInt(3)]
        val bit = azar.nextInt(128)
        val alterada = partes[a].y.copyOf().also { it[bit / 8] = (it[bit / 8].toInt() xor (1 shl (bit % 8))).toByte() }
        val r = Shamir.combinar(listOf(Shamir.Parte(partes[a].x, alterada), partes[b]))
        if (Cripto.abrir(llaveR(r), nonce, envolturaR, "envoltura-R".toByteArray()) == null) rechazos++
    }
    comprobar("1 bit alterado en una parte → la envoltura GCM falla (300 de 300)", rechazos == 300) { "$rechazos/300" }
    val cambiada = listOf(Shamir.Parte(3, partes[0].y), partes[1])
    comprobar("una parte con la x equivocada → la envoltura falla",
        Cripto.abrir(llaveR(Shamir.combinar(cambiada)), nonce, envolturaR, "envoltura-R".toByteArray()) == null)

    val usPartir = medianaMs(5) { repeat(1000) { Shamir.partir(rs) } } * 1000 / 1000
    val usCombinar = medianaMs(5) { repeat(1000) { Shamir.combinar(listOf(partes[0], partes[2])) } } * 1000 / 1000
    println("    PC · Shamir de 16 B: partir ${f(usPartir, 1)} µs · combinar ${f(usCombinar, 1)} µs (tiempo constante, sin tablas)")

    probarCodigoPapel(azar)
}

private fun probarCodigoPapel(azar: Random) {
    // El polinomio del BIP-173 con la constante de bech32m, contra los 7 vectores válidos del BIP-350 (con SU alfabeto).
    val alfabetoBech32 = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    val validos = listOf("A1LQFN3A", "a1lqfn3a",
        "an83characterlonghumanreadablepartthatcontainsthetheexcludedcharactersbioandnumber11sg7hg6",
        "abcdef1l7aum6echk45nj3s0wdvt2fg8x9yrzpqzd3ryx",
        "11llllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllllludsr8",
        "split1checkupstagehandshakeupstreamerranterredcaperredlc445v", "?1v759aa")
    for (cadena in validos) {
        val t = cadena.lowercase()
        val sep = t.lastIndexOf('1')
        val datos = IntArray(t.length - sep - 1) { alfabetoBech32.indexOf(t[sep + 1 + it]) }
        comprobar("BIP-350 válido: ${cadena.take(16)}…", CodigoPapel.valido(CodigoPapel.expandir(t.substring(0, sep)), datos))
    }
    val malo = "abcdef1l7aum6echk45nj3s0wdvt2fg8x9yrzpqzd3ryy"
    val sepMalo = malo.lastIndexOf('1')
    comprobar("BIP-350: un carácter cambiado deja de validar", !CodigoPapel.valido(CodigoPapel.expandir("abcdef"),
        IntArray(malo.length - sepMalo - 1) { alfabetoBech32.indexOf(malo[sepMalo + 1 + it]) }))

    // Vector cruzado con el receptor de la PC (Python): la PC y el teléfono deben leer el mismo código.
    comprobar("papel: bytes 0..15 = el código que genera Python", CodigoPapel.escribir(ByteArray(16) { it.toByte() }) ==
        "000G-40R4-0M30-E209-185G-R38E-1W81-8X3Q") { CodigoPapel.escribir(ByteArray(16) { it.toByte() }) }

    // Ida y vuelta, formato y normalización (minúsculas, espacios, I/L→1, O→0, V→B).
    var ida = 0
    var formato = 0
    var norm = 0
    repeat(1000) {
        val d = azar.nextBytes(16)
        val c = CodigoPapel.escribir(d)
        if (Regex("([0-9A-HJKMNP-TUW-Z]{4}-){7}[0-9A-HJKMNP-TUW-Z]{4}").matches(c)) formato++
        val l = CodigoPapel.leer(c)
        if (l != null && l.datos.contentEquals(d) && l.corregidas.isEmpty()) ida++
        val dictado = c.replace('1', if (azar.nextBoolean()) 'I' else 'l').replace('0', 'o').replace('B', 'v').replace("-", " ").lowercase()
        val ln = CodigoPapel.leer(dictado)
        if (ln != null && ln.datos.contentEquals(d) && ln.corregidas.isEmpty()) norm++
    }
    comprobar("papel: ida y vuelta (1 000)", ida == 1000) { "$ida" }
    comprobar("papel: 8 grupos de 4 con el alfabeto sin I, L, O, V", formato == 1000) { "$formato" }
    comprobar("papel: minúsculas, espacios, I/L, O y V se leen igual", norm == 1000) { "$norm" }

    // Errores de tecleo: detecta todo error de 1 a 4 caracteres (garantía del BCH) y corrige 1 o 2 sin ambigüedad.
    fun sustituir(simbolos: CharArray, veces: Int): CharArray {
        val s = simbolos.copyOf()
        val pos = (0 until s.size).shuffled(azar).take(veces)
        for (p in pos) {
            var nuevo: Char
            do nuevo = CodigoPapel.ALFABETO[azar.nextInt(32)] while (nuevo == s[p])
            s[p] = nuevo
        }
        return s
    }
    val detectados = IntArray(6)
    val pruebasPorK = 20_000
    val corregidos = IntArray(3)
    var transpuestos = 0
    var transposiciones = 0
    var malCorregidos3 = 0
    for (t in 0 until pruebasPorK) {
        val d = azar.nextBytes(16)
        val limpio = CodigoPapel.escribir(d).replace("-", "").toCharArray()
        for (k in 1..5) {
            val s = sustituir(limpio, k)
            val l = CodigoPapel.leer(String(s))
            if (l == null || l.corregidas.isNotEmpty()) detectados[k]++
            if (k <= 2 && l != null && l.datos.contentEquals(d) && l.corregidas.size == k) corregidos[k]++
            if (k == 3 && l != null && !l.datos.contentEquals(d)) malCorregidos3++
        }
        val i = azar.nextInt(limpio.size - 1)
        if (limpio[i] != limpio[i + 1]) {
            transposiciones++
            val s = limpio.copyOf().also { val a = it[i]; it[i] = it[i + 1]; it[i + 1] = a }
            val l = CodigoPapel.leer(String(s))
            if (l != null && l.datos.contentEquals(d)) transpuestos++
        }
    }
    comprobar("papel: detecta el 100 % de 1, 2, 3 y 4 sustituciones", (1..4).all { detectados[it] == pruebasPorK }) { detectados.toList().toString() }
    comprobar("papel: corrige el 100 % de 1 y de 2 sustituciones", corregidos[1] == pruebasPorK && corregidos[2] == pruebasPorK) {
        corregidos.toList().toString()
    }
    comprobar("papel: corrige el 100 % de transposiciones de vecinos", transpuestos == transposiciones) { "$transpuestos/$transposiciones" }

    // Comparación medida: un dígito de control mod 37 (el de Crockford) sobre los mismos 128 bits.
    var crockford = 0
    repeat(pruebasPorK) {
        val n = BigInteger(1, azar.nextBytes(16))
        val digitos = n.toString(32).padStart(26, '0').toCharArray()
        val control = n.mod(BigInteger.valueOf(37)).toInt()
        val s = digitos.copyOf()
        val pos = (0 until 26).shuffled(azar).take(2)
        for (p in pos) {
            var nuevo: Char
            do nuevo = "0123456789abcdefghijklmnopqrstuv"[azar.nextInt(32)] while (nuevo == s[p])
            s[p] = nuevo
        }
        if (BigInteger(String(s), 32).mod(BigInteger.valueOf(37)).toInt() != control) crockford++
    }
    println("    papel: detecta 2 errores ${f(100.0 * detectados[2] / pruebasPorK, 2)} % (mod 37 de Crockford: " +
        "${f(100.0 * crockford / pruebasPorK, 2)} %) · corrige 1 y 2 al 100 % · con 3 errores corrige mal " +
        "${f(100.0 * malCorregidos3 / pruebasPorK, 2)} % (lo ataja la envoltura GCM) · 5 errores detectados ${f(100.0 * detectados[5] / pruebasPorK, 3)} %")
    val codigo = CodigoPapel.escribir(azar.nextBytes(16)).replace("-", "").toCharArray()
    val dosErrores = String(sustituir(codigo, 2))
    val usLeer = medianaMs(5) { repeat(100) { CodigoPapel.leer(dosErrores) } } * 1000 / 100
    println("    PC · leer un código con 2 errores: ${f(usLeer, 0)} µs (tabla de síndromes, 992 consultas)")
}
