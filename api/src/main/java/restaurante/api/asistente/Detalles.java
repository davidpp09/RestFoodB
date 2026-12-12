package restaurante.api.asistente;

import java.math.BigDecimal;
import java.util.List;

/** Convierte un {@link Cambio} que no es de precios en renglones para la vista previa. */
final class Detalles {

    private Detalles() {}

    static final String SIN_ASIGNAR = "sin asignar";

    static List<Tarjeta.Detalle> de(Cambio cambio) {
        if (cambio instanceof Cambio.AltaPlatillo a) {
            return List.of(
                    new Tarjeta.Detalle(a.nombre(), a.categoria(), null, "nuevo"),
                    new Tarjeta.Detalle("Precio de comida", null, null, dinero(a.comida())),
                    new Tarjeta.Detalle("Precio de desayuno", null, null, dinero(a.desayuno())));
        }
        if (cambio instanceof Cambio.EstadoPlatillo e) {
            return List.of(new Tarjeta.Detalle(e.nombre(), e.categoria(), antes(e.accion()), despues(e.accion())));
        }
        if (cambio instanceof Cambio.AsignarMesas m) {
            return m.mesas().stream()
                    .map(x -> new Tarjeta.Detalle("Mesa " + x.numero(), null, nombre(x.nombreAntes()), nombre(m.nombre())))
                    .toList();
        }
        if (cambio instanceof Cambio.CubrirTurno t) {
            return t.mesas().stream()
                    .map(x -> new Tarjeta.Detalle("Mesa " + x.numero(), null, t.deNombre(), t.aNombre()))
                    .toList();
        }
        return List.of(); // Precios: se muestran con sus propias líneas
    }

    static String antes(Cambio.AccionPlatillo accion) {
        return switch (accion) {
            case AGOTAR, QUITAR -> "en la carta";
            case DISPONIBLE -> "agotado";
            case REACTIVAR -> "quitado";
        };
    }

    static String despues(Cambio.AccionPlatillo accion) {
        return switch (accion) {
            case AGOTAR -> "agotado";
            case DISPONIBLE, REACTIVAR -> "en la carta";
            case QUITAR -> "quitado";
        };
    }

    static String nombre(String n) { return n == null ? SIN_ASIGNAR : n; }

    static String dinero(BigDecimal v) { return v == null ? "sin precio" : "$" + PlanificadorPrecios.plano(v); }
}
