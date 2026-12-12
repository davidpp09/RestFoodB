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
        var r = interprete.interpretar(frase, List.of(), CATEGORIAS);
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
    }

    @Test @Order(7) void saldo() {
        var r = pide("oye, ¿cuánto saldo le queda al asistente?");
        assertEquals(1, r.acciones().size());
        assertEquals(HerramientasAsistente.SALDO, r.acciones().get(0).herramienta());
    }

    @Test @Order(6) void ambiguaPreguntaSinCifras() {
        var r = pide("súbele a los tacos");
        // Sin monto no hay cambio posible: debe preguntar, no inventar un número.
        assertTrue(r.acciones().isEmpty(), "inventó un cambio: " + r.acciones());
    }
}
