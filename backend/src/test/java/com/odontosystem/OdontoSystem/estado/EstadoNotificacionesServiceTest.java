package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static com.odontosystem.OdontoSystem.estado.EstadoSistemaServiceTest.fila;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Panel de estado, sección notificaciones: correos y push por día, fallos y constancias. */
class EstadoNotificacionesServiceTest {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-11-28T20:00:00Z"), ZoneOffset.UTC);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EstadoNotificacionesService servicio = new EstadoNotificacionesService(jdbc, reloj);

    @Test
    @DisplayName("Suma correos y push por día, cuenta los fallos y arma el texto de cada uno")
    void resumen() {
        when(jdbc.queryForList(EstadoNotificacionesService.SQL_POR_DIA)).thenReturn(List.of(
                fila("dia", "2026-11-28", "canal", "EMAIL", "enviados", 5L, "fallidos", 1L),
                fila("dia", "2026-11-28", "canal", "PUSH", "enviados", 3L, "fallidos", 0L),
                fila("dia", "2026-11-23", "canal", "EMAIL", "enviados", 2L, "fallidos", 1L),
                fila("dia", "2026-11-23", "canal", "SMS", "enviados", 9L, "fallidos", 0L),
                fila("dia", "2026-10-01", "canal", "EMAIL", "enviados", 50L, "fallidos", 7L)));
        when(jdbc.queryForList(EstadoNotificacionesService.SQL_FALLOS)).thenReturn(List.of(
                fila("tipo", "RECORDATORIO_CITA", "canal", "EMAIL", "rol", "PACIENTE", "detalle", "SMTP 421",
                        "creado_en", Timestamp.from(Instant.parse("2026-11-28T14:00:00Z")), "reenviado", true),
                fila("tipo", "ALERTA_STRIKE", "canal", "EMAIL", "rol", "ODONTOLOGO", "detalle", null,
                        "creado_en", null, "reenviado", false)));
        when(jdbc.queryForObject(EstadoNotificacionesService.SQL_CONSTANCIAS, Long.class)).thenReturn(4L);

        var e = servicio.obtener();

        assertThat(e.ventanaDias()).isEqualTo(7);
        assertThat(e.correos()).isEqualTo(7);
        assertThat(e.push()).isEqualTo(3);
        assertThat(e.fallidos()).isEqualTo(2);
        assertThat(e.constancias()).isEqualTo(4);
        assertThat(e.porDia()).hasSize(7);
        assertThat(e.porDia().get(6)).isEqualTo(new EstadoNotificacionesService.DiaAvisos(
                Semana.mediodia("2026-11-28"), 5, 3));
        assertThat(e.porDia().get(1).correos()).isEqualTo(2);
        assertThat(e.fallos()).containsExactly(
                new EstadoNotificacionesService.Fallo("Correo «Recordatorio de cita» a un paciente", "SMTP 421",
                        "2026-11-28T14:00:00Z", true),
                new EstadoNotificacionesService.Fallo("Correo «Alerta de strike» a un odontólogo", "Sin detalle",
                        null, false));
        assertThat(e.dependencias()).isNull();
    }

    @Test
    @DisplayName("Sin envíos en la semana: todo en cero")
    void vacio() {
        when(jdbc.queryForList(EstadoNotificacionesService.SQL_POR_DIA)).thenReturn(List.of());
        when(jdbc.queryForList(EstadoNotificacionesService.SQL_FALLOS)).thenReturn(List.of());
        when(jdbc.queryForObject(EstadoNotificacionesService.SQL_CONSTANCIAS, Long.class)).thenReturn(null);

        var e = servicio.obtener();

        assertThat(e.correos()).isZero();
        assertThat(e.constancias()).isZero();
        assertThat(e.porDia()).allSatisfy(d -> assertThat(d.correos() + d.push()).isZero());
    }

    @Test
    @DisplayName("Texto de cada fallo según canal, tipo y a quién iba")
    void textos() {
        assertThat(EstadoNotificacionesService.que("PUSH", "AVISO_CANCELACION", "PACIENTE"))
                .isEqualTo("Push «Cita cancelada» a un paciente");
        assertThat(EstadoNotificacionesService.que("WHATSAPP", "OTP", "OTRO")).isEqualTo("WhatsApp «Código de verificación»");
        assertThat(EstadoNotificacionesService.que("SMS", "NUEVO", "PACIENTE")).isEqualTo("SMS «NUEVO» a un paciente");
    }
}
