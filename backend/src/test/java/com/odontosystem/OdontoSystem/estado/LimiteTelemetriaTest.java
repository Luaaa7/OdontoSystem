package com.odontosystem.OdontoSystem.estado;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** Freno de la telemetría: por IP y en total, con cuentas que se reinician cada minuto. */
class LimiteTelemetriaTest {

    private final AtomicLong ahora = new AtomicLong(Instant.parse("2026-11-29T20:00:00Z").toEpochMilli());
    private final Clock reloj = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zona) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(ahora.get());
        }
    };
    private final LimiteTelemetria limite = new LimiteTelemetria(reloj);

    @Test
    @DisplayName("Una IP puede mandar 20 por minuto; la siguiente se rechaza y al minuto vuelve a poder")
    void porIp() {
        for (int i = 0; i < LimiteTelemetria.POR_IP; i++) {
            assertThat(limite.permitir("1.1.1.1")).isTrue();
        }
        assertThat(limite.permitir("1.1.1.1")).isFalse();
        assertThat(limite.permitir("2.2.2.2")).isTrue();

        ahora.addAndGet(60_000);
        assertThat(limite.permitir("1.1.1.1")).isTrue();
    }

    @Test
    @DisplayName("Entre todas las IP hay un tope por minuto")
    void enTotal() {
        int aceptados = 0;
        for (int i = 0; i < LimiteTelemetria.EN_TOTAL + 50; i++) {
            if (limite.permitir("10.0.0." + (i % 200))) {
                aceptados++;
            }
        }
        assertThat(aceptados).isEqualTo(LimiteTelemetria.EN_TOTAL);
        assertThat(limite.permitir(null)).isFalse();
    }
}
