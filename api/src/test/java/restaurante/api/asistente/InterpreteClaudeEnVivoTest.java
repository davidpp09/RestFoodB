package restaurante.api.asistente;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Prueba CONTRA LA API REAL: comprueba que Haiku traduce frases típicas a la
 * herramienta correcta. Cuesta centavos (7 llamadas ≈ $0.002 USD), así que
 * NO corre en el CI ni en `./mvnw test` normal: solo si ANTHROPIC_API_KEY está
 * en el entorno. Para correrla en el servidor sin que la llave toque la pantalla:
 *
 *   ANTHROPIC_API_KEY="$(sudo sed -n 's/^ANTHROPIC_API_KEY=//p' /etc/restfood/backend.env)" \
 *     ./mvnw -q test -Dtest=InterpreteClaudeEnVivoTest
 *
 * Si un día cambia el modelo o las instrucciones, esta es la prueba que dice si
 * siguió entendiendo igual.
 */
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class InterpreteClaudeEnVivoTest {

    static InterpreteClaude interprete;
    static final List<String> CATEGORIAS = List.of("Bebidas", "Caldos", "Desayunos", "Platos fuertes");

    @BeforeAll static void cliente() {
        interprete = new InterpreteClaude(AnthropicOkHttpClient.builder()
                .apiKey(System.getenv("ANTHROPIC_API_KEY")).maxRetries(2).build(), "claude-haiku-5-5");
    }

    static Interpretacion pide(String frase) {
        var r = interprete.interpretar(frase, List.of(), CATEGORIAS, true);
        System.out.printf("%n«%s»%n  → %s%n  texto: %s%n  tokens: %d entrada / %d salida%n",
                frase, r.acciones(), r.texto(), r.tokensEntrada(), r.tokensSalida());
        return r;
    }

    static BigDecimal n(Map<String, Object> p, String clave) {
        return p.get(clave) == null ? null : new BigDecimal(p.get(clave).toString());
    }

    @Test @Order(1) void ajustePorLote() {
        var r = pide("súbele cinco pesos a todas las comidas de setenta");
        assertEquals(1, r.acciones().size());
        var a = r.acciones().get(0);
        assertEquals(HerramientasAsistente.PROPONER, a.herramienta());
        assertEquals("COMIDA", a.parametros().get("campo"));
        assertEquals("SUMAR", a.parametros().get("operacion"));
        assertEquals(0, n(a.parametros(), "monto").compareTo(new BigDecimal("5")));
        assertEquals(0, n(a.parametros(), "precio_actual").compareTo(new BigDecimal("70")));
    }

    @Test @Order(2) void dosOrdenesEnUnaFrase() {
        var r = pide("baja el pozole a 90 y sube el agua de horchata a 25");
        assertEquals(2, r.acciones().size());
        r.acciones().forEach(a -> {
            assertEquals(HerramientasAsistente.PROPONER, a.herramienta());
            assertEquals("FIJAR", a.parametros().get("operacion"));
        });
    }

    @Test @Order(3) void desayuno() {
        var r = pide("el chilaquil en el desayuno ponlo en 75");
        var a = r.acciones().get(0);
        assertEquals("DESAYUNO", a.parametros().get("campo"));
        assertEquals("FIJAR", a.parametros().get("operacion"));
    }

    @Test @Order(4) void consulta() {
        var r = pide("¿cuánto cuesta la milanesa?");
        assertEquals(HerramientasAsistente.CONSULTAR, r.acciones().get(0).herramienta());
    }

    @Test @Order(5) void fueraDeAlcanceNoUsaHerramientas() {
        var r = pide("cierra la mesa 5");
        assertTrue(r.acciones().isEmpty(), r.acciones().toString());
        assertFalse(r.texto().isBlank());
        assertFalse(r.texto().toLowerCase().contains("caja"), "no debe inventar dónde se hace: " + r.texto());
    }

    @Test @Order(7) void saldo() {
        var r = pide("oye, ¿cuánto saldo le queda al asistente?");
        assertEquals(1, r.acciones().size());
        assertEquals(HerramientasAsistente.SALDO, r.acciones().get(0).herramienta());
    }

    // ── Funciones nuevas: el modelo elige la herramienta y el TIPO de periodo, sin calcular fechas ──

    static Accion unica(Interpretacion r, String herramienta) {
        assertEquals(1, r.acciones().size(), r.acciones().toString());
        var a = r.acciones().get(0);
        assertEquals(herramienta, a.herramienta());
        return a;
    }

    @Test @Order(8) void ventasMesPasado() {
        var a = unica(pide("¿cuánto vendimos el mes pasado?"), HerramientasAsistente.VENTAS);
        assertEquals("MES_PASADO", a.parametros().get("periodo"));
        assertNull(a.parametros().get("fecha"), "no debe calcular fechas");
    }

    @Test @Order(9) void ventasDeUnMes() {
        var a = unica(pide("¿cómo nos fue en octubre?"), HerramientasAsistente.VENTAS);
        assertEquals("MES", a.parametros().get("periodo"));
        assertEquals(10, ((Number) a.parametros().get("mes")).intValue());
    }

    @Test @Order(10) void menosVendido() {
        var a = unica(pide("¿qué es lo que menos se vende de bebidas este mes?"), HerramientasAsistente.PLATILLOS_VENDIDOS);
        assertEquals("MENOS", a.parametros().get("orden"));
        assertEquals("Bebidas", a.parametros().get("categoria"));
        assertEquals("ESTE_MES", a.parametros().get("periodo"));
    }

    @Test @Order(11) void quienVendioMas() {
        var a = unica(pide("¿quién vendió más ayer?"), HerramientasAsistente.VENTAS_PERSONA);
        assertEquals("AYER", a.parametros().get("periodo"));
    }

    @Test @Order(12) void agotado() {
        var a = unica(pide("ya se acabó el pozole, ya no hay"), HerramientasAsistente.ESTADO);
        assertEquals("AGOTAR", a.parametros().get("accion"));
    }

    @Test @Order(13) void altaDePlatillo() {
        var a = unica(pide("da de alta unos tamales de rajas en desayunos a 35 pesos"), HerramientasAsistente.ALTA);
        assertEquals("Desayunos", a.parametros().get("categoria"));
    }

    @Test @Order(14) void asignarRango() {
        var a = unica(pide("pásale las mesas de la 1 a la 5 a Rosa"), HerramientasAsistente.ASIGNAR);
        assertEquals(1, ((Number) a.parametros().get("desde")).intValue());
        assertEquals(5, ((Number) a.parametros().get("hasta")).intValue());
        assertEquals(Boolean.FALSE, a.parametros().get("dejar_sin_asignar"));
    }

    @Test @Order(15) void cubrirTurno() {
        var a = unica(pide("hoy no vino Carmen, que Rosa la cubra"), HerramientasAsistente.CUBRIR);
        assertTrue(String.valueOf(a.parametros().get("de")).toLowerCase().contains("carmen"));
        assertTrue(String.valueOf(a.parametros().get("a")).toLowerCase().contains("rosa"));
    }

    @Test @Order(16) void mesasAbiertas() {
        var a = unica(pide("¿qué mesas están abiertas ahorita?"), HerramientasAsistente.MESAS);
        assertEquals("ABIERTAS", a.parametros().get("filtro"));
    }

    @Test @Order(17) void diaPorNombre() {
        var a = unica(pide("¿qué se vendió más el sábado pasado?"), HerramientasAsistente.PLATILLOS_VENDIDOS);
        assertEquals("DIA_SEMANA", a.parametros().get("periodo"));
        assertEquals("SABADO", a.parametros().get("dia_semana"));
        assertNull(a.parametros().get("fecha"), "no debe calcular la fecha");
    }

    @Test @Order(18) void ultimosDias() {
        var a = unica(pide("¿cuánto hemos vendido en los últimos 15 días?"), HerramientasAsistente.VENTAS);
        assertEquals("ULTIMOS_DIAS", a.parametros().get("periodo"));
        assertEquals(15, ((Number) a.parametros().get("dias")).intValue());
    }

    @Test @Order(19) void soloDesayuno() {
        var a = unica(pide("¿qué es lo que más piden en el desayuno esta semana?"), HerramientasAsistente.PLATILLOS_VENDIDOS);
        assertEquals("DESAYUNO", a.parametros().get("servicio"));
        assertEquals("ESTA_SEMANA", a.parametros().get("periodo"));
    }

    @Test @Order(20) void comoVamos() {
        unica(pide("¿cómo vamos hoy?"), HerramientasAsistente.COMO_VAMOS);
    }

    @Test @Order(21) void horasPico() {
        var a = unica(pide("¿a qué hora se llena más el restaurante?"), HerramientasAsistente.HORAS_PICO);
        assertEquals("HORA", a.parametros().get("por"));
    }

    @Test @Order(22) void diaMasFlojo() {
        var a = unica(pide("¿cuál es el día más flojo de la semana?"), HerramientasAsistente.HORAS_PICO);
        assertEquals("DIA_SEMANA", a.parametros().get("por"));
    }

    @Test @Order(23) void mesasOlvidadas() {
        var a = unica(pide("¿hay mesas abiertas desde hace más de una hora?"), HerramientasAsistente.OLVIDADAS);
        assertEquals(60, ((Number) a.parametros().get("minutos")).intValue());
    }

    @Test @Order(24) void saludDelSistema() {
        unica(pide("¿está todo bien con el servidor? ¿se hizo el backup?"), HerramientasAsistente.SALUD);
    }

    @Test @Order(6) void ambiguaPreguntaSinCifras() {
        var r = pide("súbele a los tacos");
        // Sin monto no hay cambio posible: debe preguntar, no inventar un número.
        assertTrue(r.acciones().isEmpty(), "inventó un cambio: " + r.acciones());
    }
}
