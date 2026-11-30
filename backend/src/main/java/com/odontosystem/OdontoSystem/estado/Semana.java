package com.odontosystem.OdontoSystem.estado;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Utilidades compartidas por las secciones del panel de estado que resumen la última semana.
 * <p>
 * Las consultas SQL filtran los últimos 7 días de Lima escritos tal cual en cada consulta (sin armar texto).
 * Los días se cuentan en hora de Lima y se envían como el mediodía de ese día (ISO con zona): así el navegador
 * siempre muestra el mismo día, aunque convierta la hora.
 */
final class Semana {

    static final ZoneId ZONA = ZoneId.of("America/Lima");
    static final int DIAS = 7;

    private Semana() {
    }

    /** Los últimos 7 días (yyyy-MM-dd), del más antiguo a hoy. */
    static List<String> fechas(Clock clock) {
        LocalDate hoy = LocalDate.ofInstant(clock.instant(), ZONA);
        List<String> dias = new ArrayList<>();
        for (int i = DIAS - 1; i >= 0; i--) {
            dias.add(hoy.minusDays(i).toString());
        }
        return dias;
    }

    static String mediodia(String fecha) {
        return LocalDate.parse(fecha).atTime(12, 0).atZone(ZONA).toOffsetDateTime().toString();
    }

    static long numero(Object valor) {
        return valor instanceof Number n ? n.longValue() : 0L;
    }

    /** Las columnas timestamptz llegan como Timestamp u OffsetDateTime según el driver. */
    static Instant instante(Object valor) {
        if (valor instanceof Timestamp t) {
            return t.toInstant();
        }
        if (valor instanceof OffsetDateTime o) {
            return o.toInstant();
        }
        if (valor instanceof Instant i) {
            return i;
        }
        return null;
    }
}
