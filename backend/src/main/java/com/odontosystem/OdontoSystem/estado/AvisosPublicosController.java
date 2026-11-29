package com.odontosystem.OdontoSystem.estado;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Avisos vigentes que publica el equipo desde el panel de estado. Es público (lo leen la web y la app antes de
 * iniciar sesión) y solo devuelve título, mensaje, tipo y hasta cuándo: nada de quién lo creó.
 * <p>{@code GET /api/public/avisos?canal=web|app}</p>
 */
@RestController
public class AvisosPublicosController {

    private final GestionPanelService gestion;

    public AvisosPublicosController(GestionPanelService gestion) {
        this.gestion = gestion;
    }

    @GetMapping("/api/public/avisos")
    public ResponseEntity<List<GestionPanelService.AvisoPublico>> activos(
            @RequestParam(defaultValue = "web") String canal) {
        GestionPanelService.Canal c = "app".equals(canal.toLowerCase(Locale.ROOT))
                ? GestionPanelService.Canal.APP : GestionPanelService.Canal.WEB;
        // Un minuto de caché basta: un aviso urgente aparece casi de inmediato y no se consulta la base en cada página.
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic())
                .body(gestion.activos(c));
    }
}
