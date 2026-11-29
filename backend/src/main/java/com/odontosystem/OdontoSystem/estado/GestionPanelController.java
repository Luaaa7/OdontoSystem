package com.odontosystem.OdontoSystem.estado;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Gestión desde el panel de estado (solo el equipo, misma seguridad que {@code /api/estado}):
 * avisos para los usuarios, notas de caídas, umbrales y mensajes del chatbot revisados.
 */
@RestController
@RequestMapping(EstadoSistemaController.RUTA)
public class GestionPanelController {

    private final GestionPanelService gestion;

    public GestionPanelController(GestionPanelService gestion) {
        this.gestion = gestion;
    }

    @GetMapping("/avisos")
    public ResponseEntity<List<GestionPanelService.Aviso>> avisos() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(gestion.avisos());
    }

    @PostMapping("/avisos")
    public ResponseEntity<GestionPanelService.Aviso> crear(@RequestBody GestionPanelService.AvisoDatos datos) {
        return ResponseEntity.status(HttpStatus.CREATED).body(gestion.crear(datos));
    }

    @PutMapping("/avisos/{id}")
    public GestionPanelService.Aviso editar(@PathVariable long id, @RequestBody GestionPanelService.AvisoDatos datos) {
        return gestion.editar(id, datos);
    }

    @DeleteMapping("/avisos/{id}")
    public ResponseEntity<Void> borrar(@PathVariable long id) {
        gestion.borrar(id);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/notas")
    public ResponseEntity<Void> guardarNota(@RequestBody GestionPanelService.Nota nota) {
        gestion.guardarNota(nota);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/notas")
    public ResponseEntity<Void> borrarNota(@RequestParam String monitor, @RequestParam String inicio) {
        gestion.borrarNota(monitor, inicio);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/umbrales")
    public GestionPanelService.Umbrales umbrales() {
        return gestion.umbrales();
    }

    @PutMapping("/umbrales")
    public GestionPanelService.Umbrales guardarUmbrales(@RequestBody GestionPanelService.Umbrales umbrales) {
        return gestion.guardarUmbrales(umbrales);
    }

    @PutMapping("/chatbot/no-entendidos")
    public ResponseEntity<Void> marcarRevisado(@RequestBody GestionPanelService.Revision revision) {
        gestion.marcarRevisado(revision);
        return ResponseEntity.noContent().build();
    }
}
