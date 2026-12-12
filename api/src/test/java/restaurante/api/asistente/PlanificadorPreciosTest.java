package restaurante.api.asistente;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import restaurante.api.asistente.PlanificadorPrecios.*;
import restaurante.api.infra.errores.ValidacionException;
import restaurante.api.precio.CampoPrecio;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * La aritmética y la búsqueda del asistente. Es la mitad que NO hace la IA,
 * así que tiene que ser exacta: estos tests no llaman al modelo.
 */
class PlanificadorPreciosTest {

    static Platillo p(long id, String nombre, String categoria, String comida, String desayuno) {
        return new Platillo(id, nombre, categoria, comida == null ? null : new BigDecimal(comida),
                desayuno == null ? null : new BigDecimal(desayuno));
    }

    static final List<Platillo> CARTA = List.of(
            p(1, "Milanesa de res", "Platos fuertes", "95.00", "90.00"),
            p(2, "Milanesa de pollo", "Platos fuertes", "90.00", "85.00"),
            p(3, "Chilaquiles verdes", "Desayunos", "70.00", "65.00"),
            p(4, "Enchiladas", "Platos fuertes", "70.00", null),
            p(5, "Pozole", "Caldos", "85.00", null),
            p(6, "Pozole grande", "Caldos", "110.00", null),
            p(7, "Agua de horchata", "Bebidas", "20.00", "20.00"),
            p(8, "Agua de jamaica", "Bebidas", "20.00", "20.00"));

    static BigDecimal $(String v) { return new BigDecimal(v); }

    // ── búsqueda ──

    @Test @DisplayName("normaliza acentos, mayúsculas y signos")
    void normaliza() {
        assertEquals("milanesa de res", PlanificadorPrecios.normalizar("  Milanésa  de RES! "));
    }

    @Test @DisplayName("el nombre exacto gana: 'pozole' no arrastra a 'pozole grande'")
    void exactoGana() {
        var r = PlanificadorPrecios.buscarPorNombre(CARTA, "pozole");
        assertEquals(List.of(5L), r.stream().map(Platillo::id).toList());
    }

    @Test @DisplayName("'mila' encuentra las dos milanesas (para preguntar cuál)")
    void apodoAmbiguo() {
        var r = PlanificadorPrecios.buscarPorNombre(CARTA, "mila");
        assertEquals(List.of(1L, 2L), r.stream().map(Platillo::id).toList());
    }

    @Test @DisplayName("palabras sueltas como prefijo, ignorando artículos: 'el chilaquil', 'la mila de pollo'")
    void prefijos() {
        assertEquals(List.of(3L), ids(PlanificadorPrecios.buscarPorNombre(CARTA, "el chilaquil")));
        assertEquals(List.of(2L), ids(PlanificadorPrecios.buscarPorNombre(CARTA, "la mila de pollo")));
        assertEquals(List.of(2L), ids(PlanificadorPrecios.buscarPorNombre(CARTA, "mila pollo")));
        // Solo artículos no es una búsqueda: no debe traer toda la carta.
        assertTrue(PlanificadorPrecios.buscarPorNombre(CARTA, "el de la").isEmpty());
    }

    static List<Long> ids(List<Platillo> platillos) { return platillos.stream().map(Platillo::id).toList(); }

    @Test @DisplayName("filtra por precio de comida o de desayuno según el campo")
    void filtroPorPrecio() {
        var comida70 = PlanificadorPrecios.filtrar(CARTA, new Filtro(null, null, $("70")), CampoPrecio.COMIDA);
        assertEquals(List.of(3L, 4L), comida70.stream().map(Platillo::id).toList());
        var desayuno85 = PlanificadorPrecios.filtrar(CARTA, new Filtro(null, null, $("85")), CampoPrecio.DESAYUNO);
        assertEquals(List.of(2L), desayuno85.stream().map(Platillo::id).toList());
        // Sin campo (consulta "¿qué cuesta 85?") busca en los dos precios.
        var cualquiera = PlanificadorPrecios.filtrar(CARTA, new Filtro(null, null, $("85")), null);
        assertEquals(List.of(2L, 5L), cualquiera.stream().map(Platillo::id).toList());
    }

    @Test @DisplayName("la categoría se resuelve sin acentos; si no existe, error con la lista real")
    void categoria() {
        var bebidas = PlanificadorPrecios.filtrar(CARTA, new Filtro(null, "bebídas", null), CampoPrecio.COMIDA);
        assertEquals(2, bebidas.size());
        var e = assertThrows(ValidacionException.class,
                () -> PlanificadorPrecios.filtrar(CARTA, new Filtro(null, "Postres", null), CampoPrecio.COMIDA));
        assertTrue(e.getMessage().contains("Bebidas"), e.getMessage());
    }

    // ── cálculo ──

    @Test @DisplayName("súbele 5 a las comidas de 70: 70 → 75, y nada más se toca")
    void sumar() {
        var sel = PlanificadorPrecios.filtrar(CARTA, new Filtro(null, null, $("70")), CampoPrecio.COMIDA);
        var plan = PlanificadorPrecios.planear(CARTA, List.of(), sel, CampoPrecio.COMIDA, Operacion.SUMAR, $("5"));
        assertEquals(2, plan.lineas().size());
        plan.lineas().forEach(l -> {
            assertEquals(0, l.anterior().compareTo($("70")));
            assertEquals(0, l.nuevo().compareTo($("75")));
            assertFalse(l.porGrupo());
        });
        assertTrue(plan.avisos().isEmpty(), plan.avisos().toString());
    }

    @Test @DisplayName("restar y fijar, con centavos exactos")
    void restarYFijar() {
        var mila = List.of(CARTA.get(0));
        var bajar = PlanificadorPrecios.planear(CARTA, List.of(), mila, CampoPrecio.COMIDA, Operacion.RESTAR, $("2.50"));
        assertEquals(0, bajar.lineas().get(0).nuevo().compareTo($("92.50")));
        var fijar = PlanificadorPrecios.planear(CARTA, List.of(), mila, CampoPrecio.DESAYUNO, Operacion.FIJAR, $("99"));
        assertEquals(0, fijar.lineas().get(0).anterior().compareTo($("90")));
        assertEquals(0, fijar.lineas().get(0).nuevo().compareTo($("99")));
    }

    @Test @DisplayName("un grupo de precio arrastra a sus compañeros y lo avisa")
    void grupoArrastra() {
        var grupo = new Grupo("Aguas frescas", CampoPrecio.COMIDA, List.of(7L, 8L));
        var plan = PlanificadorPrecios.planear(CARTA, List.of(grupo), List.of(CARTA.get(6)),
                CampoPrecio.COMIDA, Operacion.FIJAR, $("25"));
        assertEquals(List.of(7L, 8L), plan.lineas().stream().map(Linea::idProducto).toList());
        assertTrue(plan.lineas().get(1).porGrupo());
        assertTrue(plan.avisos().get(0).contains("Agua de jamaica"), plan.avisos().toString());
    }

    @Test @DisplayName("un grupo de DESAYUNO no arrastra en un cambio de COMIDA")
    void grupoDeOtroCampo() {
        var grupo = new Grupo("Aguas desayuno", CampoPrecio.DESAYUNO, List.of(7L, 8L));
        var plan = PlanificadorPrecios.planear(CARTA, List.of(grupo), List.of(CARTA.get(6)),
                CampoPrecio.COMIDA, Operacion.FIJAR, $("25"));
        assertEquals(1, plan.lineas().size());
    }

    @Test @DisplayName("sin precio de desayuno no se inventa uno; si ya cuesta eso, no se toca")
    void sinPrecioYSinCambio() {
        var plan = PlanificadorPrecios.planear(CARTA, List.of(), List.of(CARTA.get(3), CARTA.get(2)),
                CampoPrecio.DESAYUNO, Operacion.FIJAR, $("65"));
        assertTrue(plan.lineas().isEmpty());
        assertTrue(plan.avisos().stream().anyMatch(a -> a.contains("Sin precio de desayuno") && a.contains("Enchiladas")));
        assertTrue(plan.avisos().stream().anyMatch(a -> a.contains("Ya costaban eso") && a.contains("Chilaquiles")));
    }

    @Test @DisplayName("un cambio de más del 30% se marca (por si el dictado entendió 50 en vez de 15)")
    void cambioGrande() {
        var plan = PlanificadorPrecios.planear(CARTA, List.of(), List.of(CARTA.get(6)),
                CampoPrecio.COMIDA, Operacion.SUMAR, $("50"));
        assertTrue(plan.avisos().stream().anyMatch(a -> a.startsWith("Cambio grande")), plan.avisos().toString());
    }

    @Test @DisplayName("rechaza precios en cero o negativos, montos absurdos y más de 2 decimales")
    void limites() {
        var agua = List.of(CARTA.get(6));
        assertThrows(ValidacionException.class, () -> PlanificadorPrecios.planear(CARTA, List.of(), agua, CampoPrecio.COMIDA, Operacion.RESTAR, $("20")));
        assertThrows(ValidacionException.class, () -> PlanificadorPrecios.planear(CARTA, List.of(), agua, CampoPrecio.COMIDA, Operacion.SUMAR, $("0")));
        assertThrows(ValidacionException.class, () -> PlanificadorPrecios.planear(CARTA, List.of(), agua, CampoPrecio.COMIDA, Operacion.FIJAR, $("1500")));
        assertThrows(ValidacionException.class, () -> PlanificadorPrecios.planear(CARTA, List.of(), agua, CampoPrecio.COMIDA, Operacion.SUMAR, $("1.005")));
        // 5.0 y 5.00 son válidos aunque traigan decimales en la representación.
        assertDoesNotThrow(() -> PlanificadorPrecios.planear(CARTA, List.of(), agua, CampoPrecio.COMIDA, Operacion.SUMAR, $("5.000")));
    }

    @Test @DisplayName("precio sin decimales de sobra para mostrar: 75.00 → 75, 92.50 → 92.50")
    void plano() {
        assertEquals("75", PlanificadorPrecios.plano($("75.00")));
        assertEquals("92.50", PlanificadorPrecios.plano($("92.5")));
    }
}
