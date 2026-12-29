package app.descargas.boveda

/**
 * Máquina de estados de la Bóveda, pura: (estado, evento) → (estado, acciones). La capa
 * Android solo ejecuta las acciones, en orden. Reglas (verificadas recorriendo todo el grafo de configuraciones):
 *  • Subir la protección se escribe ANTES de actuar y bajarla DESPUÉS: [Accion.Persistir] (en almacenamiento de arranque
 *    directo) va primero hacia ALERTA/PROTEGIENDO/SELLADO y al final hacia VIGILANDO/RECUPERANDO. Si el proceso muere a
 *    medio camino, al arrancar queda en el estado MÁS protegido de los dos (la exploración halló que guardar VIGILANDO
 *    antes de crear la envoltura D nueva dejaba una Bóveda «normal» imposible de abrir).
 *  • El PIN no cancela una alerta (pudo ser forzado): solo la biometría o una credencial fuerte.
 *  • Ante la duda, sellar: un reinicio durante ALERTA, PROTEGIENDO o RECUPERANDO sella (tras reiniciar, el almacenamiento
 *    cifrado sigue cerrado y no hay nada que enviar).
 *  • El respaldo de emergencia NO usa la llave: solo envía objetos que ya están cifrados (pendientes). Por eso la llave sale
 *    de la RAM en el primer instante de la alerta y no vuelve hasta un desbloqueo normal o una recuperación.
 *  • Todas las acciones son idempotentes y todos los eventos también: repetir uno no cambia nada.
 */
object Protocolo {
    enum class Estado { VIGILANDO, ALERTA, PROTEGIENDO, SELLADO, RECUPERANDO }

    enum class Fuente { MOSAICO, ATAJO, SIM, CONFIANZA }

    sealed interface Evento {
        /** k intentos de PIN fallidos (contador persistente del sistema): disparador medio. */
        data object PinFallidos : Evento
        /**
         * Cambio de SIM con la pantalla DESBLOQUEADA: disparador medio. Puede ser el dueño cambiando su chip (por eso no sella
         * de golpe) o un arranchón con la pantalla abierta (por eso alerta): solo la huella lo detiene.
         */
        data object ChipSinBloqueo : Evento
        /** «Proteger ya», cambio de SIM con pantalla bloqueada u orden del dispositivo de confianza: disparador fuerte. */
        data class Fuerte(val fuente: Fuente) : Evento
        data object FinCuenta : Evento
        /** Biometría o credencial fuerte confirmadas (BiometricPrompt). */
        data object CancelarFuerte : Evento
        /** Desbloqueo con PIN: reinicia el contador, pero NO cancela una alerta. */
        data object DesbloqueoPin : Evento
        /** El dueño abre la Bóveda en la app (necesita la envoltura D, que solo existe sin sellar). */
        data object AbrirBoveda : Evento
        data object PendientesEnviados : Evento
        data object PlazoVencido : Evento
        data object IniciarRecuperacion : Evento
        data object Recuperado : Evento
        data object RecuperacionFallida : Evento
        /** El proceso arrancó (o el teléfono se reinició) con el estado persistido. */
        data object Arranque : Evento
    }

    sealed interface Accion {
        data class Persistir(val estado: Estado) : Accion
        data object AbrirLlave : Accion
        data object CerrarLlave : Accion
        data class IniciarCuenta(val segundos: Int) : Accion
        data object CancelarCuenta : Accion
        data object AvisarConfianza : Accion
        data class EnviarPendientes(val plazoSegundos: Int) : Accion
        data object Sellar : Accion
        data object Bloquear : Accion
        data object ReiniciarContador : Accion
        data object Reenvolver : Accion
    }

    /**
     * Cuenta de la alerta con el teléfono bloqueado (PIN fallidos): 5 s. La cuenta NO es una
     * ventana de riesgo: la llave sale de la RAM en el primer instante de la alerta; la cuenta solo le da tiempo al dueño de
     * detenerla. Por eso, si el teléfono se desbloquea en plena alerta, la capa Android la alarga a [CUENTA_EN_USO_S].
     */
    const val CUENTA_S = 5
    /** Cuenta con el teléfono en uso (desbloqueado): lo que toma abrir Cauce y poner la huella. */
    const val CUENTA_EN_USO_S = 20
    const val PLAZO_PROTEGER_S = 60

    /** Cuánto protege cada estado: subir de nivel se persiste primero; bajar, al final. */
    fun nivel(e: Estado) = when (e) {
        Estado.VIGILANDO -> 0
        Estado.RECUPERANDO -> 1
        Estado.ALERTA -> 2
        Estado.PROTEGIENDO -> 3
        Estado.SELLADO -> 4
    }

    private fun proteger(): List<Accion> = listOf(
        Accion.Persistir(Estado.PROTEGIENDO), Accion.CerrarLlave, Accion.CancelarCuenta,
        Accion.AvisarConfianza, Accion.EnviarPendientes(PLAZO_PROTEGER_S), Accion.Bloquear,
    )

    private fun sellar(): List<Accion> = listOf(Accion.Persistir(Estado.SELLADO), Accion.CerrarLlave, Accion.Sellar)

    fun paso(estado: Estado, evento: Evento): Pair<Estado, List<Accion>> = when (estado) {
        Estado.VIGILANDO -> when (evento) {
            Evento.PinFallidos -> Estado.ALERTA to listOf(Accion.Persistir(Estado.ALERTA), Accion.CerrarLlave, Accion.IniciarCuenta(CUENTA_S))
            Evento.ChipSinBloqueo -> Estado.ALERTA to listOf(Accion.Persistir(Estado.ALERTA), Accion.CerrarLlave, Accion.IniciarCuenta(CUENTA_EN_USO_S))
            is Evento.Fuerte -> Estado.PROTEGIENDO to proteger()
            Evento.DesbloqueoPin -> estado to listOf(Accion.ReiniciarContador)
            Evento.AbrirBoveda -> estado to listOf(Accion.AbrirLlave)
            else -> estado to emptyList()
        }
        Estado.ALERTA -> when (evento) {
            is Evento.Fuerte, Evento.FinCuenta -> Estado.PROTEGIENDO to proteger()
            Evento.Arranque -> Estado.SELLADO to sellar()
            Evento.CancelarFuerte -> Estado.VIGILANDO to listOf(Accion.CancelarCuenta, Accion.ReiniciarContador, Accion.Persistir(Estado.VIGILANDO))
            else -> estado to emptyList() // el PIN, abrir la Bóveda o más intentos fallidos no cambian nada
        }
        Estado.PROTEGIENDO -> when (evento) {
            Evento.PendientesEnviados, Evento.PlazoVencido, Evento.Arranque -> Estado.SELLADO to sellar()
            else -> estado to emptyList()
        }
        Estado.SELLADO -> when (evento) {
            Evento.IniciarRecuperacion -> Estado.RECUPERANDO to listOf(Accion.Persistir(Estado.RECUPERANDO))
            Evento.Arranque -> estado to listOf(Accion.CerrarLlave, Accion.Sellar) // por si el sellado anterior quedó a medias
            else -> estado to emptyList()
        }
        Estado.RECUPERANDO -> when (evento) {
            Evento.Recuperado -> Estado.VIGILANDO to listOf(Accion.Reenvolver, Accion.AbrirLlave, Accion.ReiniciarContador, Accion.Persistir(Estado.VIGILANDO))
            Evento.RecuperacionFallida -> Estado.SELLADO to listOf(Accion.Persistir(Estado.SELLADO))
            is Evento.Fuerte, Evento.PinFallidos, Evento.ChipSinBloqueo, Evento.Arranque -> Estado.SELLADO to sellar()
            else -> estado to emptyList()
        }
    }
}
