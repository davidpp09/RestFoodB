package restaurante.api.asistente;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/**
 * Lo que dibuja la pantalla del asistente. Cada cifra que trae viene de la base
 * o de un cálculo en Java; ninguna sale del texto del modelo.
 * {@code paraVoz} es la frase que el celular lee en voz alta, también armada por código.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Tarjeta(Tipo tipo, String titulo, String mensaje, String paraVoz,
                      String propuestaId, List<PlanificadorPrecios.Linea> lineas, List<Detalle> detalles,
                      List<String> avisos, List<Opcion> opciones, List<PlatilloPrecio> platillos,
                      List<Cifra> cifras, Tabla tabla, Integer porcentaje) {

    public enum Tipo { PROPUESTA, ELEGIR, CONSULTA, REPORTE, SALDO, HECHO, TEXTO, ERROR }

    /** Una opción de "¿cuál?": cada una trae su propuesta lista para confirmar. */
    public record Opcion(String etiqueta, Tarjeta propuesta) {}

    public record PlatilloPrecio(Long id, String nombre, String categoria, BigDecimal comida, BigDecimal desayuno) {}

    /** Un renglón de una propuesta que no es de precios: "Mesa 5 · Ana → Lupe". */
    public record Detalle(String nombre, String detalle, String antes, String despues) {}

    /** Un número grande de un reporte, ya formateado: "Ventas" / "$184,320" / "+8% contra octubre". */
    public record Cifra(String etiqueta, String valor, String nota) {}

    /** Tabla ya formateada. La primera columna es texto; las demás, números alineados a la derecha. */
    public record Tabla(List<String> columnas, List<List<String>> filas) {}

    private static Tarjeta de(Tipo tipo, String titulo, String mensaje, String voz) {
        return new Tarjeta(tipo, titulo, mensaje, voz, null, null, null, null, null, null, null, null, null);
    }

    static Tarjeta propuesta(Propuesta p) {
        String voz = p.titulo() + ". ¿Confirmas?";
        List<PlanificadorPrecios.Linea> lineas = p.cambio() instanceof Cambio.Precios pr ? pr.lineas() : null;
        List<Detalle> detalles = lineas == null ? Detalles.de(p.cambio()) : null;
        return new Tarjeta(Tipo.PROPUESTA, p.titulo(), null, voz, p.id(), lineas, detalles, p.avisos(),
                null, null, null, null, null);
    }

    static Tarjeta elegir(String titulo, List<Opcion> opciones) {
        return new Tarjeta(Tipo.ELEGIR, titulo, null, titulo, null, null, null, null, opciones, null, null, null, null);
    }

    static Tarjeta consulta(String titulo, String mensaje, List<PlatilloPrecio> platillos) {
        return new Tarjeta(Tipo.CONSULTA, titulo, mensaje, mensaje, null, null, null, null, null, platillos, null, null, null);
    }

    static Tarjeta reporte(String titulo, String mensaje, String voz, List<Cifra> cifras, Tabla tabla) {
        return new Tarjeta(Tipo.REPORTE, titulo, mensaje, voz, null, null, null, null, null, null,
                cifras == null || cifras.isEmpty() ? null : cifras, tabla, null);
    }

    /** Solo porcentaje: el saldo nunca se muestra en dinero. */
    static Tarjeta saldo(SaldoAsistente.DatosSaldo saldo) {
        String frase = SaldoAsistente.frase(saldo);
        return new Tarjeta(Tipo.SALDO, "Saldo del asistente", frase, frase, null, null, null, null, null, null, null, null,
                saldo.porcentajeRestante());
    }

    static Tarjeta hecho(String mensaje) { return de(Tipo.HECHO, "Listo", mensaje, mensaje); }

    static Tarjeta texto(String mensaje) { return de(Tipo.TEXTO, null, mensaje, mensaje); }

    static Tarjeta error(String mensaje) { return de(Tipo.ERROR, "No se pudo", mensaje, mensaje); }
}
