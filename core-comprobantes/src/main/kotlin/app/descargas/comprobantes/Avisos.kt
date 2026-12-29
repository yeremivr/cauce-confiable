package app.descargas.comprobantes

/**
 * Un Yapeo leído del AVISO que Yape publica en el teléfono. Es la vía autorizada para ver los Yapeos SIN
 * captura: Android solo entrega avisos de otras apps a un NotificationListenerService que la persona activa a mano en
 * Ajustes («Acceso a notificaciones»). Nada de API privada de Yape ni de sus datos internos.
 * Forma real de Yape (comprobada en un teléfono real): título "Confirmación de Pago", texto
 * "<Nombre> te envió un pago por S/ <monto>. El cód. de seguridad es: <NNN>". También cubre las otras formas habituales
 * ("Recibiste S/ 5 de Juan P.", "Yapeaste S/ 5 a Ana R."). Si no se reconoce la dirección o el monto, no se anota nada: un
 * pago no se adivina (la app guarda el texto en privado para ajustar estas reglas). El aviso NO trae n.º de operación ni
 * celular (viven dentro de Yape); sí el código de seguridad, que se recupera para el comprobante que Cauce dibuja sin captura.
 */
object Avisos {
    private val RECIBIDO = Regex("""te\s+yape(ó|o|aron)|recibiste|te\s+envi(ó|o|aron)|te\s+pag(ó|o)""", RegexOption.IGNORE_CASE)
    private val ENVIADO = Regex("""yapeaste|enviaste|pagaste""", RegexOption.IGNORE_CASE)
    private val QUIEN_TE = Regex("""^\s*(?:¡\s*)?(.+?)\s+te\s+(?:yape|envi|pag)""", RegexOption.IGNORE_CASE)
    // El punto de la inicial es parte del nombre ("Ana R."): se corta en ",", "!", " por" o un punto seguido de espacio.
    private val DE_QUIEN = Regex("""\bde\s+([^\d$,!¡]+?)\s*(?:[,!]|\s+por\b|\.\s|$)""", RegexOption.IGNORE_CASE)
    private val A_QUIEN = Regex("""\ba\s+([^\d$,!¡]+?)\s*(?:[,!]|\s+por\b|\.\s|$)""", RegexOption.IGNORE_CASE)
    private val MONTO = Regex("""S/\s*\.?\s*(\d{1,3}(?:[ ,.]\d{3})*(?:[.,]\d{1,2})?)(?!\d)""", RegexOption.IGNORE_CASE)
    private val CODIGO = Regex("""seguridad[^\d]*(\d{3,})""", RegexOption.IGNORE_CASE)

    /** `fecha` "aaaa-mm-dd" y `hora` "hh:mm" de cuando llegó el aviso (los pone la app con la hora del teléfono). */
    fun leer(titulo: String?, texto: String?, fecha: String, hora: String): Comprobante? {
        val todo = listOfNotNull(titulo, texto).joinToString(" · ")
        val direccion = when {
            RECIBIDO.containsMatchIn(todo) -> Direccion.RECIBIDO
            ENVIADO.containsMatchIn(todo) -> Direccion.ENVIADO
            else -> return null
        }
        val centimos = MONTO.find(todo)?.groupValues?.get(1)?.let { Campos.aCentimos(it) } ?: return null
        val cuerpo = texto ?: todo
        val nombre = (QUIEN_TE.find(cuerpo) ?: if (direccion == Direccion.RECIBIDO) DE_QUIEN.find(cuerpo) else A_QUIEN.find(cuerpo))
            ?.groupValues?.get(1)?.trim()?.takeIf { it.length in 2..40 && !it.contains("yape", ignoreCase = true) }
        // El aviso SÍ trae el código de seguridad; el n.º de operación y el celular NO (quedan null hasta que haya captura).
        val codigo = CODIGO.find(todo)?.groupValues?.get(1)?.takeLast(3)
        return Comprobante(AppPago.YAPE, direccion, centimos, nombre, fecha, hora, codigo, null, null, null, mapOf("origen" to "aviso"))
    }
}
