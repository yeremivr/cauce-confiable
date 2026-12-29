# Compila el núcleo de la Bóveda y corre las pruebas con sus oráculos (RFC 7914, 4231, 5869, GCM; Shamir; FastCDC; Merkle;
# formato; plan; protocolo; X25519 del RFC 7748 y el emparejamiento por número).
# Uso: .\probar.ps1 [grupo…]   grupos: cripto scrypt shamir trozos merkle formato plan protocolo pareo
# (sin nada = todos; «scrypt-gigante» añade el vector N=2^20 del RFC, que pide 1 GiB).
$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$raiz = $PSScriptRoot
if (-not $env:JAVA_HOME -or -not $env:KOTLIN_HOME) { throw "Define JAVA_HOME (JDK 21) y KOTLIN_HOME (compilador de Kotlin 2.4)." }
$java = Join-Path $env:JAVA_HOME "bin\java.exe"
$kotlin = Join-Path $env:KOTLIN_HOME "lib"
$stdlib = "$kotlin\kotlin-stdlib.jar"
$build = Join-Path $raiz 'build'
New-Item -ItemType Directory -Force -Path $build | Out-Null

function Compilar($fuentes, $salida, $classpath) {
    $a = @('-Xmx1g', '-cp', "$kotlin\kotlin-compiler.jar", 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
           '-no-reflect', '-jvm-target', '17', '-kotlin-home', (Split-Path $kotlin), '-d', $salida)
    # Las pruebas ven lo `internal` del núcleo (Salsa20/8, BlockMix, ROMix sueltos para sus vectores del RFC).
    if ($classpath) { $a += @('-cp', $classpath, "-Xfriend-paths=$classpath") }
    $a += $fuentes
    $t0 = Get-Date
    & $java @a 2>&1 | Where-Object { $_ -notmatch '^warning: unable to find kotlin-stdlib' } | ForEach-Object { "$_" }
    if ($LASTEXITCODE) { throw "fallo al compilar $salida" }
    "  compilado $(Split-Path $salida -Leaf) en " + [math]::Round(((Get-Date) - $t0).TotalSeconds, 1) + ' s'
}

Compilar "$raiz\src\main\kotlin" "$build\boveda.jar" $null
Compilar "$raiz\src\test\kotlin" "$build\pruebas.jar" "$build\boveda.jar"
$memoria = if ($args -contains 'scrypt-gigante') { '-Xmx3g' } else { '-Xmx1g' }
& $java $memoria '-Dstdout.encoding=UTF-8' -cp "$build\boveda.jar;$build\pruebas.jar;$stdlib" app.descargas.boveda.PruebasKt @args
exit $LASTEXITCODE
