# Cauce

**Tu dinero deja rastro en tu teléfono. Cauce lo ordena sin sacarlo de ahí, y lo protege si el teléfono cambia de manos.**

Un comprobante de Yape cuenta más de lo que parece: a quién le pagaste, cuánto y a qué hora. Buscar uno entre cientos de capturas es incómodo. Entregar todas a un servidor para que las ordene sería peor.

Cauce es mi aplicación personal para Android. Aquí publico sus dos núcleos más sensibles: el que **lee** esa información y el que la **protege**.

## Primero, encontrar tu Yape

El lector entiende los comprobantes a partir de dos fuentes que ya están en el teléfono: las capturas de pantalla y los avisos que Yape muestra. El acceso a los avisos lo activa la propia persona desde los ajustes de Android.

- **No adivina pagos.** Si no reconoce el monto o quién pagó a quién, no anota nada.
- **Recuerda lo que ya leyó**, pero nunca los montos, fechas ni números de operación. Dos fechas casi iguales lo confundieron una vez; desde entonces esos datos siempre se leen de nuevo.
- **Encuentra a la persona aunque escribas mal su nombre.**

## Después, pensar en el peor momento

Te arrebatan el teléfono, quizá desbloqueado. ¿Qué queda a salvo?

La bóveda parte de esa pregunta, y de ella salen sus decisiones:

| Lo que puede pasar | Cómo responde el diseño |
|---|---|
| Alguien falla varias veces tu PIN | Empieza una cuenta de cinco segundos y la llave sale de la memoria al instante, no al terminar |
| Te obligaron a dar el PIN | El PIN no detiene la alerta. Hace falta tu huella u otra credencial fuerte |
| Reinician el teléfono en plena alerta | Ante la duda, se cierra |
| La conexión se corta durante el respaldo | Lo más valioso ya se envió primero, y nada se da por guardado sin confirmación |
| Pierdes el teléfono | Recuperas la llave con dos de tres partes: un código en papel, tu computadora y una frase |

Una sola parte no abre nada. Ese es el principio de Shamir: repartir un secreto de modo que un fragmento, por sí solo, no revele nada.

## Lo que sostiene la bóveda

- **AES-256-GCM** para cifrar y detectar cualquier alteración.
- **scrypt** para que probar frases cueste 32 MiB de memoria por intento.
- **X25519** y un número de seis cifras para emparejar la computadora y descubrir a un intruso en la misma red.
- **Árbol de Merkle** para comprobar que el respaldo está completo.
- **Código en papel** que corrige hasta dos caracteres mal copiados.

## Cómo sé que funciona

Escribir criptografía es fácil; escribirla bien, no. Por eso comparo las piezas con los resultados que publican los propios estándares, entre ellos los RFC 4231, 5869, 7748 y 7914.

| Núcleo | Comprobaciones | Fallos |
|---|:--:|:--:|
| `core-boveda` | 136 | 0 |
| `core-comprobantes` | 74 | 0 |

Los nombres, celulares y números de operación de las pruebas son ficticios.

Para repetirlas en Windows hacen falta el JDK 21 y el compilador de Kotlin 2.4, con `JAVA_HOME` y `KOTLIN_HOME` definidos:

```powershell
.\core-boveda\probar.ps1
.\core-comprobantes\probar.ps1
```

## Hasta dónde llega

- Es un proyecto personal y no ha pasado por una auditoría externa.
- Las pruebas cubren estos dos núcleos. En el teléfono todavía me falta completar la prueba de la alerta por PIN y por cambio de chip.
- La interfaz, el lector de texto y la conexión con Android no están en este repositorio.
- Quien se lleve tu computadora podría intentar adivinar tu frase. Una frase larga sigue siendo necesaria.
- No es un producto de Yape ni tiene relación con la empresa.

## Por dónde empezar a leer

- [`Protocolo.kt`](core-boveda/src/main/kotlin/app/descargas/boveda/Protocolo.kt): qué hace la bóveda ante cada señal de robo.
- [`Recuperacion.kt`](core-boveda/src/main/kotlin/app/descargas/boveda/Recuperacion.kt): cómo se reparte y se recupera la llave.
- [`Pareo.kt`](core-boveda/src/main/kotlin/app/descargas/boveda/Pareo.kt): por qué bastan seis cifras para emparejar.
- [`Avisos.kt`](core-comprobantes/src/main/kotlin/app/descargas/comprobantes/Avisos.kt): cómo se lee un pago sin adivinarlo.
