package com.odontosystem.OdontoSystem.estado;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.CountAtBucket;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Panel de estado: rendimiento de la API en los últimos minutos.
 * <p>
 * Micrometer guarda contadores acumulados desde que arrancó la app (peticiones, tiempo total y cuántas cayeron en cada
 * "cubeta" de tiempo: ≤ 10 ms, ≤ 50 ms, ≤ 1 s, ...). Para saber cómo va <b>ahora</b> se toma una foto de esos contadores
 * cada 30 s y se compara la foto actual con la de hace ~5 minutos: la diferencia son las peticiones de esa ventana.
 * Es el mismo cálculo que hace Grafana con {@code rate(...[5m])}, pero dentro del backend.
 * <p>
 * Solo cuenta {@code http.server.requests} de la API: se excluye {@code /actuator/**} (Grafana y Railway) y el propio
 * panel, para que mirar el estado no cambie el estado.
 */
@Component
public class MuestreoRendimiento {

    static final String METRICA = "http.server.requests";
    /** 11 fotos cada 30 s = ventana de 5 minutos. */
    static final int MAX_FOTOS = 11;

    /** Foto de los contadores en un instante. {@code cubetas}: límite en ms → peticiones acumuladas ≤ ese límite. */
    record Foto(long instanteMs, double peticiones, double errores5xx, double tiempoTotalMs, TreeMap<Double, Double> cubetas) {}

    /** Resultado de la ventana. {@code p95Ms} es null si no hubo tráfico. */
    public record Rendimiento(double peticionesPorMinuto, Double p95Ms, double porcentajeErrores, double promedioMs,
                              long ventanaSegundos) {}

    /** Un punto de la gráfica: lo que pasó entre una foto y la siguiente (30 s). */
    public record Punto(long instanteMs, Double p95Ms, double peticionesPorMinuto) {}

    private final MeterRegistry registro;
    private final Deque<Foto> historial = new ArrayDeque<>();

    public MuestreoRendimiento(MeterRegistry registro) {
        this.registro = registro;
    }

    @Scheduled(fixedRate = 30_000, initialDelay = 5_000)
    public synchronized void tomarFoto() {
        historial.addLast(foto(System.currentTimeMillis()));
        while (historial.size() > MAX_FOTOS) {
            historial.removeFirst();
        }
    }

    /** Compara la foto más antigua guardada con los contadores de este momento. */
    public synchronized Rendimiento actual() {
        Foto ahora = foto(System.currentTimeMillis());
        Foto base = historial.isEmpty() ? ahora : historial.peekFirst();
        return calcular(base, ahora);
    }

    /**
     * Historial para la gráfica del panel: un punto por cada par de fotos seguidas (cada 30 s), del más antiguo al más
     * reciente. Con 11 fotos salen 10 puntos, que cubren los mismos 5 minutos que {@link #actual()}.
     */
    public synchronized List<Punto> puntos() {
        List<Punto> puntos = new ArrayList<>();
        Foto anterior = null;
        for (Foto f : historial) {
            if (anterior != null) {
                Rendimiento r = calcular(anterior, f);
                puntos.add(new Punto(f.instanteMs(), r.p95Ms(), r.peticionesPorMinuto()));
            }
            anterior = f;
        }
        return puntos;
    }

    Foto foto(long instanteMs) {
        double peticiones = 0;
        double errores = 0;
        double tiempo = 0;
        TreeMap<Double, Double> cubetas = new TreeMap<>();
        for (Timer t : registro.find(METRICA).timers()) {
            String uri = t.getId().getTag("uri");
            if (uri != null && (uri.startsWith("/actuator") || uri.startsWith(EstadoSistemaController.RUTA))) {
                continue;
            }
            peticiones += t.count();
            tiempo += t.totalTime(TimeUnit.MILLISECONDS);
            String status = t.getId().getTag("status");
            if (status != null && status.startsWith("5")) {
                errores += t.count();
            }
            sumarCubetas(cubetas, t.takeSnapshot().histogramCounts(), t.count());
        }
        return new Foto(instanteMs, peticiones, errores, tiempo, cubetas);
    }

    /**
     * Suma las cubetas de un timer a la foto, siempre como acumuladas ("cuántas ≤ límite"). Según el registro, Micrometer
     * las entrega acumuladas (Prometheus) o por tramo; si vienen por tramo, se acumulan aquí.
     */
    static void sumarCubetas(TreeMap<Double, Double> destino, CountAtBucket[] cubetas, double total) {
        boolean acumuladas = cubetas.length > 0 && cubetas[cubetas.length - 1].count() >= 0.9 * total;
        for (int i = 1; acumuladas && i < cubetas.length; i++) {
            acumuladas = cubetas[i].count() >= cubetas[i - 1].count();
        }
        double corrido = 0;
        for (CountAtBucket c : cubetas) {
            corrido = acumuladas ? c.count() : corrido + c.count();
            destino.merge(c.bucket(TimeUnit.MILLISECONDS), corrido, Double::sum);
        }
    }

    /** Diferencia entre dos fotos. Static y sin estado para poder probarlo con números exactos. */
    static Rendimiento calcular(Foto base, Foto ahora) {
        double n = Math.max(0, ahora.peticiones() - base.peticiones());
        double errores = Math.max(0, ahora.errores5xx() - base.errores5xx());
        double tiempo = Math.max(0, ahora.tiempoTotalMs() - base.tiempoTotalMs());
        long segundos = Math.max(1, (ahora.instanteMs() - base.instanteMs()) / 1000);
        double porMinuto = n * 60.0 / segundos;
        if (n == 0) {
            return new Rendimiento(0, null, 0, 0, segundos);
        }
        return new Rendimiento(porMinuto, percentil(base.cubetas(), ahora.cubetas(), n, 0.95),
                errores * 100.0 / n, tiempo / n, segundos);
    }

    /**
     * Percentil a partir de cubetas acumuladas: busca la primera cubeta que alcanza el 95 % de las peticiones e
     * interpola dentro de ella (igual que {@code histogram_quantile} de Prometheus).
     */
    static Double percentil(TreeMap<Double, Double> antes, TreeMap<Double, Double> ahora, double total, double q) {
        double objetivo = q * total;
        double limiteAnterior = 0;
        double acumuladoAnterior = 0;
        for (Map.Entry<Double, Double> e : ahora.entrySet()) {
            double acumulado = Math.max(0, e.getValue() - antes.getOrDefault(e.getKey(), 0.0));
            if (acumulado >= objetivo) {
                double enCubeta = acumulado - acumuladoAnterior;
                double fraccion = enCubeta <= 0 ? 1 : (objetivo - acumuladoAnterior) / enCubeta;
                return limiteAnterior + fraccion * (e.getKey() - limiteAnterior);
            }
            limiteAnterior = e.getKey();
            acumuladoAnterior = acumulado;
        }
        // Más lento que la cubeta más alta: se informa ese límite como mínimo.
        return ahora.isEmpty() ? null : ahora.lastKey();
    }
}
