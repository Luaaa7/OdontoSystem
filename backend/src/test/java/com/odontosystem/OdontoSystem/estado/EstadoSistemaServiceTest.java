package com.odontosystem.OdontoSystem.estado;

import com.odontosystem.OdontoSystem.estado.EstadoSistemaService.Nivel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Panel de estado: umbrales del rendimiento (los mismos de Grafana) y datos de la versión desplegada. */
class EstadoSistemaServiceTest {

    private EstadoSistemaService conRendimiento(Double p95, double errores) {
        MuestreoRendimiento muestreo = mock(MuestreoRendimiento.class);
        when(muestreo.actual()).thenReturn(new MuestreoRendimiento.Rendimiento(30, p95, errores, 200, 300));
        return new EstadoSistemaService(null, null, null, muestreo, null, Clock.systemUTC(), Map.of());
    }

    @Test
    @DisplayName("p95 < 1 s y < 1 % de errores → OK")
    void ok() {
        assertThat(conRendimiento(741.0, 0).rendimiento().nivel()).isEqualTo(Nivel.OK);
    }

    @Test
    @DisplayName("p95 ≥ 1 s o errores ≥ 1 % → ALERTA")
    void alerta() {
        assertThat(conRendimiento(1360.0, 0).rendimiento().nivel()).isEqualTo(Nivel.ALERTA);
        assertThat(conRendimiento(300.0, 1.5).rendimiento().nivel()).isEqualTo(Nivel.ALERTA);
    }

    @Test
    @DisplayName("p95 ≥ 2 s o errores ≥ 5 % → CRITICO (lo mismo que dispara la alerta de Grafana)")
    void critico() {
        assertThat(conRendimiento(2100.0, 0).rendimiento().nivel()).isEqualTo(Nivel.CRITICO);
        assertThat(conRendimiento(300.0, 6).rendimiento().nivel()).isEqualTo(Nivel.CRITICO);
    }

    @Test
    @DisplayName("Sin tráfico en la ventana → SIN_DATOS, no cuenta como problema")
    void sinTrafico() {
        assertThat(conRendimiento(null, 0).rendimiento().nivel()).isEqualTo(Nivel.SIN_DATOS);
        assertThat(EstadoSistemaService.peor(List.of(Nivel.OK, Nivel.SIN_DATOS))).isEqualTo(Nivel.OK);
    }

    @Test
    @DisplayName("El estado general es el peor de todos")
    void peor() {
        assertThat(EstadoSistemaService.peor(List.of(Nivel.OK, Nivel.ALERTA))).isEqualTo(Nivel.ALERTA);
        assertThat(EstadoSistemaService.peor(List.of(Nivel.ALERTA, Nivel.CRITICO, Nivel.OK))).isEqualTo(Nivel.CRITICO);
    }

    @Test
    @DisplayName("Versión: commit corto de Railway, o 'local' si no se desplegó desde GitHub")
    void version() {
        MuestreoRendimiento muestreo = mock(MuestreoRendimiento.class);
        var enRailway = new EstadoSistemaService(null, null, null, muestreo, null, Clock.systemUTC(),
                Map.of("RAILWAY_GIT_COMMIT_SHA", "19c7caf0d3a1b2c4", "RAILWAY_GIT_BRANCH", "main",
                        "RAILWAY_GIT_COMMIT_MESSAGE", "docs(monitoreo): alertas"));
        assertThat(enRailway.version().commit()).isEqualTo("19c7caf");
        assertThat(enRailway.version().rama()).isEqualTo("main");

        var local = new EstadoSistemaService(null, null, null, muestreo, null, Clock.systemUTC(), Map.of());
        assertThat(local.version().commit()).isEqualTo("local");
    }
}
