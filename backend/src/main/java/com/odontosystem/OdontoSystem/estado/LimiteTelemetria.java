package com.odontosystem.OdontoSystem.estado;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/**
 * Freno para el endpoint público de telemetría: nadie puede llenar las tablas mandando mediciones falsas.
 * <ul>
 *   <li>Cada IP puede mandar hasta {@value #POR_IP} mediciones o errores por minuto (una visita normal manda 1 o 2).</li>
 *   <li>Entre todas, hasta {@value #EN_TOTAL} por minuto: suficiente para el piloto y un tope si alguien usa muchas IP.</li>
 * </ul>
 * Las cuentas viven en memoria y se reinician cada minuto; si hay varias instancias del backend, cada una cuenta aparte.
 */
@Component
public class LimiteTelemetria {

    static final int POR_IP = 20;
    static final int EN_TOTAL = 600;
    private static final long MINUTO_MS = 60_000L;

    private final Clock clock;
    private final Map<String, Integer> porIp = new HashMap<>();
    private long minuto = -1;
    private int total;

    public LimiteTelemetria(Clock clock) {
        this.clock = clock;
    }

    /** true si se acepta un evento más de esta IP en el minuto actual. */
    public synchronized boolean permitir(String ip) {
        long ahora = clock.millis() / MINUTO_MS;
        if (ahora != minuto) {
            minuto = ahora;
            total = 0;
            porIp.clear();
        }
        String clave = ip == null ? "?" : ip;
        int deEstaIp = porIp.getOrDefault(clave, 0);
        if (total >= EN_TOTAL || deEstaIp >= POR_IP) {
            return false;
        }
        porIp.put(clave, deEstaIp + 1);
        total++;
        return true;
    }
}
