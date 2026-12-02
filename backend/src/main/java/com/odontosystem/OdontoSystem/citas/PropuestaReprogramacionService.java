package com.odontosystem.OdontoSystem.citas;

import com.odontosystem.OdontoSystem.citas.CitaDtos.CitaResponse;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaRequest;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaResponse;
import com.odontosystem.OdontoSystem.entity.Cita;
import com.odontosystem.OdontoSystem.entity.EstadoCita;
import com.odontosystem.OdontoSystem.entity.PerfilOdontologo;
import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion;
import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion.Estado;
import com.odontosystem.OdontoSystem.entity.Servicio;
import com.odontosystem.OdontoSystem.repository.CitaRepository;
import com.odontosystem.OdontoSystem.repository.PropuestaReprogramacionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Propuesta de cambio de horario: el odontólogo no puede atender una cita y le propone al paciente de 1 a 3 horarios
 * libres. La cita no cambia hasta que el paciente decide:
 * <ul>
 *   <li><b>Aceptar</b> uno de los horarios propuestos, o elegir otro turno libre: la cita se mueve igual que en
 *       RF05 (el depósito pasa a la cita nueva). Si eligió un horario que no estaba en la propuesta, la cita nueva
 *       queda PENDIENTE_CONFIRMACION para que el odontólogo la confirme. No cuenta como la reprogramación del
 *       paciente ni le aplica el mínimo de 24 h: el cambio lo pidió el odontólogo.</li>
 *   <li><b>Rechazar</b>: la cita se cancela como si la cancelara el odontólogo (devolución completa, sin strike).</li>
 *   <li>Si no responde antes de vence_en (2 h antes de la cita), la tarea {@link TareasCitas#vencerPropuestas()} la
 *       cancela igual que al rechazar: nadie llega a un horario que el odontólogo ya dijo que no puede atender.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class PropuestaReprogramacionService {

    /** Hasta cuándo puede responder el paciente: este tiempo antes de la cita original. */
    static final Duration CIERRE_ANTES_DE_LA_CITA = Duration.ofHours(2);
    /**
     * Tiempo mínimo que se le deja al paciente para responder: 2 h (o sea, proponer al menos 4 h antes de la cita).
     * Con menos, es probable que no vea el aviso a tiempo: mejor cancelar la cita (devolución completa).
     */
    static final Duration MINIMO_PARA_RESPONDER = Duration.ofHours(2);

    private static final Set<EstadoCita> CAMBIABLES = Set.of(EstadoCita.CONFIRMADA, EstadoCita.PENDIENTE_CONFIRMACION);
    private static final DateTimeFormatter DIA_HORA = DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm");

    static final String MOTIVO_RECHAZO =
            "No aceptaste el cambio de horario que propuso el odontólogo. Te devolvemos el depósito completo.";
    static final String MOTIVO_VENCIDA =
            "El odontólogo no podía atenderte en este horario y no elegiste uno nuevo a tiempo. "
                    + "Te devolvemos el depósito completo.";

    private final CitaRepository citaRepository;
    private final PropuestaReprogramacionRepository propuestas;
    private final DisponibilidadService disponibilidadService;
    private final ReprogramacionService reprogramacionService;
    private final CitaService citaService;
    private final Clock clock;
    private final ApplicationEventPublisher eventos;

    // ------------------------------------------------------------------
    // Odontólogo
    // ------------------------------------------------------------------

    @Transactional
    public PropuestaResponse proponer(UUID odontologoId, UUID citaId, PropuestaRequest req) {
        Cita cita = citaRepository.findById(citaId)
                .filter(c -> c.getOdontologo().getUsuarioId().equals(odontologoId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cita no encontrada"));
        if (!CAMBIABLES.contains(cita.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Solo se puede proponer otro horario a una cita pagada que todavía no se atiende");
        }
        OffsetDateTime ahora = OffsetDateTime.now(clock);
        OffsetDateTime vence = cita.getInicioProgramado().minus(CIERRE_ANTES_DE_LA_CITA);
        if (vence.isBefore(ahora.plus(MINIMO_PARA_RESPONDER))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Falta muy poco para la cita y el paciente no alcanzaría a responder: cancélala y recupera su depósito");
        }
        if (propuestas.existsByCitaIdAndEstado(citaId, Estado.PENDIENTE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Esta cita ya tiene una propuesta esperando la respuesta del paciente");
        }

        PerfilOdontologo perfil = cita.getOdontologo();
        ZoneId zona = ZoneId.of(perfil.getZonaHoraria());
        Servicio servicio = disponibilidadService.exigirServicioActivo(odontologoId, cita.getServicio().getId());
        List<OffsetDateTime> horarios = req.horarios().stream()
                .map(h -> h.atZoneSameInstant(zona).toOffsetDateTime())
                .distinct()
                .sorted()
                .toList();
        for (OffsetDateTime h : horarios) {
            if (h.isEqual(cita.getInicioProgramado())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Propón horarios distintos al actual");
            }
            if (!h.isAfter(ahora)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Los horarios propuestos tienen que ser futuros");
            }
            boolean libre = disponibilidadService.turnosLibres(perfil, servicio, h.toLocalDate()).stream()
                    .anyMatch(t -> t.inicio().isEqual(h));
            if (!libre) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "El horario del " + DIA_HORA.format(h) + " ya no está libre; elige otro");
            }
        }

        String mensaje = req.mensaje() == null || req.mensaje().isBlank() ? null : req.mensaje().strip();
        PropuestaReprogramacion propuesta = PropuestaReprogramacion.builder()
                .citaId(citaId)
                .odontologoId(odontologoId)
                .mensaje(mensaje)
                .venceEn(vence)
                .creadoEn(ahora)
                .build();
        propuesta.fijarHorarios(horarios);
        PropuestaReprogramacion guardada = propuestas.save(propuesta);
        eventos.publishEvent(new PropuestaReprogramacionCreada(citaId, horarios, mensaje, vence));
        return aRespuesta(guardada, cita);
    }

    /** Las propuestas del odontólogo que esperan respuesta (para marcar «Cambio propuesto» en la agenda). */
    @Transactional(readOnly = true)
    public List<PropuestaResponse> pendientesDelOdontologo(UUID odontologoId) {
        return propuestas.findByOdontologoIdAndEstadoOrderByVenceEnAsc(odontologoId, Estado.PENDIENTE).stream()
                .flatMap(p -> citaRepository.findById(p.getCitaId()).filter(c -> CAMBIABLES.contains(c.getEstado()))
                        .map(c -> aRespuesta(p, c)).stream())
                .toList();
    }

    // ------------------------------------------------------------------
    // Paciente
    // ------------------------------------------------------------------

    /** Las propuestas que el paciente tiene que responder. */
    @Transactional(readOnly = true)
    public List<PropuestaResponse> pendientesDelPaciente(UUID pacienteId) {
        OffsetDateTime ahora = OffsetDateTime.now(clock);
        return propuestas.delPaciente(pacienteId, Estado.PENDIENTE).stream()
                .filter(p -> p.getVenceEn().isAfter(ahora))
                .flatMap(p -> citaRepository.findById(p.getCitaId()).filter(c -> CAMBIABLES.contains(c.getEstado()))
                        .map(c -> aRespuesta(p, c)).stream())
                .toList();
    }

    @Transactional
    public CitaResponse aceptar(UUID pacienteId, UUID citaId, OffsetDateTime inicio) {
        Cita cita = exigirCitaDelPaciente(pacienteId, citaId);
        PropuestaReprogramacion propuesta = exigirPendiente(cita);
        ZoneId zona = ZoneId.of(cita.getOdontologo().getZonaHoraria());
        OffsetDateTime elegido = inicio.atZoneSameInstant(zona).toOffsetDateTime();
        boolean propuesto = propuesta.horarios().stream().anyMatch(h -> h.isEqual(elegido));
        // Un horario de la propuesta ya lo aceptó el odontólogo; uno distinto lo tiene que confirmar
        EstadoCita estadoNueva = propuesto ? cita.getEstado() : EstadoCita.PENDIENTE_CONFIRMACION;

        CitaResponse nueva = reprogramacionService.mover(cita, pacienteId, elegido, estadoNueva);

        propuesta.setEstado(Estado.ACEPTADA);
        propuesta.setCitaNuevaId(nueva.id());
        propuesta.setRespondidoEn(OffsetDateTime.now(clock));
        propuestas.save(propuesta);
        return nueva;
    }

    @Transactional
    public CitaResponse rechazar(UUID pacienteId, UUID citaId) {
        Cita cita = exigirCitaDelPaciente(pacienteId, citaId);
        PropuestaReprogramacion propuesta = exigirPendiente(cita);
        propuesta.setEstado(Estado.RECHAZADA);
        propuesta.setRespondidoEn(OffsetDateTime.now(clock));
        propuestas.save(propuesta);
        // Como si la cancelara el odontólogo: devolución completa y sin strike para el paciente
        return citaService.cancelar(cita.getOdontologo().getUsuarioId(), citaId, MOTIVO_RECHAZO);
    }

    // ------------------------------------------------------------------
    // Tarea programada
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<UUID> vencidas() {
        return propuestas.vencidas(Estado.PENDIENTE, OffsetDateTime.now(clock));
    }

    /**
     * Cierra una propuesta cuyo plazo pasó. Si la cita sigue esperando el cambio, se cancela con devolución;
     * si ya se canceló, se atendió o se reprogramó por otro camino, la propuesta solo se anula.
     * Devuelve true si canceló la cita.
     */
    @Transactional
    public boolean vencer(UUID propuestaId) {
        Optional<PropuestaReprogramacion> encontrada = propuestas.findById(propuestaId)
                .filter(p -> p.getEstado() == Estado.PENDIENTE);
        if (encontrada.isEmpty()) {
            return false;
        }
        PropuestaReprogramacion propuesta = encontrada.get();
        OffsetDateTime ahora = OffsetDateTime.now(clock);
        Cita cita = citaRepository.findById(propuesta.getCitaId()).orElse(null);
        boolean seguiaEsperando = cita != null && CAMBIABLES.contains(cita.getEstado())
                && cita.getInicioProgramado().isAfter(ahora);
        propuesta.setEstado(seguiaEsperando ? Estado.VENCIDA : Estado.ANULADA);
        propuesta.setRespondidoEn(ahora);
        propuestas.save(propuesta);
        if (seguiaEsperando) {
            citaService.cancelar(cita.getOdontologo().getUsuarioId(), cita.getId(), MOTIVO_VENCIDA);
        }
        return seguiaEsperando;
    }

    // ------------------------------------------------------------------

    private Cita exigirCitaDelPaciente(UUID pacienteId, UUID citaId) {
        return citaRepository.findById(citaId)
                .filter(c -> c.getPaciente().getId().equals(pacienteId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cita no encontrada"));
    }

    private PropuestaReprogramacion exigirPendiente(Cita cita) {
        PropuestaReprogramacion propuesta = propuestas.findByCitaIdAndEstado(cita.getId(), Estado.PENDIENTE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Esta cita no tiene un cambio de horario esperando tu respuesta"));
        if (!CAMBIABLES.contains(cita.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta cita ya no se puede cambiar");
        }
        if (!propuesta.getVenceEn().isAfter(OffsetDateTime.now(clock))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El plazo para responder este cambio ya pasó");
        }
        return propuesta;
    }

    private static PropuestaResponse aRespuesta(PropuestaReprogramacion p, Cita c) {
        return new PropuestaResponse(p.getId(), p.getCitaId(), p.getEstado().name(), p.horarios(), p.getMensaje(),
                p.getVenceEn(), p.getCreadoEn(), c.getInicioProgramado(), c.getOdontologo().getUsuarioId(),
                c.getOdontologo().getUsuario().getNombreCompleto(), c.getServicio().getId(), c.getServicio().getTitulo(),
                c.getPaciente().getNombreCompleto(), p.getCitaNuevaId());
    }
}
