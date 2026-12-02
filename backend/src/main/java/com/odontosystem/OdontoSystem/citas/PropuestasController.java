package com.odontosystem.OdontoSystem.citas;

import com.odontosystem.OdontoSystem.citas.CitaDtos.CitaResponse;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.AceptarPropuestaRequest;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaRequest;
import com.odontosystem.OdontoSystem.citas.PropuestaDtos.PropuestaResponse;
import com.odontosystem.OdontoSystem.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@Tag(name = "Propuestas de cambio de horario",
        description = "El odontólogo propone otro horario para una cita y el paciente acepta, elige otro o cancela")
@RestController
@RequiredArgsConstructor
public class PropuestasController {

    private final PropuestaReprogramacionService propuestas;

    @Operation(summary = "Proponer otro horario (odontólogo)",
            description = "Body: horarios (1 a 3 inicios exactos de /disponibilidad, mismo servicio) y mensaje opcional. "
                    + "La cita no cambia hasta que el paciente responda; tiene hasta 2 h antes de la cita (vence_en). "
                    + "409 si la cita no está pagada, ya tiene una propuesta pendiente, falta muy poco o un horario no está libre.")
    @PostMapping("/api/odontologos/yo/citas/{citaId}/propuesta")
    @ResponseStatus(HttpStatus.CREATED)
    public PropuestaResponse proponer(@AuthenticationPrincipal UsuarioPrincipal principal, @PathVariable UUID citaId,
                                      @Valid @RequestBody PropuestaRequest request) {
        return propuestas.proponer(principal.getUsuario().getId(), citaId, request);
    }

    @Operation(summary = "Mis propuestas esperando respuesta (odontólogo)",
            description = "Para marcar «Cambio propuesto» en la agenda.")
    @GetMapping("/api/odontologos/yo/propuestas")
    public List<PropuestaResponse> pendientesDelOdontologo(@AuthenticationPrincipal UsuarioPrincipal principal) {
        return propuestas.pendientesDelOdontologo(principal.getUsuario().getId());
    }

    @Operation(summary = "Cambios de horario que tengo que responder (paciente)")
    @GetMapping("/api/citas/mias/propuestas")
    public List<PropuestaResponse> pendientesDelPaciente(@AuthenticationPrincipal UsuarioPrincipal principal) {
        return propuestas.pendientesDelPaciente(principal.getUsuario().getId());
    }

    @Operation(summary = "Aceptar el cambio (paciente)",
            description = "Body: inicio = uno de los horarios propuestos u otro turno libre de /disponibilidad. "
                    + "Devuelve la cita nueva (201) con el depósito ya pagado. Si el horario no estaba en la propuesta, "
                    + "queda PENDIENTE_CONFIRMACION para que el odontólogo lo confirme. No cuenta como reprogramación del paciente.")
    @PostMapping("/api/citas/{citaId}/propuesta/aceptar")
    @ResponseStatus(HttpStatus.CREATED)
    public CitaResponse aceptar(@AuthenticationPrincipal UsuarioPrincipal principal, @PathVariable UUID citaId,
                                @Valid @RequestBody AceptarPropuestaRequest request) {
        return propuestas.aceptar(principal.getUsuario().getId(), citaId, request.inicio());
    }

    @Operation(summary = "No aceptar el cambio y cancelar (paciente)",
            description = "La cita se cancela como si la cancelara el odontólogo: devolución completa del depósito y sin strike.")
    @PostMapping("/api/citas/{citaId}/propuesta/rechazar")
    public CitaResponse rechazar(@AuthenticationPrincipal UsuarioPrincipal principal, @PathVariable UUID citaId) {
        return propuestas.rechazar(principal.getUsuario().getId(), citaId);
    }
}
