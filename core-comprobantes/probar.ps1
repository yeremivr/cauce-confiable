# Compila el núcleo de comprobantes (plantilla, memoria, campos, búsqueda) y corre las pruebas. Uso: .\probar.ps1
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
    if ($classpath) { $a += @('-cp', $classpath) }
    $a += $fuentes
    $t0 = Get-Date
    & $java @a 2>&1 | Where-Object { $_ -notmatch '^warning: unable to find kotlin-stdlib' } | ForEach-Object { "$_" }
    if ($LASTEXITCODE) { throw "fallo al compilar $salida" }
    "  compilado $(Split-Path $salida -Leaf) en " + [math]::Round(((Get-Date) - $t0).TotalSeconds, 1) + ' s'
}

Compilar "$raiz\src\main\kotlin" "$build\comprobantes.jar" $null
Compilar "$raiz\src\test\kotlin" "$build\pruebas.jar" "$build\comprobantes.jar"
& $java '-Dstdout.encoding=UTF-8' -cp "$build\comprobantes.jar;$build\pruebas.jar;$stdlib" app.descargas.comprobantes.PruebasKt @args
exit $LASTEXITCODE

