package restaurante.api.asistente;

import com.anthropic.core.ObjectMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lo que se le manda al modelo. Sin llamar a la API: se revisa el JSON exacto
 * que el SDK enviaría.
 */
class HerramientasAsistenteTest {

    @Test @DisplayName("cada herramienta va en modo estricto: todos los campos requeridos y ninguno extra")
    void esquemasEstrictos() throws Exception {
        for (var definicion : HerramientasAsistente.TODAS) {
            JsonNode tool = ObjectMappers.jsonMapper().valueToTree(InterpreteClaude.aTool(definicion));
            assertTrue(tool.get("strict").asBoolean(), definicion.nombre());
            var esquema = tool.get("input_schema");
            assertEquals("object", esquema.get("type").asText());
            assertFalse(esquema.get("additionalProperties").asBoolean(), definicion.nombre());
            var propiedades = new ArrayList<String>();
            esquema.get("properties").fieldNames().forEachRemaining(propiedades::add);
            var requeridos = new ArrayList<String>();
            esquema.get("required").forEach(n -> requeridos.add(n.asText()));
            assertEquals(propiedades, requeridos, "en modo estricto todo campo es requerido (los opcionales admiten null)");
        }
    }

    @Test @DisplayName("lista cerrada de herramientas: ninguna escribe en la base")
    void listaCerrada() {
        assertEquals(List.of("consultar_precios", "proponer_cambio_precios", "consultar_saldo"),
                HerramientasAsistente.TODAS.stream().map(HerramientasAsistente.Definicion::nombre).toList());
    }

    @Test @DisplayName("las instrucciones llevan las categorías reales de la carta")
    void categoriasEnInstrucciones() {
        var texto = HerramientasAsistente.instrucciones(List.of("Bebidas", "Caldos"));
        assertTrue(texto.contains("Bebidas, Caldos"));
    }

    @Test @DisplayName("el contexto reciente va dentro del mensaje del usuario, no como turnos del asistente")
    void contexto() {
        assertEquals("sube el pozole", HerramientasAsistente.mensajeConContexto("sube el pozole", List.of()));
        var conHistorial = HerramientasAsistente.mensajeConContexto("la de pollo",
                List.of(new InterpreteIA.Turno("ponle 100 a la mila", "[el sistema preguntó cuál: Milanesa de res, Milanesa de pollo]")));
        assertTrue(conHistorial.contains("ponle 100 a la mila"));
        assertTrue(conHistorial.endsWith("Orden actual: la de pollo"));
    }
}
