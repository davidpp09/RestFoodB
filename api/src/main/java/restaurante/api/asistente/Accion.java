package restaurante.api.asistente;

import java.util.Map;

/** Una herramienta que eligió el modelo, con los parámetros tal como los mandó. */
public record Accion(String herramienta, Map<String, Object> parametros) {}
