package com.odontosystem.OdontoSystem.estado;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Panel de estado del sistema (solo para el equipo). Lo consume la página /estado del portal web.
 * <p>
 * La protege {@link com.odontosystem.OdontoSystem.config.MetricasSecurityConfig} con el mismo usuario que usa Grafana
 * (METRICAS_USUARIO / METRICAS_PASSWORD): ni pacientes ni odontólogos pueden verlo, porque muestra datos internos.
 */
@RestController
public class EstadoSistemaController {

    public static final String RUTA = "/api/estado";

    private final EstadoSistemaService servicio;

    public EstadoSistemaController(EstadoSistemaService servicio) {
        this.servicio = servicio;
    }

    @GetMapping(RUTA)
    public ResponseEntity<EstadoSistemaService.Estado> estado() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(servicio.obtener());
    }
}
