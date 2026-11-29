package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static com.odontosystem.OdontoSystem.estado.EstadoSistemaServiceTest.fila;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Panel de estado, sección web: velocidad (p75), páginas más visitadas y errores agrupados. */
class EstadoWebServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EstadoWebService servicio = new EstadoWebService(jdbc);

    @Test
    @DisplayName("Arma la sección con los valores redondeados y la fecha del último error")
    void resumen() {
        when(jdbc.queryForList(EstadoWebService.SQL_VITALS)).thenReturn(List.of(
                fila("lcp", 1834.4, "inp", 120.6, "cls", 0.04249, "muestras", 318L)));
        when(jdbc.queryForList(EstadoWebService.SQL_PAGINAS)).thenReturn(List.of(
                fila("ruta", "/paciente/catalogo", "visitas", 412L, "carga", 1700.2),
                fila("ruta", "/", "visitas", 3L, "carga", null)));
        when(jdbc.queryForList(EstadoWebService.SQL_ERRORES)).thenReturn(List.of(
                fila("mensaje", "TypeError: x", "veces", 3L, "ruta", "/paciente/agendar", "navegador", "Chrome Android",
                        "ultimo", Timestamp.from(Instant.parse("2026-11-28T15:00:00Z")))));

        var e = servicio.obtener();

        assertThat(e.vitals()).isEqualTo(new EstadoWebService.Vitals(1834, 121, 0.042, 318));
        assertThat(e.paginas()).containsExactly(new EstadoWebService.Pagina("/paciente/catalogo", 412, 1700),
                new EstadoWebService.Pagina("/", 3, 0));
        assertThat(e.errores()).containsExactly(new EstadoWebService.ErrorWeb("TypeError: x", 3, "/paciente/agendar",
                "Chrome Android", "2026-11-28T15:00:00Z"));
        assertThat(e.versionesApp()).isEmpty();
    }

    @Test
    @DisplayName("Sin mediciones en la semana: vitals vacío y listas vacías")
    void sinDatos() {
        when(jdbc.queryForList(EstadoWebService.SQL_VITALS)).thenReturn(List.of(
                fila("lcp", null, "inp", null, "cls", null, "muestras", 0L)));
        when(jdbc.queryForList(EstadoWebService.SQL_PAGINAS)).thenReturn(List.of());
        when(jdbc.queryForList(EstadoWebService.SQL_ERRORES)).thenReturn(List.of());

        var e = servicio.obtener();

        assertThat(e.vitals()).isNull();
        assertThat(e.paginas()).isEmpty();
        assertThat(e.errores()).isEmpty();
    }

    @Test
    @DisplayName("Si solo se midió la carga, la reacción al clic y el desplazamiento quedan en 0")
    void soloCarga() {
        when(jdbc.queryForList(EstadoWebService.SQL_VITALS)).thenReturn(List.of(
                fila("lcp", 2000.0, "inp", null, "cls", null, "muestras", 2L)));
        when(jdbc.queryForList(EstadoWebService.SQL_PAGINAS)).thenReturn(List.of());
        when(jdbc.queryForList(EstadoWebService.SQL_ERRORES)).thenReturn(List.of(
                fila("mensaje", "Error", "veces", 1L, "ruta", "/", "navegador", "Edge", "ultimo", null)));

        var e = servicio.obtener();

        assertThat(e.vitals()).isEqualTo(new EstadoWebService.Vitals(2000, 0, 0, 2));
        assertThat(e.errores().get(0).ultimo()).isNull();
    }
}
