package com.odontosystem.OdontoSystem.estado;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Secciones «Web y app» y «Notificaciones» del panel de estado. Las protege la misma cadena de seguridad que
 * {@code /api/estado} ({@link com.odontosystem.OdontoSystem.config.MetricasSecurityConfig}).
 */
@RestController
@RequestMapping(EstadoSistemaController.RUTA)
public class EstadoCanalesController {

    private final EstadoWebService web;
    private final EstadoNotificacionesService notificaciones;

    public EstadoCanalesController(EstadoWebService web, EstadoNotificacionesService notificaciones) {
        this.web = web;
        this.notificaciones = notificaciones;
    }

    @GetMapping("/web")
    public ResponseEntity<EstadoWebService.EstadoWeb> web() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(web.obtener());
    }

    @GetMapping("/notificaciones")
    public ResponseEntity<EstadoNotificacionesService.EstadoNotificaciones> notificaciones() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(notificaciones.obtener());
    }
}
