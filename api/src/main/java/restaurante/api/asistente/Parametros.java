package restaurante.api.asistente;

import restaurante.api.infra.errores.ValidacionException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Lectura de los parámetros que mandó el modelo. El esquema estricto ya obliga
 * los tipos; esto es la segunda barrera: nada llega al negocio sin revisarse.
 */
final class Parametros {

    private Parametros() {}

    static String texto(Map<String, Object> p, String clave) {
        Object v = p.get(clave);
        if (v == null) return null;
        if (!(v instanceof String s)) throw invalido(clave);
        return s.isBlank() ? null : s.trim();
    }

    static BigDecimal numero(Map<String, Object> p, String clave) {
        Object v = p.get(clave);
        if (v == null) return null;
        if (!(v instanceof Number n)) throw invalido(clave);
        var valor = new BigDecimal(n.toString());
        if (valor.signum() < 0) throw invalido(clave);
        return valor;
    }

    static Integer entero(Map<String, Object> p, String clave) {
        var n = numero(p, clave);
        if (n == null) return null;
        try { return n.intValueExact(); } catch (ArithmeticException e) { throw invalido(clave); }
    }

    static String opcion(Map<String, Object> p, String clave, String... validas) {
        Object v = p.get(clave);
        if (v instanceof String s && Arrays.asList(validas).contains(s)) return s;
        throw invalido(clave);
    }

    static <E extends Enum<E>> E opcion(Map<String, Object> p, String clave, Class<E> tipo) {
        Object v = p.get(clave);
        if (v instanceof String s) {
            try { return Enum.valueOf(tipo, s); } catch (IllegalArgumentException ignorada) { /* cae abajo */ }
        }
        throw invalido(clave);
    }

    static LocalDate fecha(Map<String, Object> p, String clave) {
        var t = texto(p, clave);
        if (t == null) return null;
        try { return LocalDate.parse(t); } catch (DateTimeParseException e) { throw invalido(clave); }
    }

    static List<String> textos(Map<String, Object> p, String clave) {
        Object v = p.get(clave);
        if (v == null) return List.of();
        if (!(v instanceof List<?> lista) || !lista.stream().allMatch(x -> x instanceof String)) throw invalido(clave);
        return lista.stream().map(x -> ((String) x).trim()).filter(x -> !x.isEmpty()).toList();
    }

    static ValidacionException invalido(String clave) {
        return new ValidacionException("El asistente mandó un dato inválido (" + clave + "). Intenta decirlo de otra forma.");
    }
}
