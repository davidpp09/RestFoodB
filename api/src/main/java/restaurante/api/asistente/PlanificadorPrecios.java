package restaurante.api.asistente;

import restaurante.api.infra.errores.ValidacionException;
import restaurante.api.precio.CampoPrecio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Toda la aritmética y la selección de platillos del asistente vive aquí, en Java.
 *
 * El modelo de IA nunca calcula un precio ni decide qué platillos entran: solo
 * entrega filtros ("los de $70 en comida") y una operación ("sumar 5"). Esta
 * clase busca, calcula y avisa. No toca la base ni la IA, así que se prueba sola.
 */
public final class PlanificadorPrecios {

    private PlanificadorPrecios() {}

    /** Foto de un platillo de la carta, desacoplada de JPA. */
    public record Platillo(Long id, String nombre, String categoria, BigDecimal comida, BigDecimal desayuno) {
        BigDecimal precio(CampoPrecio campo) { return campo == CampoPrecio.COMIDA ? comida : desayuno; }
    }

    /** Un grupo de precio: platillos que comparten renglón del menú y se mueven juntos. */
    public record Grupo(String nombre, CampoPrecio campo, List<Long> ids) {}

    public enum Operacion { SUMAR, RESTAR, FIJAR }

    /** Filtros que manda el modelo; cualquiera puede venir vacío. */
    public record Filtro(String nombre, String categoria, BigDecimal precio) {
        boolean vacio() { return blanco(nombre) && blanco(categoria) && precio == null; }
    }

    public record Linea(Long idProducto, String nombre, String categoria,
                        BigDecimal anterior, BigDecimal nuevo, boolean porGrupo) {}

    public record Plan(List<Linea> lineas, List<String> avisos) {}

    /** Si el cambio supera este porcentaje, la vista previa lo marca. */
    static final BigDecimal CAMBIO_GRANDE = new BigDecimal("30");
    static final BigDecimal MONTO_MAXIMO = new BigDecimal("1000");
    private static final Set<String> VACIAS = Set.of("el", "la", "los", "las", "lo", "un", "una", "unos", "unas",
            "de", "del", "al", "con", "y", "a", "en");

    // ───────────────────────── búsqueda ─────────────────────────

    /** "Milanésa  de RES" → "milanesa de res". */
    public static String normalizar(String texto) {
        if (texto == null) return "";
        String sinAcentos = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return sinAcentos.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    /**
     * Busca por nombre en tres niveles y se queda con el primero que encuentre algo:
     * 1) nombre idéntico, 2) el nombre contiene la frase completa,
     * 3) cada palabra buscada es el inicio de alguna palabra del nombre
     *    ("mila" → "Milanesa", "chilaquil" → "Chilaquiles verdes").
     * Así "pozole" no arrastra a "pozole grande" si existe un "Pozole" exacto.
     */
    public static List<Platillo> buscarPorNombre(List<Platillo> carta, String consulta) {
        return buscarPorNombre(carta, Platillo::nombre, consulta);
    }

    /** La misma búsqueda para cualquier lista con nombre (personas, platillos quitados…). */
    public static <T> List<T> buscarPorNombre(List<T> lista, java.util.function.Function<T, String> nombreDe, String consulta) {
        String q = normalizar(consulta);
        if (q.isEmpty()) return List.of();
        var exactos = lista.stream().filter(p -> normalizar(nombreDe.apply(p)).equals(q)).toList();
        if (!exactos.isEmpty()) return exactos;
        var contienen = lista.stream().filter(p -> normalizar(nombreDe.apply(p)).contains(q)).toList();
        if (!contienen.isEmpty()) return contienen;
        // "el chilaquil" o "la mila de pollo": los artículos no son parte del nombre buscado.
        var palabras = Arrays.stream(q.split(" ")).filter(w -> !VACIAS.contains(w)).toArray(String[]::new);
        if (palabras.length == 0) return List.of();
        return lista.stream().filter(p -> {
            var delNombre = normalizar(nombreDe.apply(p)).split(" ");
            return Arrays.stream(palabras).allMatch(w -> Arrays.stream(delNombre).anyMatch(n -> n.startsWith(w)));
        }).toList();
    }

    /** Resuelve el nombre de categoría que dijo el modelo contra las reales. */
    public static Optional<String> resolverCategoria(Collection<String> categorias, String pedida) {
        String q = normalizar(pedida);
        if (q.isEmpty()) return Optional.empty();
        var exacta = categorias.stream().filter(c -> normalizar(c).equals(q)).findFirst();
        if (exacta.isPresent()) return exacta;
        var parecidas = categorias.stream()
                .filter(c -> normalizar(c).contains(q) || q.contains(normalizar(c))).toList();
        return parecidas.size() == 1 ? Optional.of(parecidas.get(0)) : Optional.empty();
    }

    /**
     * Aplica los filtros. {@code campo} nulo significa "cualquier precio" (solo en consultas).
     * Lanza ValidacionException si la categoría no existe, para no responder "0 platillos"
     * cuando en realidad el modelo entendió mal la categoría.
     */
    public static List<Platillo> filtrar(List<Platillo> carta, Filtro filtro, CampoPrecio campo) {
        var seleccion = carta;
        if (!blanco(filtro.categoria())) {
            var categorias = carta.stream().map(Platillo::categoria).collect(Collectors.toCollection(TreeSet::new));
            String categoria = resolverCategoria(categorias, filtro.categoria())
                    .orElseThrow(() -> new ValidacionException("No encontré la categoría \"" + filtro.categoria()
                            + "\". Las categorías son: " + String.join(", ", categorias)));
            seleccion = seleccion.stream().filter(p -> p.categoria().equals(categoria)).toList();
        }
        if (filtro.precio() != null) {
            seleccion = seleccion.stream().filter(p -> campo == null
                    ? mismoPrecio(p.comida(), filtro.precio()) || mismoPrecio(p.desayuno(), filtro.precio())
                    : mismoPrecio(p.precio(campo), filtro.precio())).toList();
        }
        if (!blanco(filtro.nombre())) seleccion = buscarPorNombre(seleccion, filtro.nombre());
        return seleccion;
    }

    // ───────────────────────── cálculo ─────────────────────────

    /**
     * Calcula los precios nuevos de {@code seleccion}. Los platillos que comparten
     * grupo de precio con alguno seleccionado entran también (si no, el renglón del
     * menú quedaría con dos precios), y la vista previa lo dice.
     */
    public static Plan planear(List<Platillo> carta, List<Grupo> grupos, List<Platillo> seleccion,
                               CampoPrecio campo, Operacion operacion, BigDecimal monto) {
        if (monto == null || monto.signum() <= 0) throw new ValidacionException("El monto tiene que ser mayor que cero");
        if (monto.compareTo(MONTO_MAXIMO) > 0) throw new ValidacionException("El monto máximo es $" + MONTO_MAXIMO);
        if (monto.scale() > 2 && monto.stripTrailingZeros().scale() > 2)
            throw new ValidacionException("El monto admite hasta 2 decimales");

        var porId = carta.stream().collect(Collectors.toMap(Platillo::id, p -> p, (a, b) -> a, LinkedHashMap::new));
        var elegidos = new LinkedHashMap<Long, Boolean>(); // id → entró por grupo
        seleccion.forEach(p -> elegidos.put(p.id(), false));
        var avisos = new ArrayList<String>();

        for (var grupo : grupos) {
            if (grupo.campo() != campo || grupo.ids().stream().noneMatch(id -> elegidos.containsKey(id) && !elegidos.get(id))) continue;
            var agregados = grupo.ids().stream().filter(porId::containsKey).filter(id -> !elegidos.containsKey(id)).toList();
            agregados.forEach(id -> elegidos.put(id, true));
            if (!agregados.isEmpty()) avisos.add("También cambia " + nombres(agregados, porId)
                    + " porque comparte renglón del menú (" + grupo.nombre() + ")");
        }

        var lineas = new ArrayList<Linea>();
        var sinPrecio = new ArrayList<String>();
        var sinCambio = new ArrayList<String>();
        for (var entrada : elegidos.entrySet()) {
            var p = porId.get(entrada.getKey());
            if (p == null) continue;
            var anterior = p.precio(campo);
            if (anterior == null) { sinPrecio.add(p.nombre()); continue; }
            var nuevo = switch (operacion) {
                case SUMAR -> anterior.add(monto);
                case RESTAR -> anterior.subtract(monto);
                case FIJAR -> monto;
            };
            nuevo = nuevo.setScale(2, RoundingMode.UNNECESSARY);
            if (nuevo.signum() <= 0)
                throw new ValidacionException(p.nombre() + " quedaría en $" + nuevo.toPlainString() + ", y el precio tiene que ser mayor que cero");
            if (nuevo.compareTo(anterior) == 0) { sinCambio.add(p.nombre()); continue; }
            lineas.add(new Linea(p.id(), p.nombre(), p.categoria(), anterior, nuevo, entrada.getValue()));
            var porcentaje = nuevo.subtract(anterior).abs().multiply(BigDecimal.valueOf(100))
                    .divide(anterior, 0, RoundingMode.HALF_UP);
            if (porcentaje.compareTo(CAMBIO_GRANDE) > 0)
                avisos.add("Cambio grande: " + p.nombre() + " pasa de $" + plano(anterior) + " a $" + plano(nuevo)
                        + " (" + porcentaje + "%)");
        }
        String etiqueta = campo == CampoPrecio.COMIDA ? "comida" : "desayuno";
        if (!sinPrecio.isEmpty()) avisos.add("Sin precio de " + etiqueta + ", no se tocan: " + String.join(", ", sinPrecio));
        if (!sinCambio.isEmpty()) avisos.add("Ya costaban eso: " + String.join(", ", sinCambio));
        lineas.sort(Comparator.comparing(Linea::idProducto));
        return new Plan(List.copyOf(lineas), List.copyOf(avisos));
    }

    public static String plano(BigDecimal precio) {
        return precio.stripTrailingZeros().scale() <= 0 ? precio.setScale(0, RoundingMode.UNNECESSARY).toPlainString()
                : precio.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static String nombres(List<Long> ids, Map<Long, Platillo> porId) {
        return ids.stream().map(id -> porId.get(id).nombre()).collect(Collectors.joining(", "));
    }

    private static boolean mismoPrecio(BigDecimal a, BigDecimal b) { return a != null && b != null && a.compareTo(b) == 0; }

    static boolean blanco(String s) { return s == null || s.isBlank(); }
}
