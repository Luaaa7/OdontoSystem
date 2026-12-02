package com.odontosystem.OdontoSystem.citas;

import com.odontosystem.OdontoSystem.citas.CitaDtos.CitaResponse;
import com.odontosystem.OdontoSystem.citas.CitaDtos.Turno;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaRequest;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaResponse;
import com.odontosystem.OdontoSystem.entity.Cita;
import com.odontosystem.OdontoSystem.entity.EstadoCita;
import com.odontosystem.OdontoSystem.entity.PerfilOdontologo;
import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion;
import com.odontosystem.OdontoSystem.entity.PropuestaReprogramacion.Estado;
import com.odontosystem.OdontoSystem.entity.RolUsuario;
import com.odontosystem.OdontoSystem.entity.Servicio;
import com.odontosystem.OdontoSystem.entity.Usuario;
import com.odontosystem.OdontoSystem.repository.CitaRepository;
import com.odontosystem.OdontoSystem.repository.PropuestaReprogramacionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Propuesta de cambio de horario. Reloj fijo: lunes 19/10/2026, 08:00 en Lima. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PropuestaReprogramacionServiceTest {

    static final ZoneOffset LIMA = ZoneOffset.ofHours(-5);
    static final LocalDate LUNES = LocalDate.of(2026, 10, 19);
    static final LocalDate MIERCOLES = LocalDate.of(2026, 10, 21);
    static final LocalDate JUEVES = LocalDate.of(2026, 10, 22);

    @Mock private CitaRepository citaRepository;
    @Mock private PropuestaReprogramacionRepository propuestas;
    @Mock private DisponibilidadService disponibilidadService;
    @Mock private ReprogramacionService reprogramacionService;
    @Mock private CitaService citaService;
    @Mock private ApplicationEventPublisher eventos;

    private PropuestaReprogramacionService servicio;
    private Usuario paciente;
    private PerfilOdontologo perfil;
    private Servicio limpieza;

    @BeforeEach
    void setUp() {
        Clock reloj = Clock.fixed(Instant.parse("2026-10-19T13:00:00Z"), ZoneOffset.UTC);
        servicio = new PropuestaReprogramacionService(citaRepository, propuestas, disponibilidadService,
                reprogramacionService, citaService, reloj, eventos);
        paciente = Usuario.builder().id(UUID.randomUUID()).nombreCompleto("Nadia Chávez").rol(RolUsuario.PACIENTE).build();
        UUID odontologoId = UUID.randomUUID();
        perfil = PerfilOdontologo.builder().usuarioId(odontologoId).zonaHoraria("America/Lima")
                .usuario(Usuario.builder().id(odontologoId).nombreCompleto("Hugo").rol(RolUsuario.ODONTOLOGO).build())
                .build();
        limpieza = Servicio.builder().id(UUID.randomUUID()).odontologo(perfil).titulo("Limpieza")
                .precioTotal(new BigDecimal("80.00")).montoDeposito(new BigDecimal("16.00"))
                .duracionMinutos((short) 60).build();
        when(disponibilidadService.exigirServicioActivo(perfil.getUsuarioId(), limpieza.getId())).thenReturn(limpieza);
        when(propuestas.save(any(PropuestaReprogramacion.class))).thenAnswer(inv -> {
            PropuestaReprogramacion p = inv.getArgument(0);
            if (p.getId() == null) p.setId(UUID.randomUUID());
            return p;
        });
    }

    private static OffsetDateTime a(LocalDate dia, int hora) {
        return OffsetDateTime.of(dia, LocalTime.of(hora, 0), LIMA);
    }

    private static int estado(Throwable e) {
        return ((ResponseStatusException) e).getStatusCode().value();
    }

    private Cita cita(EstadoCita estado, OffsetDateTime inicio) {
        Cita c = Cita.builder().id(UUID.randomUUID()).paciente(paciente).odontologo(perfil).servicio(limpieza)
                .inicioProgramado(inicio).finProgramado(inicio.plusHours(1)).estado(estado)
                .zonaHoraria("America/Lima").build();
        when(citaRepository.findById(c.getId())).thenReturn(Optional.of(c));
        return c;
    }

    /** Turnos libres agrupados por día (un stub por día: si no, el segundo reemplazaría al primero). */
    private void libres(OffsetDateTime... inicios) {
        java.util.Map<LocalDate, List<Turno>> porDia = new java.util.HashMap<>();
        for (OffsetDateTime inicio : inicios) {
            porDia.computeIfAbsent(inicio.toLocalDate(), d -> new java.util.ArrayList<>())
                    .add(new Turno(inicio, inicio.plusHours(1)));
        }
        porDia.forEach((dia, turnos) -> when(disponibilidadService.turnosLibres(perfil, limpieza, dia)).thenReturn(turnos));
    }

    private PropuestaReprogramacion pendiente(Cita cita, OffsetDateTime... horarios) {
        PropuestaReprogramacion p = PropuestaReprogramacion.builder().id(UUID.randomUUID()).citaId(cita.getId())
                .odontologoId(perfil.getUsuarioId()).estado(Estado.PENDIENTE)
                .venceEn(cita.getInicioProgramado().minusHours(2)).build();
        p.fijarHorarios(List.of(horarios));
        when(propuestas.findByCitaIdAndEstado(cita.getId(), Estado.PENDIENTE)).thenReturn(Optional.of(p));
        return p;
    }

    // --- Proponer ---

    @Test
    @DisplayName("Propone 2 horarios libres: se guardan ordenados, vence 2 h antes de la cita y se avisa al paciente")
    void proponeOk() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        libres(a(JUEVES, 16), a(JUEVES, 9));

        PropuestaResponse r = servicio.proponer(perfil.getUsuarioId(), c.getId(),
                new PropuestaRequest(List.of(a(JUEVES, 16), a(JUEVES, 9)), "  Tuve una emergencia.  "));

        assertThat(r.horarios()).containsExactly(a(JUEVES, 9), a(JUEVES, 16));
        assertThat(r.venceEn()).isEqualTo(a(MIERCOLES, 8));
        assertThat(r.mensaje()).isEqualTo("Tuve una emergencia.");
        assertThat(r.estado()).isEqualTo("PENDIENTE");
        assertThat(c.getEstado()).isEqualTo(EstadoCita.CONFIRMADA); // la cita no cambia hasta que responda el paciente
        verify(eventos).publishEvent(new PropuestaReprogramacionCreada(c.getId(),
                List.of(a(JUEVES, 9), a(JUEVES, 16)), "Tuve una emergencia.", a(MIERCOLES, 8)));
    }

    @Test
    @DisplayName("La cita de otro odontólogo → 404")
    void otroOdontologo() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        assertThatThrownBy(() -> servicio.proponer(UUID.randomUUID(), c.getId(),
                new PropuestaRequest(List.of(a(JUEVES, 9)), null)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(404));
    }

    @Test
    @DisplayName("Sin pagar, atendida o cancelada → 409")
    void citaNoCambiable() {
        for (EstadoCita e : List.of(EstadoCita.PENDIENTE_PAGO, EstadoCita.COMPLETADA, EstadoCita.CANCELADA_CON_REEMBOLSO)) {
            Cita c = cita(e, a(MIERCOLES, 10));
            assertThatThrownBy(() -> servicio.proponer(perfil.getUsuarioId(), c.getId(),
                    new PropuestaRequest(List.of(a(JUEVES, 9)), null)))
                    .satisfies(ex -> assertThat(estado(ex)).isEqualTo(409));
        }
    }

    @Test
    @DisplayName("Falta muy poco para la cita (el paciente no alcanzaría a responder) → 409")
    void faltaMuyPoco() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(LUNES, 10)); // vencería a las 08:00, justo ahora
        assertThatThrownBy(() -> servicio.proponer(perfil.getUsuarioId(), c.getId(),
                new PropuestaRequest(List.of(a(JUEVES, 9)), null)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(409));
        verify(propuestas, never()).save(any());
    }

    @Test
    @DisplayName("Menos de 2 h para responder (cita en 3 h: vencería en 1 h) → 409")
    void menosDeDosHorasParaResponder() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(LUNES, 11)); // ahora 08:00; vencería a las 09:00
        assertThatThrownBy(() -> servicio.proponer(perfil.getUsuarioId(), c.getId(),
                new PropuestaRequest(List.of(a(JUEVES, 9)), null)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(409));
        verify(propuestas, never()).save(any());
    }

    @Test
    @DisplayName("Ya hay una propuesta esperando respuesta → 409")
    void yaHayUnaPendiente() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        when(propuestas.existsByCitaIdAndEstado(c.getId(), Estado.PENDIENTE)).thenReturn(true);
        assertThatThrownBy(() -> servicio.proponer(perfil.getUsuarioId(), c.getId(),
                new PropuestaRequest(List.of(a(JUEVES, 9)), null)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(409));
    }

    @Test
    @DisplayName("Un horario ocupado → 409; el horario actual → 400; nada se guarda")
    void horariosInvalidos() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        when(disponibilidadService.turnosLibres(perfil, limpieza, JUEVES)).thenReturn(List.of());
        assertThatThrownBy(() -> servicio.proponer(perfil.getUsuarioId(), c.getId(),
                new PropuestaRequest(List.of(a(JUEVES, 9)), null)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(409));
        assertThatThrownBy(() -> servicio.proponer(perfil.getUsuarioId(), c.getId(),
                new PropuestaRequest(List.of(a(MIERCOLES, 10)), null)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(400));
        verify(propuestas, never()).save(any());
        verify(eventos, never()).publishEvent(any());
    }

    // --- Aceptar ---

    @Test
    @DisplayName("Acepta un horario propuesto: la cita se mueve conservando su estado y la propuesta queda ACEPTADA")
    void aceptaUnHorarioPropuesto() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        PropuestaReprogramacion p = pendiente(c, a(JUEVES, 9), a(JUEVES, 16));
        CitaResponse nueva = mock(CitaResponse.class);
        UUID idNueva = UUID.randomUUID();
        when(nueva.id()).thenReturn(idNueva);
        when(reprogramacionService.mover(c, paciente.getId(), a(JUEVES, 16), EstadoCita.CONFIRMADA)).thenReturn(nueva);

        servicio.aceptar(paciente.getId(), c.getId(), a(JUEVES, 16));

        assertThat(p.getEstado()).isEqualTo(Estado.ACEPTADA);
        assertThat(p.getCitaNuevaId()).isEqualTo(idNueva);
        assertThat(p.getRespondidoEn()).isNotNull();
    }

    @Test
    @DisplayName("Elige otro horario libre: la cita nueva queda PENDIENTE_CONFIRMACION para que el odontólogo la confirme")
    void eligeOtroHorario() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        pendiente(c, a(JUEVES, 9));
        CitaResponse nueva = mock(CitaResponse.class);
        when(reprogramacionService.mover(any(), any(), any(), any())).thenReturn(nueva);

        servicio.aceptar(paciente.getId(), c.getId(), a(JUEVES, 11));

        verify(reprogramacionService).mover(c, paciente.getId(), a(JUEVES, 11), EstadoCita.PENDIENTE_CONFIRMACION);
    }

    @Test
    @DisplayName("Sin propuesta pendiente → 404; la cita de otro paciente → 404")
    void aceptarSinPropuesta() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        assertThatThrownBy(() -> servicio.aceptar(paciente.getId(), c.getId(), a(JUEVES, 9)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(404));
        pendiente(c, a(JUEVES, 9));
        assertThatThrownBy(() -> servicio.aceptar(UUID.randomUUID(), c.getId(), a(JUEVES, 9)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(404));
        verify(reprogramacionService, never()).mover(any(), any(), any(), any());
    }

    @Test
    @DisplayName("Si el plazo para responder ya pasó → 409")
    void aceptarVencida() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        PropuestaReprogramacion p = pendiente(c, a(JUEVES, 9));
        p.setVenceEn(a(LUNES, 7));
        assertThatThrownBy(() -> servicio.aceptar(paciente.getId(), c.getId(), a(JUEVES, 9)))
                .satisfies(e -> assertThat(estado(e)).isEqualTo(409));
    }

    // --- Rechazar y vencer ---

    @Test
    @DisplayName("Rechaza: se cancela como si la cancelara el odontólogo (devolución completa, sin strike)")
    void rechaza() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        PropuestaReprogramacion p = pendiente(c, a(JUEVES, 9));

        servicio.rechazar(paciente.getId(), c.getId());

        assertThat(p.getEstado()).isEqualTo(Estado.RECHAZADA);
        verify(citaService).cancelar(perfil.getUsuarioId(), c.getId(), PropuestaReprogramacionService.MOTIVO_RECHAZO);
    }

    @Test
    @DisplayName("Vence sin respuesta: la cita se cancela con devolución y la propuesta queda VENCIDA")
    void vence() {
        Cita c = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        PropuestaReprogramacion p = pendiente(c, a(JUEVES, 9));
        when(propuestas.findById(p.getId())).thenReturn(Optional.of(p));

        assertThat(servicio.vencer(p.getId())).isTrue();

        assertThat(p.getEstado()).isEqualTo(Estado.VENCIDA);
        verify(citaService).cancelar(perfil.getUsuarioId(), c.getId(), PropuestaReprogramacionService.MOTIVO_VENCIDA);
    }

    @Test
    @DisplayName("Si la cita ya se canceló o se movió por otro camino, la propuesta solo se anula")
    void anulaSiYaNoEsperaba() {
        Cita c = cita(EstadoCita.CANCELADA_CON_REEMBOLSO, a(MIERCOLES, 10));
        PropuestaReprogramacion p = pendiente(c, a(JUEVES, 9));
        when(propuestas.findById(p.getId())).thenReturn(Optional.of(p));

        assertThat(servicio.vencer(p.getId())).isFalse();

        assertThat(p.getEstado()).isEqualTo(Estado.ANULADA);
        verify(citaService, never()).cancelar(any(), any(), any());
    }

    @Test
    @DisplayName("El paciente solo ve las propuestas vigentes de citas que siguen esperando el cambio")
    void pendientesDelPaciente() {
        Cita vigente = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        Cita cancelada = cita(EstadoCita.CANCELADA_CON_REEMBOLSO, a(MIERCOLES, 12));
        PropuestaReprogramacion p1 = pendiente(vigente, a(JUEVES, 9));
        PropuestaReprogramacion p2 = pendiente(cancelada, a(JUEVES, 10));
        PropuestaReprogramacion vencida = pendiente(vigente, a(JUEVES, 11));
        vencida.setVenceEn(a(LUNES, 7));
        when(propuestas.delPaciente(eq(paciente.getId()), eq(Estado.PENDIENTE))).thenReturn(List.of(p1, p2, vencida));

        List<PropuestaResponse> lista = servicio.pendientesDelPaciente(paciente.getId());

        assertThat(lista).extracting(PropuestaResponse::id).containsExactly(p1.getId());
        assertThat(lista.get(0).odontologoId()).isEqualTo(perfil.getUsuarioId());
        assertThat(lista.get(0).servicioId()).isEqualTo(limpieza.getId());
    }

    @Test
    @DisplayName("El odontólogo ve sus propuestas pendientes solo de citas que siguen esperando el cambio")
    void pendientesDelOdontologo() {
        Cita vigente = cita(EstadoCita.CONFIRMADA, a(MIERCOLES, 10));
        Cita atendida = cita(EstadoCita.COMPLETADA, a(MIERCOLES, 12));
        PropuestaReprogramacion p1 = pendiente(vigente, a(JUEVES, 9));
        PropuestaReprogramacion p2 = pendiente(atendida, a(JUEVES, 10));
        when(propuestas.findByOdontologoIdAndEstadoOrderByVenceEnAsc(perfil.getUsuarioId(), Estado.PENDIENTE))
                .thenReturn(List.of(p1, p2));

        List<PropuestaResponse> lista = servicio.pendientesDelOdontologo(perfil.getUsuarioId());

        assertThat(lista).extracting(PropuestaResponse::id).containsExactly(p1.getId());
        assertThat(lista.get(0).paciente()).isEqualTo("Nadia Chávez");
    }

    @Test
    @DisplayName("La tarea pide al repositorio las pendientes cuyo plazo ya pasó")
    void vencidas() {
        UUID id = UUID.randomUUID();
        when(propuestas.vencidas(eq(Estado.PENDIENTE), any(OffsetDateTime.class))).thenReturn(List.of(id));

        assertThat(servicio.vencidas()).containsExactly(id);
    }
}
