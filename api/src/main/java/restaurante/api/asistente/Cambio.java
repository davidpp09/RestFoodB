package restaurante.api.asistente;

import restaurante.api.precio.CampoPrecio;

import java.math.BigDecimal;
import java.util.List;

/**
 * Lo que una propuesta cambiaría si se confirma. Cada variante guarda también
 * cómo estaban las cosas al preparar la vista previa: al confirmar se compara
 * contra la base y, si algo cambió mientras tanto, no se aplica nada.
 */
public sealed interface Cambio {

    record Precios(CampoPrecio campo, List<PlanificadorPrecios.Linea> lineas) implements Cambio {}

    record AltaPlatillo(String nombre, Long idCategoria, String categoria,
                        BigDecimal comida, BigDecimal desayuno) implements Cambio {}

    enum AccionPlatillo { AGOTAR, DISPONIBLE, QUITAR, REACTIVAR }

    record EstadoPlatillo(Long idProducto, String nombre, String categoria, AccionPlatillo accion) implements Cambio {}

    /** Una mesa con la mesera que tenía en la vista previa (null = sin asignar). */
    record MesaAntes(Long idMesa, String numero, Long idAntes, String nombreAntes) {}

    record AsignarMesas(List<MesaAntes> mesas, Long idUsuario, String nombre) implements Cambio {}

    record CubrirTurno(Long de, String deNombre, Long a, String aNombre, List<MesaAntes> mesas) implements Cambio {}
}
