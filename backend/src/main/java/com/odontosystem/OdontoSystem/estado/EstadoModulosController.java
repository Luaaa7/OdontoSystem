package com.odontosystem.OdontoSystem.estado;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Secciones por módulo del panel de estado: verificación COP y chatbot. Las protege la misma cadena de seguridad
 * que {@code /api/estado} ({@link com.odontosystem.OdontoSystem.config.MetricasSecurityConfig}).
 */
@RestController
@RequestMapping(EstadoSistemaController.RUTA)
public class EstadoModulosController {

    private final EstadoCopService cop;
    private final EstadoChatbotService chatbot;

    public EstadoModulosController(EstadoCopService cop, EstadoChatbotService chatbot) {
        this.cop = cop;
        this.chatbot = chatbot;
    }

    @GetMapping("/cop")
    public ResponseEntity<EstadoCopService.EstadoCop> cop() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(cop.obtener());
    }

    /** Adelanta el siguiente intento de verificación de un odontólogo que quedó sin respuesta del COP. */
    @PostMapping("/cop/{odontologoId}/reintentar")
    public ResponseEntity<Void> reintentarCop(@PathVariable UUID odontologoId) {
        cop.reintentar(odontologoId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/chatbot")
    public ResponseEntity<EstadoChatbotService.EstadoChatbot> chatbot() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(chatbot.obtener());
    }
}
