package com.odontosystem.OdontoSystem.estado;

import com.odontosystem.OdontoSystem.service.ClienteFactiliza;
import com.odontosystem.OdontoSystem.service.VerificacionColegiaturaService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.odontosystem.OdontoSystem.estado.EstadoSistemaServiceTest.fila;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Panel de estado, sección COP: resumen de la semana, salud del scraper y verificaciones recientes. */
class EstadoCopServiceTest {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-11-28T20:00:00Z"), ZoneOffset.UTC);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ClienteFactiliza reniec = mock(ClienteFactiliza.class);
    private final VerificacionColegiaturaService verificacion = mock(VerificacionColegiaturaService.class);
    private final EstadoCopService servicio = new EstadoCopService(jdbc, reniec, verificacion, reloj);

    @Test
    @DisplayName("Resume la semana por día: verificados, no encontrados u observados y sin respuesta")
    void resumenDeLaSemana() {
        when(jdbc.queryForList(EstadoCopService.SQL_POR_DIA)).thenReturn(List.of(
                fila("dia", "2026-11-28", "resultado", "VERIFICADO", "total", 4L),
                fila("dia", "2026-11-28", "resultado", "ERROR", "total", 1L),
                fila("dia", "2026-11-27", "resultado", "RECHAZADO", "total", 1L),
                fila("dia", "2026-11-27", "resultado", "PENDIENTE", "total", 1L)));
        when(jdbc.queryForList(EstadoCopService.SQL_SEMANA)).thenReturn(List.of(fila("promedio", 1840.4, "reniec", 1L)));
        when(jdbc.queryForObject(eq(EstadoCopService.SQL_EN_ESPERA), eq(Long.class))).thenReturn(2L);
        when(reniec.configurado()).thenReturn(true);
        when(reniec.resumenConsumo()).thenReturn("37/100");

        var e = servicio.obtener();

        assertThat(e.ventanaDias()).isEqualTo(7);
        assertThat(e.consultas()).isEqualTo(7);
        assertThat(e.respondieron()).isEqualTo(6);
        assertThat(e.tiempoPromedioMs()).isEqualTo(1840L);
        assertThat(e.enEspera()).isEqualTo(2);
        assertThat(e.cupoReniec()).isEqualTo(new EstadoCopService.CupoReniec(37, 100));
        assertThat(e.porDia()).hasSize(7);
        var hoy = e.porDia().get(6);
        assertThat(hoy.verificado()).isEqualTo(4);
        assertThat(hoy.sinRespuesta()).isEqualTo(1);
        assertThat(e.porDia().get(5).noEncontrado()).isEqualTo(2);
        assertThat(e.salud().derivadosReniec()).isEqualTo(1);
        assertThat(e.recientes()).isEmpty();
    }

    @Test
    @DisplayName("Sin datos de la semana, sin cupo de RENIEC configurado y sin verificaciones: todo en cero")
    void sinDatos() {
        when(reniec.configurado()).thenReturn(false);

        var e = servicio.obtener();

        assertThat(e.consultas()).isZero();
        assertThat(e.tiempoPromedioMs()).isNull();
        assertThat(e.cupoReniec()).isNull();
        assertThat(e.enEspera()).isZero();
        assertThat(e.salud().paginaResponde()).isTrue();
        assertThat(e.salud().revisadoEn()).isNull();
    }

    @Test
    @DisplayName("Un cupo de RENIEC ilegible no rompe el panel")
    void cupoIlegible() {
        when(reniec.configurado()).thenReturn(true);
        when(reniec.resumenConsumo()).thenReturn("sin datos");
        assertThat(servicio.cupo()).isNull();
    }

    @Test
    @DisplayName("Verificaciones recientes: nombre y COP recortados, resultado del panel y si se puede reintentar")
    void recientes() {
        Timestamp cuando = Timestamp.from(Instant.parse("2026-11-28T18:40:00Z"));
        when(jdbc.queryForList(EstadoCopService.SQL_RECIENTES)).thenReturn(List.of(
                fila("odontologo_id", "a1", "ejecutado_en", cuando, "nombre_completo", "LUIS ALBERTO QUISPE MAMANI",
                        "numero_cop", "12343", "resultado", "ERROR", "detalle", "Error de red", "duracion_ms", 10_000,
                        "estado_perfil", "PENDIENTE"),
                fila("odontologo_id", "a2", "ejecutado_en", OffsetDateTime.parse("2026-11-27T10:00:00Z"),
                        "nombre_completo", "ana torres", "numero_cop", "01000", "resultado", "VERIFICADO",
                        "detalle", null, "duracion_ms", null, "estado_perfil", "VERIFICADO")));

        var e = servicio.obtener();

        var primera = e.recientes().get(0);
        assertThat(primera.odontologo()).isEqualTo("Luis Q.");
        assertThat(primera.cop()).isEqualTo("1•••3");
        assertThat(primera.resultado()).isEqualTo("SIN_RESPUESTA");
        assertThat(primera.reintentable()).isTrue();
        assertThat(primera.ejecutadoEn()).isEqualTo(cuando.toInstant());
        var segunda = e.recientes().get(1);
        assertThat(segunda.odontologo()).isEqualTo("Ana T.");
        assertThat(segunda.detalle()).isEmpty();
        assertThat(segunda.reintentable()).isFalse();
        // La salud sale de la última corrida: la página no respondió
        assertThat(e.salud().paginaResponde()).isFalse();
        assertThat(e.salud().tablaEncontrada()).isFalse();
        assertThat(e.salud().ultimoTiempoMs()).isEqualTo(10_000L);
    }

    @Test
    @DisplayName("Si la última corrida encontró la página cambiada: responde, pero ya no tiene la tabla")
    void saludPaginaCambio() {
        Map<String, Object> ultima = fila("resultado", "ERROR",
                "detalle", VerificacionColegiaturaService.DETALLE_PAGINA_CAMBIO, "duracion_ms", 900);
        var s = EstadoCopService.salud(ultima, 0);
        assertThat(s.paginaResponde()).isTrue();
        assertThat(s.tablaEncontrada()).isFalse();

        var bien = EstadoCopService.salud(fila("resultado", "VERIFICADO", "ejecutado_en", Instant.EPOCH), 2);
        assertThat(bien.paginaResponde()).isTrue();
        assertThat(bien.tablaEncontrada()).isTrue();
        assertThat(bien.revisadoEn()).isEqualTo(Instant.EPOCH);
        assertThat(bien.ultimoTiempoMs()).isNull();
    }

    @Test
    @DisplayName("Traduce los resultados de la base a los del panel")
    void resultados() {
        assertThat(EstadoCopService.resultadoPanel("VERIFICADO")).isEqualTo("VERIFICADO");
        assertThat(EstadoCopService.resultadoPanel("RECHAZADO")).isEqualTo("NO_ENCONTRADO");
        assertThat(EstadoCopService.resultadoPanel("ERROR")).isEqualTo("SIN_RESPUESTA");
        assertThat(EstadoCopService.resultadoPanel("PENDIENTE")).isEqualTo("OBSERVADO");
    }

    @Test
    @DisplayName("Nombres y COP cortos o vacíos")
    void recortes() {
        assertThat(EstadoCopService.nombreCorto(null)).isEqualTo("—");
        assertThat(EstadoCopService.nombreCorto("  ")).isEqualTo("—");
        assertThat(EstadoCopService.nombreCorto("PEDRO")).isEqualTo("Pedro");
        assertThat(EstadoCopService.copOculto("12")).isEqualTo("•••");
        assertThat(EstadoCopService.copOculto(null)).isEqualTo("•••");
    }

    @Test
    @DisplayName("Reintentar usa la misma regla que el botón del odontólogo")
    void reintentar() {
        UUID id = UUID.randomUUID();
        servicio.reintentar(id);
        verify(verificacion).reintentarAhora(id);
    }
}
