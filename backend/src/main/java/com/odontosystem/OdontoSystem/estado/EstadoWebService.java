package com.odontosystem.OdontoSystem.estado;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Panel de estado, sección «Web y app»: cómo les va a los usuarios en su navegador durante los últimos 7 días.
 * <ul>
 *   <li>Velocidad: el percentil 75 de lo medido (lo que recomienda Google: 3 de cada 4 visitas fueron así o mejor).</li>
 *   <li>Páginas: las más visitadas y cuánto tardaron en verse (también p75).</li>
 *   <li>Errores: los de JavaScript agrupados por mensaje, con la ruta y el navegador de la última vez.</li>
 *   <li>Versiones de la app: cuántos celulares abrieron la app en los últimos 30 días, por versión. La «actual» es
 *       {@code APP_VERSION_ACTUAL} (Railway) o, si está vacía, la más alta que se vio.</li>
 * </ul>
 * Los datos los mandan la web y la app a {@code POST /api/public/telemetria} ({@link TelemetriaWebService}).
 */
@Service
public class EstadoWebService {

    public record Vitals(long lcpMs, long inpMs, double cls, long muestras) {}

    public record Pagina(String ruta, long visitas, long cargaMs) {}

    public record ErrorWeb(String mensaje, long veces, String ruta, String navegador, String ultimo) {}

    public record VersionApp(String version, long celulares, boolean actual) {}

    public record EstadoWeb(Vitals vitals, List<Pagina> paginas, List<ErrorWeb> errores, List<VersionApp> versionesApp) {}

    static final String SQL_VITALS = """
            SELECT percentile_cont(0.75) WITHIN GROUP (ORDER BY lcp_ms) AS lcp,
                   percentile_cont(0.75) WITHIN GROUP (ORDER BY inp_ms) AS inp,
                   percentile_cont(0.75) WITHIN GROUP (ORDER BY cls) AS cls,
                   count(*) AS muestras
            FROM web_vitals
            WHERE creado_en >= now() - interval '7 days'
            """;

    static final String SQL_PAGINAS = """
            SELECT ruta, count(*) AS visitas, percentile_cont(0.75) WITHIN GROUP (ORDER BY lcp_ms) AS carga
            FROM web_vitals
            WHERE creado_en >= now() - interval '7 days'
            GROUP BY ruta
            ORDER BY visitas DESC, ruta
            LIMIT 8
            """;

    static final String SQL_ERRORES = """
            SELECT mensaje, count(*) AS veces,
                   (array_agg(ruta ORDER BY creado_en DESC))[1] AS ruta,
                   (array_agg(navegador ORDER BY creado_en DESC))[1] AS navegador,
                   max(creado_en) AS ultimo
            FROM errores_web
            WHERE creado_en >= now() - interval '7 days'
            GROUP BY mensaje
            ORDER BY veces DESC, ultimo DESC
            LIMIT 10
            """;

    static final String SQL_VERSIONES = """
            SELECT version, count(*) AS celulares
            FROM app_versiones
            WHERE visto_en >= now() - interval '30 days'
            GROUP BY version
            """;

    private final JdbcTemplate jdbc;
    private final String versionActual;

    public EstadoWebService(JdbcTemplate jdbc, @Value("${app.estado.version-app-actual:}") String versionActual) {
        this.jdbc = jdbc;
        this.versionActual = versionActual == null ? "" : versionActual.strip();
    }

    public EstadoWeb obtener() {
        List<Pagina> paginas = jdbc.queryForList(SQL_PAGINAS).stream()
                .map(f -> new Pagina(String.valueOf(f.get("ruta")), Semana.numero(f.get("visitas")),
                        redondeo(f.get("carga"))))
                .toList();
        List<ErrorWeb> errores = jdbc.queryForList(SQL_ERRORES).stream()
                .map(f -> {
                    Instant ultimo = Semana.instante(f.get("ultimo"));
                    return new ErrorWeb(String.valueOf(f.get("mensaje")), Semana.numero(f.get("veces")),
                            String.valueOf(f.get("ruta")), String.valueOf(f.get("navegador")),
                            ultimo == null ? null : ultimo.toString());
                })
                .toList();
        return new EstadoWeb(vitals(), paginas, errores, versionesApp());
    }

    /** De la más nueva a la más vieja; marca como actual la publicada (o la más alta si no se configuró). */
    private List<VersionApp> versionesApp() {
        List<Map.Entry<String, Long>> filas = jdbc.queryForList(SQL_VERSIONES).stream()
                .map(f -> Map.entry(String.valueOf(f.get("version")), Semana.numero(f.get("celulares"))))
                .sorted((a, b) -> compararVersiones(b.getKey(), a.getKey()))
                .toList();
        if (filas.isEmpty()) {
            return List.of();
        }
        String actual = versionActual.isEmpty() ? filas.get(0).getKey() : versionActual;
        return filas.stream()
                .map(f -> new VersionApp(f.getKey(), f.getValue(), compararVersiones(f.getKey(), actual) >= 0))
                .toList();
    }

    /** «1.10» es mayor que «1.9»: se compara número por número, no como texto. */
    static int compararVersiones(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? entero(x[i]) : 0;
            int q = i < y.length ? entero(y[i]) : 0;
            if (p != q) {
                return Integer.compare(p, q);
            }
        }
        return 0;
    }

    private static int entero(String parte) {
        try {
            return Integer.parseInt(parte);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** null si en la semana no llegó ninguna medición de cuánto tarda en verse la página. */
    private Vitals vitals() {
        List<Map<String, Object>> filas = jdbc.queryForList(SQL_VITALS);
        if (filas.isEmpty() || filas.get(0).get("lcp") == null) {
            return null;
        }
        Map<String, Object> f = filas.get(0);
        double cls = f.get("cls") instanceof Number n ? Math.round(n.doubleValue() * 1000) / 1000.0 : 0;
        return new Vitals(redondeo(f.get("lcp")), redondeo(f.get("inp")), cls, Semana.numero(f.get("muestras")));
    }

    private static long redondeo(Object valor) {
        return valor instanceof Number n ? Math.round(n.doubleValue()) : 0L;
    }
}
