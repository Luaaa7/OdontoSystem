package com.odontosystem.OdontoSystem.citas;

import com.odontosystem.OdontoSystem.citas.CitaDtos.CitaResponse;
import com.odontosystem.OdontoSystem.citas.CitaDtos.OdontologoResumen;
import com.odontosystem.OdontoSystem.citas.CitaDtos.PacienteResumen;
import com.odontosystem.OdontoSystem.citas.CitaDtos.ReservaRequest;
import com.odontosystem.OdontoSystem.citas.CitaDtos.ServicioResumen;
import com.odontosystem.OdontoSystem.entity.Cita;
import com.odontosystem.OdontoSystem.entity.EstadoCita;
import com.odontosystem.OdontoSystem.entity.PerfilOdontologo;
import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion;
import com.odontosystem.OdontoSystem.entity.RolUsuario;
import com.odontosystem.OdontoSystem.entity.Servicio;
import com.odontosystem.OdontoSystem.entity.Usuario;
import com.odontosystem.OdontoSystem.repository.CitaRepository;
import com.odontosystem.OdontoSystem.repository.PropuestaReprogramacionRepository;
import com.odontosystem.OdontoSystem.repository.UsuarioRepository;
import com.odontosystem.OdontoSystem.usuarios.ReputacionService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Reservas y ciclo de vida de una cita (RF03, RF05, RF09, RF11).
 * <pre>
 * PENDIENTE_PAGO ──pago──► CONFIRMADA (o PENDIENTE_CONFIRMACION si el odontólogo aprueba a mano)
 *       │                       │
 *       └─ no paga en N min ─► CANCELADA_SIN_REEMBOLSO
 * CONFIRMADA ──► COMPLETADA | INASISTENCIA_PENALIZADA | CANCELADA_CON/SIN_REEMBOLSO
 * </pre>
 * Cada cambio de estado lo registra la BD en bitacora_auditoria_citas, con el usuario que lo hizo.
 */
@Service
@RequiredArgsConstructor
public class CitaService {

    /** Cuánto tiempo tiene el paciente para pagar el depósito antes de que se libere el turno. */
    static final Duration PLAZO_PAGO = Duration.ofMinutes(15);
    static final int MAXIMO_PENDIENTES_DE_PAGO = 3;
    private static final Set<EstadoCita> CANCELABLES =
            Set.of(EstadoCita.PENDIENTE_PAGO, EstadoCita.PENDIENTE_CONFIRMACION, EstadoCita.CONFIRMADA);

    private final CitaRepository citaRepository;
    private final UsuarioRepository usuarioRepository;
    /** RF05 / RF09: strikes y suspensión del paciente. */
    private final ReputacionService reputacion;
    private final DisponibilidadService disponibilidadService;
    private final BloqueoReservas bloqueoReservas;
    private final ParametrosSistema parametros;
    private final EntityManager entityManager;
    private final Clock clock;
    /** Avisa los cambios de estado (correos al paciente, ver notificaciones.AvisosCitas). */
    private final ApplicationEventPublisher eventos;
    /** RF15: devuelve el depósito cuando la cancelación lo da derecho. */
    private final ReembolsoService reembolsos;
    /** Para avisar al paciente si la cita nació de una propuesta del odontólogo (no gasta su reprogramación). */
    private final PropuestaReprogramacionRepository propuestas;

    // ------------------------------------------------------------------
    // Reservar
    // ------------------------------------------------------------------

    @Transactional
    public CitaResponse reservar(UUID pacienteId, ReservaRequest req) {
        Usuario paciente = usuarioRepository.findById(pacienteId)
                .filter(u -> u.getRol() == RolUsuario.PACIENTE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un paciente puede reservar"));
        reputacion.exigirQuePuedaReservar(pacienteId);
        if (citaRepository.countByPaciente_IdAndEstado(pacienteId, EstadoCita.PENDIENTE_PAGO) >= MAXIMO_PENDIENTES_DE_PAGO) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tienes " + MAXIMO_PENDIENTES_DE_PAGO + " reservas sin pagar; págalas o cancélalas antes de reservar otra");
        }

        PerfilOdontologo perfil = disponibilidadService.exigirPerfilPublicable(req.odontologoId());
        Servicio servicio = disponibilidadService.exigirServicioActivo(req.odontologoId(), req.servicioId());
        ZoneId zona = ZoneId.of(perfil.getZonaHoraria());
        OffsetDateTime inicio = req.inicio().atZoneSameInstant(zona).toOffsetDateTime();

        boolean turnoLibre = disponibilidadService.turnosLibres(perfil, servicio, inicio.toLocalDate()).stream()
                .anyMatch(t -> t.inicio().isEqual(inicio));
        if (!turnoLibre) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ese horario ya no está disponible; elige otro");
        }
        exigirPacienteLibre(pacienteId, inicio, inicio.plusMinutes(servicio.getDuracionMinutos()));

        String candado = BloqueoReservas.clave(perfil.getUsuarioId(), inicio);
        if (!bloqueoReservas.tomar(candado, pacienteId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Otro paciente está reservando ese horario; elige otro");
        }
        try {
            fijarActor(pacienteId);
            Cita cita = Cita.builder()
                    .paciente(paciente)
                    .odontologo(perfil)
                    .servicio(servicio)
                    .inicioProgramado(inicio)
                    .finProgramado(inicio.plusMinutes(servicio.getDuracionMinutos()))
                    // Los triggers sobrescriben estos 4 valores con la copia del servicio; se envían porque son NOT NULL
                    .zonaHoraria(perfil.getZonaHoraria())
                    .precioServicio(servicio.getPrecioTotal())
                    .montoDepositoRequerido(servicio.getMontoDeposito())
                    .duracionMinutos(servicio.getDuracionMinutos())
                    .estado(EstadoCita.PENDIENTE_PAGO)
                    .referenciaBloqueo(candado)
                    .build();
            Cita guardada = citaRepository.saveAndFlush(cita);
            entityManager.refresh(guardada);
            return aRespuesta(guardada);
        } catch (DataIntegrityViolationException e) {
            // ex_citas_sin_solape: otra reserva ganó el turno entre la comprobación y el insert
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ese horario acaba de ser reservado; elige otro");
        } finally {
            bloqueoReservas.soltar(candado);
        }
    }

    /** Citas del paciente que lo ocupan: no puede estar en dos consultorios a la vez (DEF-06). */
    static final List<EstadoCita> ESTADOS_QUE_OCUPAN_AL_PACIENTE =
            List.of(EstadoCita.PENDIENTE_PAGO, EstadoCita.PENDIENTE_CONFIRMACION, EstadoCita.CONFIRMADA);

    /** 409 si el paciente ya tiene otra cita (con cualquier odontólogo) que se cruza con [inicio, fin). */
    void exigirPacienteLibre(UUID pacienteId, OffsetDateTime inicio, OffsetDateTime fin) {
        if (citaRepository.pacienteTieneCitaCruzada(pacienteId, ESTADOS_QUE_OCUPAN_AL_PACIENTE, inicio, fin)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ya tienes otra cita a esa hora; elige otro horario");
        }
    }

    // ------------------------------------------------------------------
    // Consultar
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<CitaResponse> misCitas(UUID pacienteId) {
        return aRespuestas(citaRepository.delPaciente(pacienteId));
    }

    @Transactional(readOnly = true)
    public List<CitaResponse> agenda(UUID odontologoId, OffsetDateTime desde, OffsetDateTime hasta) {
        if (!hasta.isAfter(desde) || Duration.between(desde, hasta).toDays() > 62) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El rango de la agenda debe ser de 1 a 62 días");
        }
        return aRespuestas(citaRepository.agenda(odontologoId, desde, hasta));
    }

    /** Solo la ven el paciente y el odontólogo de la cita; para cualquier otro, 404. */
    @Transactional(readOnly = true)
    public CitaResponse detalle(UUID usuarioId, UUID citaId) {
        return aRespuesta(exigirParticipante(usuarioId, citaId));
    }

    // ------------------------------------------------------------------
    // Transiciones
    // ------------------------------------------------------------------

    /**
     * Cancela la cita. Reembolso: si la cancela el odontólogo, siempre; si la cancela el paciente,
     * solo con al menos HORAS_MINIMAS_CANCELACION_REEMBOLSO (12 h) de anticipación. Sin pago no hay reembolso.
     * Si el paciente cancela una cita pagada con menos de HORAS_CANCELACION_CON_STRIKE (2 h), además suma un strike:
     * para el odontólogo es casi lo mismo que una inasistencia.
     */
    @Transactional
    public CitaResponse cancelar(UUID usuarioId, UUID citaId, String motivo) {
        Cita cita = exigirParticipante(usuarioId, citaId);
        if (!CANCELABLES.contains(cita.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Una cita " + cita.getEstado() + " ya no se puede cancelar");
        }
        OffsetDateTime ahora = OffsetDateTime.now(clock);
        if (!cita.getInicioProgramado().isAfter(ahora)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La cita ya empezó; no se puede cancelar");
        }
        boolean esOdontologo = cita.getOdontologo().getUsuarioId().equals(usuarioId);
        boolean pagada = cita.getEstado() != EstadoCita.PENDIENTE_PAGO;
        int horasMinimas = parametros.entero(ParametrosSistema.HORAS_CANCELACION_REEMBOLSO, 12);
        boolean conAnticipacion = Duration.between(ahora, cita.getInicioProgramado()).toMinutes() >= horasMinimas * 60L;

        EstadoCita nuevo = pagada && (esOdontologo || conAnticipacion)
                ? EstadoCita.CANCELADA_CON_REEMBOLSO
                : EstadoCita.CANCELADA_SIN_REEMBOLSO;
        String texto = motivo == null || motivo.isBlank()
                ? (esOdontologo ? "Cancelada por el odontólogo" : "Cancelada por el paciente")
                : motivo.trim();
        CitaResponse respuesta = cambiarEstado(cita, usuarioId, nuevo, texto);
        if (nuevo == EstadoCita.CANCELADA_CON_REEMBOLSO) {
            reembolsos.reembolsarDeposito(cita.getId(), "cancelacion:" + cita.getId(), texto);
        }
        int horasStrike = parametros.entero(ParametrosSistema.HORAS_CANCELACION_STRIKE, 2);
        boolean ultimoMomento = Duration.between(ahora, cita.getInicioProgramado()).toMinutes() < horasStrike * 60L;
        if (!esOdontologo && pagada && ultimoMomento) {
            reputacion.sumarStrike(cita.getPaciente());
        }
        return respuesta;
    }

    /** RF11: el odontólogo aprueba una reserva pagada que esperaba su confirmación. */
    @Transactional
    public CitaResponse confirmar(UUID odontologoId, UUID citaId) {
        Cita cita = exigirDelOdontologo(odontologoId, citaId);
        exigirEstado(cita, EstadoCita.PENDIENTE_CONFIRMACION);
        try {
            return cambiarEstado(cita, odontologoId, EstadoCita.CONFIRMADA, null);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ese horario ya está ocupado por otra cita confirmada");
        }
    }

    @Transactional
    public CitaResponse completar(UUID odontologoId, UUID citaId) {
        Cita cita = exigirDelOdontologo(odontologoId, citaId);
        exigirEstado(cita, EstadoCita.CONFIRMADA);
        if (cita.getInicioProgramado().isAfter(OffsetDateTime.now(clock))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La cita todavía no empieza");
        }
        cita.setCompletadoEn(OffsetDateTime.now(clock));
        CitaResponse respuesta = cambiarEstado(cita, odontologoId, EstadoCita.COMPLETADA, null);
        // Asistir limpia: cada cita cumplida le quita un strike al paciente
        reputacion.quitarStrike(cita.getPaciente().getId());
        return respuesta;
    }

    /**
     * RF09: el paciente no llegó. Solo después de la tolerancia (15 min, la fija la BD).
     * Suma un strike; con LIMITE_MAXIMO_STRIKES (3) la cuenta queda suspendida 30 días (ver ReputacionService).
     * El depósito no se devuelve: compensa al odontólogo por el turno perdido.
     */
    @Transactional
    public CitaResponse marcarInasistencia(UUID odontologoId, UUID citaId) {
        Cita cita = exigirDelOdontologo(odontologoId, citaId);
        exigirEstado(cita, EstadoCita.CONFIRMADA);
        OffsetDateTime vence = cita.getToleranciaVenceEn() != null ? cita.getToleranciaVenceEn()
                : cita.getInicioProgramado().plusMinutes(15);
        if (OffsetDateTime.now(clock).isBefore(vence)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Aún está dentro del tiempo de tolerancia");
        }
        reputacion.sumarStrike(cita.getPaciente());
        return cambiarEstado(cita, odontologoId, EstadoCita.INASISTENCIA_PENALIZADA, "Inasistencia del paciente");
    }

    /** Lo usa la tarea programada: libera los turnos de reservas que no se pagaron a tiempo. */
    @Transactional
    public int vencerReservasSinPago() {
        OffsetDateTime limite = OffsetDateTime.now(clock).minus(PLAZO_PAGO);
        List<Cita> vencidas = citaRepository.findByEstadoAndCreadoEnBefore(EstadoCita.PENDIENTE_PAGO, limite);
        for (Cita cita : vencidas) {
            eventos.publishEvent(new CitaCambioEstado(cita.getId(), EstadoCita.PENDIENTE_PAGO, EstadoCita.CANCELADA_SIN_REEMBOLSO));
            cita.setEstado(EstadoCita.CANCELADA_SIN_REEMBOLSO);
            cita.setCanceladoEn(OffsetDateTime.now(clock));
            cita.setMotivoCancelacion("No se pagó el depósito a tiempo");
        }
        citaRepository.saveAll(vencidas);
        return vencidas.size();
    }

    // ------------------------------------------------------------------

    /** actorId null = lo hizo el sistema (tarea programada); la bitácora queda sin usuario. */
    CitaResponse cambiarEstado(Cita cita, UUID actorId, EstadoCita nuevo, String motivo) {
        if (actorId != null) fijarActor(actorId);
        EstadoCita anterior = cita.getEstado();
        cita.setEstado(nuevo);
        if (nuevo == EstadoCita.CANCELADA_CON_REEMBOLSO || nuevo == EstadoCita.CANCELADA_SIN_REEMBOLSO) {
            cita.setCanceladoEn(OffsetDateTime.now(clock));
        }
        if (motivo != null) cita.setMotivoCancelacion(motivo);
        CitaResponse respuesta = aRespuesta(citaRepository.saveAndFlush(cita));
        // Se entrega después del commit: si la transacción se deshace, no sale ningún correo
        eventos.publishEvent(new CitaCambioEstado(cita.getId(), anterior, nuevo));
        return respuesta;
    }

    /** La bitácora de la BD lee app.usuario_id para saber quién hizo el cambio (solo dura esta transacción). */
    private void fijarActor(UUID usuarioId) {
        entityManager.createNativeQuery("select set_config('app.usuario_id', :id, true)")
                .setParameter("id", usuarioId.toString())
                .getSingleResult();
    }

    private Cita exigirParticipante(UUID usuarioId, UUID citaId) {
        return citaRepository.findById(citaId)
                .filter(c -> c.getPaciente().getId().equals(usuarioId) || c.getOdontologo().getUsuarioId().equals(usuarioId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cita no encontrada"));
    }

    private Cita exigirDelOdontologo(UUID odontologoId, UUID citaId) {
        return citaRepository.findById(citaId)
                .filter(c -> c.getOdontologo().getUsuarioId().equals(odontologoId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cita no encontrada"));
    }

    private static void exigirEstado(Cita cita, EstadoCita esperado) {
        if (cita.getEstado() != esperado) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La cita está " + cita.getEstado() + "; esta acción requiere " + esperado);
        }
    }

    CitaResponse aRespuesta(Cita c) {
        return aRespuesta(c, cambioPorPropuesta(c));
    }

    /**
     * Para listas: averigua en UNA consulta cuáles nacieron de una propuesta aceptada. Antes era una consulta por cita
     * reprogramada y «Mis citas» llegó a tardar 2,5 s con unas cuantas (cada consulta cruza de US East a São Paulo).
     */
    private List<CitaResponse> aRespuestas(List<Cita> citas) {
        List<UUID> conOrigen = citas.stream()
                .filter(c -> c.getCitaOrigenId() != null && c.getId() != null)
                .map(Cita::getId)
                .toList();
        Set<UUID> porPropuesta = conOrigen.isEmpty() ? Set.of()
                : new HashSet<>(propuestas.citasNuevasConEstado(conOrigen, PropuestaReprogramacion.Estado.ACEPTADA));
        return citas.stream().map(c -> aRespuesta(c, porPropuesta.contains(c.getId()))).toList();
    }

    private CitaResponse aRespuesta(Cita c, boolean cambioPorPropuesta) {
        PerfilOdontologo o = c.getOdontologo();
        Usuario p = c.getPaciente();
        OffsetDateTime pagarAntesDe = c.getEstado() == EstadoCita.PENDIENTE_PAGO && c.getCreadoEn() != null
                ? c.getCreadoEn().plus(PLAZO_PAGO) : null;
        return new CitaResponse(c.getId(), c.getEstado(), c.getInicioProgramado(), c.getFinProgramado(), c.getZonaHoraria(),
                c.getPrecioServicio(), c.getMontoDepositoRequerido(), pagarAntesDe,
                new OdontologoResumen(o.getUsuarioId(), o.getUsuario().getNombreCompleto(), o.getNombreConsultorio(),
                        o.getDireccionConsultorio(), o.getDistritoConsultorio()),
                new PacienteResumen(p.getId(), p.getNombreCompleto(), p.getTelefono(), p.getCorreo()),
                new ServicioResumen(c.getServicio().getId(), c.getServicio().getTitulo()),
                c.getMotivoCancelacion(), c.getCreadoEn(), c.getCitaOrigenId(), cambioPorPropuesta);
    }

    /** Solo se consulta en las citas que nacieron de un cambio (las demás no pueden venir de una propuesta). */
    private boolean cambioPorPropuesta(Cita c) {
        return c.getCitaOrigenId() != null && c.getId() != null
                && propuestas.existsByCitaNuevaIdAndEstado(c.getId(), PropuestaReprogramacion.Estado.ACEPTADA);
    }
}
