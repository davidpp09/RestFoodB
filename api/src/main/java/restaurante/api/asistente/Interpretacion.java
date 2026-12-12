package restaurante.api.asistente;

import java.util.List;

/**
 * Lo que devuelve el modelo: cero o más acciones y, a veces, un texto.
 * El texto solo se muestra cuando no hay acciones (para preguntar "¿cuál?" o
 * decir que algo no se puede); nunca se usa para mostrar cifras.
 */
public record Interpretacion(List<Accion> acciones, String texto, long tokensEntrada, long tokensSalida) {}
