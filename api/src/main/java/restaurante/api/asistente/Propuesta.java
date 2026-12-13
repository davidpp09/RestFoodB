package restaurante.api.asistente;

import java.time.Instant;
import java.util.List;

/**
 * Un cambio ya calculado, esperando el botón Confirmar. Puede ser de precios,
 * de la carta o de mesas (ver {@link Cambio}); todos se confirman igual.
 */
public record Propuesta(String id, Long idUsuario, Instant creada, String titulo, Cambio cambio, List<String> avisos) {}
