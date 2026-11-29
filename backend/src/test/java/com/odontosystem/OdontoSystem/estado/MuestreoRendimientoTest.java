package com.odontosystem.OdontoSystem.estado;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.CountAtBucket;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Panel de estado: el cálculo de la ventana de 5 minutos con números exactos. */
class MuestreoRendimientoTest {

    private static TreeMap<Double, Double> cubetas(double... limiteYCantidad) {
        TreeMap<Double, Double> m = new TreeMap<>();
        for (int i = 0; i < limiteYCantidad.length; i += 2) {
            m.put(limiteYCantidad[i], limiteYCantidad[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("100 peticiones en 5 min: 20 por minuto, p95 en la cubeta de 1 s y 2 % de errores")
    void ventanaConTrafico() {
        var base = new MuestreoRendimiento.Foto(0, 100, 1, 10_000,
                cubetas(100, 50, 500, 90, 1000, 100, 2000, 100));
        var ahora = new MuestreoRendimiento.Foto(300_000, 200, 3, 40_000,
                cubetas(100, 110, 500, 180, 1000, 195, 2000, 200));

        var r = MuestreoRendimiento.calcular(base, ahora);

        assertThat(r.peticionesPorMinuto()).isCloseTo(20.0, within(0.001));
        // En la ventana: 60 ≤ 100 ms, 90 ≤ 500 ms, 95 ≤ 1 s → el 95 % se alcanza justo en 1 s.
        assertThat(r.p95Ms()).isCloseTo(1000.0, within(0.001));
        assertThat(r.porcentajeErrores()).isCloseTo(2.0, within(0.001));
        assertThat(r.promedioMs()).isCloseTo(300.0, within(0.001));
        assertThat(r.ventanaSegundos()).isEqualTo(300);
    }

    @Test
    @DisplayName("El p95 se interpola dentro de la cubeta, como histogram_quantile")
    void interpola() {
        // 100 peticiones: 80 ≤ 100 ms y 20 entre 100 y 200 ms. El 95 está en el 75 % de esa cubeta → 175 ms.
        Double p95 = MuestreoRendimiento.percentil(new TreeMap<>(), cubetas(100, 80, 200, 100), 100, 0.95);
        assertThat(p95).isCloseTo(175.0, within(0.001));
    }

    @Test
    @DisplayName("Sin peticiones en la ventana: p95 vacío y 0 errores")
    void sinTrafico() {
        var foto = new MuestreoRendimiento.Foto(0, 50, 0, 1000, cubetas(100, 50));
        var r = MuestreoRendimiento.calcular(foto, new MuestreoRendimiento.Foto(60_000, 50, 0, 1000, cubetas(100, 50)));
        assertThat(r.p95Ms()).isNull();
        assertThat(r.porcentajeErrores()).isZero();
    }

    @Test
    @DisplayName("No cuenta /actuator ni el propio panel: mirar el estado no cambia el estado")
    void excluyeMonitoreo() {
        SimpleMeterRegistry registro = new SimpleMeterRegistry();
        Timer.builder(MuestreoRendimiento.METRICA).tag("uri", "/api/citas").tag("status", "500").register(registro)
                .record(Duration.ofMillis(10));
        Timer.builder(MuestreoRendimiento.METRICA).tag("uri", "/api/citas").tag("status", "200").register(registro)
                .record(Duration.ofMillis(10));
        Timer.builder(MuestreoRendimiento.METRICA).tag("uri", "/actuator/prometheus").tag("status", "200")
                .register(registro).record(Duration.ofMillis(10));
        Timer.builder(MuestreoRendimiento.METRICA).tag("uri", EstadoSistemaController.RUTA).tag("status", "200")
                .register(registro).record(Duration.ofMillis(10));

        var foto = new MuestreoRendimiento(registro).foto(0);

        assertThat(foto.peticiones()).isEqualTo(2);
        assertThat(foto.errores5xx()).isEqualTo(1);
    }

    @Test
    @DisplayName("Las cubetas se leen igual si Micrometer las da acumuladas o por tramo")
    void formatosDeCubetas() {
        double ms = 1_000_000; // Micrometer guarda los límites de un timer en nanosegundos
        CountAtBucket[] acumuladas = {new CountAtBucket(100 * ms, 6), new CountAtBucket(500 * ms, 9), new CountAtBucket(1000 * ms, 10)};
        CountAtBucket[] porTramo = {new CountAtBucket(100 * ms, 6), new CountAtBucket(500 * ms, 3), new CountAtBucket(1000 * ms, 1)};

        TreeMap<Double, Double> a = new TreeMap<>();
        TreeMap<Double, Double> b = new TreeMap<>();
        MuestreoRendimiento.sumarCubetas(a, acumuladas, 10);
        MuestreoRendimiento.sumarCubetas(b, porTramo, 10);

        assertThat(a).isEqualTo(cubetas(100, 6, 500, 9, 1000, 10));
        assertThat(b).isEqualTo(a);
    }

    @Test
    @DisplayName("Guarda como máximo 11 fotos y compara la más antigua con el momento actual")
    void fotosYVentana() {
        SimpleMeterRegistry registro = new SimpleMeterRegistry();
        Timer citas = Timer.builder(MuestreoRendimiento.METRICA).tag("uri", "/api/citas").tag("status", "200")
                .register(registro);
        var muestreo = new MuestreoRendimiento(registro);

        assertThat(muestreo.actual().peticionesPorMinuto()).isZero(); // sin fotos todavía
        muestreo.tomarFoto();
        citas.record(Duration.ofMillis(20));
        citas.record(Duration.ofMillis(40));
        for (int i = 0; i < MuestreoRendimiento.MAX_FOTOS + 3; i++) {
            muestreo.tomarFoto();
        }

        // La foto más antigua guardada ya incluye las 2 peticiones: la ventana no las vuelve a contar.
        assertThat(muestreo.actual().p95Ms()).isNull();
    }

    @Test
    @DisplayName("Más lento que la cubeta más alta: informa ese límite")
    void masLentoQueTodo() {
        Double p95 = MuestreoRendimiento.percentil(new TreeMap<>(), cubetas(100, 10, 200, 20), 100, 0.95);
        assertThat(p95).isEqualTo(200.0);
        assertThat(MuestreoRendimiento.percentil(new TreeMap<>(), new TreeMap<>(), 10, 0.95)).isNull();
    }

    @Test
    @DisplayName("El historial tiene un punto por cada par de fotos seguidas, del más antiguo al más reciente")
    void puntosDelHistorial() {
        SimpleMeterRegistry registro = new SimpleMeterRegistry();
        Timer citas = Timer.builder(MuestreoRendimiento.METRICA).tag("uri", "/api/citas").tag("status", "200")
                .register(registro);
        var muestreo = new MuestreoRendimiento(registro);

        assertThat(muestreo.puntos()).isEmpty(); // sin fotos
        muestreo.tomarFoto();
        assertThat(muestreo.puntos()).isEmpty(); // con una foto todavía no hay con qué comparar

        citas.record(Duration.ofMillis(20));
        muestreo.tomarFoto();
        muestreo.tomarFoto();

        var puntos = muestreo.puntos();
        assertThat(puntos).hasSize(2);
        assertThat(puntos.get(0).peticionesPorMinuto()).isPositive(); // la petición cae entre la 1.ª y la 2.ª foto
        assertThat(puntos.get(1).peticionesPorMinuto()).isZero(); // entre la 2.ª y la 3.ª no hubo tráfico
        assertThat(puntos.get(1).p95Ms()).isNull();
        assertThat(puntos.get(1).instanteMs()).isGreaterThanOrEqualTo(puntos.get(0).instanteMs());
    }
}
