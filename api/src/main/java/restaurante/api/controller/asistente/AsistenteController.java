package restaurante.api.controller.asistente;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import restaurante.api.asistente.AsistenteService;
import restaurante.api.asistente.DatosMensajeAsistente;
import restaurante.api.asistente.DatosRespuestaAsistente;
import restaurante.api.asistente.SaldoAsistente;
import restaurante.api.asistente.Tarjeta;
import restaurante.api.usuario.Usuario;

/**
 * Asistente de voz. Solo ADMIN y DEV: lo decide el servidor, no el frontend.
 *
 * Ojo con Caddy: este prefijo necesita su propio `handle /asistente/*` en el
 * Caddyfile, y la página del frontend NO puede llamarse /asistente/... o
 * chocaría con la API (mismo caso que /admin/corte-dia vs /admin/reportes).
 */
@RestController
@RequestMapping("/asistente")
@PreAuthorize("hasAnyRole('ADMIN', 'DEV')")
public class AsistenteController {

    @Autowired private AsistenteService service;
    @Autowired private SaldoAsistente saldo;

    /** Para la barra de saldo. Solo porcentaje y nivel, sin dinero. */
    @GetMapping("/saldo")
    public SaldoAsistente.DatosSaldo saldo() {
        return saldo.saldo();
    }

    @PostMapping("/mensaje")
    public DatosRespuestaAsistente mensaje(@RequestBody @Valid DatosMensajeAsistente datos,
                                           @AuthenticationPrincipal Usuario usuario) {
        return service.mensaje(datos.texto().trim(), usuario);
    }

    @PostMapping("/propuestas/{id}/confirmar")
    public Tarjeta confirmar(@PathVariable String id, @AuthenticationPrincipal Usuario usuario) {
        return service.confirmar(id, usuario);
    }

    @DeleteMapping("/propuestas/{id}")
    public ResponseEntity<Void> cancelar(@PathVariable String id, @AuthenticationPrincipal Usuario usuario) {
        service.cancelar(id, usuario);
        return ResponseEntity.noContent().build();
    }
}
