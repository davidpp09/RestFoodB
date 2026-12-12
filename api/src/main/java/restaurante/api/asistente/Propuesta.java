package restaurante.api.asistente;

import restaurante.api.precio.CampoPrecio;

import java.time.Instant;
import java.util.List;

/**
 * Un cambio de precios ya calculado, esperando el botón Confirmar.
 * Guarda el precio ANTERIOR de cada platillo: al confirmar se compara con el
 * de la base y, si alguien lo cambió mientras tanto, no se aplica nada.
 */
public record Propuesta(String id, Long idUsuario, Instant creada, String titulo, CampoPrecio campo,
                        List<PlanificadorPrecios.Linea> lineas, List<String> avisos) {}
