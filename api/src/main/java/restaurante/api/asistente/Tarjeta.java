package restaurante.api.asistente;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.List;

/**
 * Lo que dibuja la pantalla del asistente. Cada cifra que trae viene de la base
 * o de {@link PlanificadorPrecios}; ninguna sale del texto del modelo.
 * {@code paraVoz} es la frase que el celular lee en voz alta, también armada por código.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Tarjeta(Tipo tipo, String titulo, String mensaje, String paraVoz,
                      String propuestaId, List<PlanificadorPrecios.Linea> lineas, List<String> avisos,
                      List<Opcion> opciones, List<PlatilloPrecio> platillos, Integer porcentaje) {

    public enum Tipo { PROPUESTA, ELEGIR, CONSULTA, SALDO, HECHO, TEXTO, ERROR }

    /** Una opción de "¿cuál?": cada una trae su propuesta lista para confirmar. */
    public record Opcion(String etiqueta, Tarjeta propuesta) {}

    public record PlatilloPrecio(Long id, String nombre, String categoria, BigDecimal comida, BigDecimal desayuno) {}

    static Tarjeta propuesta(Propuesta p) {
        int n = p.lineas().size();
        String voz = p.titulo() + ": " + n + (n == 1 ? " platillo" : " platillos") + ". ¿Confirmas?";
        return new Tarjeta(Tipo.PROPUESTA, p.titulo(), null, voz, p.id(), p.lineas(), p.avisos(), null, null, null);
    }

    static Tarjeta elegir(String titulo, List<Opcion> opciones) {
        return new Tarjeta(Tipo.ELEGIR, titulo, null, titulo, null, null, null, opciones, null, null);
    }

    static Tarjeta consulta(String titulo, String mensaje, List<PlatilloPrecio> platillos) {
        return new Tarjeta(Tipo.CONSULTA, titulo, mensaje, mensaje, null, null, null, null, platillos, null);
    }

    /** Solo porcentaje: el saldo nunca se muestra en dinero. */
    static Tarjeta saldo(SaldoAsistente.DatosSaldo saldo) {
        String frase = SaldoAsistente.frase(saldo);
        return new Tarjeta(Tipo.SALDO, "Saldo del asistente", frase, frase, null, null, null, null, null, saldo.porcentajeRestante());
    }

    static Tarjeta hecho(String mensaje) { return new Tarjeta(Tipo.HECHO, "Listo", mensaje, mensaje, null, null, null, null, null, null); }

    static Tarjeta texto(String mensaje) { return new Tarjeta(Tipo.TEXTO, null, mensaje, mensaje, null, null, null, null, null, null); }

    static Tarjeta error(String mensaje) { return new Tarjeta(Tipo.ERROR, "No se pudo", mensaje, mensaje, null, null, null, null, null, null); }
}
