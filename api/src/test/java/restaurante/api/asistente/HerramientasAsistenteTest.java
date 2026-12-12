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

    @Test @DisplayName("las que proponen van en modo estricto (todo requerido); las consultas omiten los opcionales; nadie acepta campos extra")
    void esquemas() throws Exception {
        for (var definicion : HerramientasAsistente.TODAS) {
            JsonNode tool = ObjectMappers.jsonMapper().valueToTree(InterpreteClaude.aTool(definicion));
            boolean propone = definicion.nombre().startsWith("proponer_");
            assertEquals(propone, tool.get("strict").asBoolean(), definicion.nombre());
            var esquema = tool.get("input_schema");
            assertEquals("object", esquema.get("type").asText());
            assertFalse(esquema.get("additionalProperties").asBoolean(), definicion.nombre());
            var propiedades = new ArrayList<String>();
            esquema.get("properties").fieldNames().forEachRemaining(propiedades::add);
            var requeridos = new ArrayList<String>();
            esquema.get("required").forEach(n -> requeridos.add(n.asText()));
            if (propone) {
                assertEquals(propiedades, requeridos, "en modo estricto todo campo es requerido (los opcionales admiten null)");
            } else {
                esquema.get("properties").forEach(campo -> {
                    assertFalse(campo.get("type").isArray(), definicion.nombre() + ": una consulta no lleva tipos con null");
                    assertFalse(campo.get("description").asText().contains("Nulo"), definicion.nombre() + ": " + campo);
                });
            }
        }
    }

    @Test @DisplayName("la API acepta como máximo 16 parámetros con null entre todas las herramientas estrictas")
    void limiteDeNulables() throws Exception {
        int nulables = 0;
        for (var definicion : HerramientasAsistente.para(true)) {
            JsonNode tool = ObjectMappers.jsonMapper().valueToTree(InterpreteClaude.aTool(definicion));
            if (!tool.get("strict").asBoolean()) continue;
            for (var campo : tool.get("input_schema").get("properties")) {
                if (campo.get("type").isArray() || campo.has("anyOf")) nulables++;
            }
        }
        assertTrue(nulables <= HerramientasAsistente.MAX_NULABLES_ESTRICTOS, "hay " + nulables + " parámetros con null en modo estricto");
    }

    @Test @DisplayName("lista cerrada de herramientas: cada una solo consulta o propone; ninguna escribe en la base")
    void listaCerrada() {
        var nombres = HerramientasAsistente.TODAS.stream().map(HerramientasAsistente.Definicion::nombre).toList();
        assertEquals(List.of("consultar_precios", "proponer_cambio_precios", "consultar_saldo",
                "consultar_ventas", "consultar_platillos_vendidos", "consultar_ventas_por_persona", "consultar_platillos_cancelados",
                "proponer_alta_platillo", "proponer_estado_platillo", "consultar_historial_precios",
                "consultar_mesas", "proponer_asignar_mesas", "proponer_cubrir_turno",
                "consultar_como_vamos_hoy", "consultar_horas_pico", "consultar_mesas_olvidadas",
                "consultar_salud_sistema"), nombres);
        // Lo que escribe pasa por Confirmar, que no es una herramienta: el modelo no puede aplicar nada.
        nombres.forEach(n -> assertTrue(n.startsWith("consultar_") || n.startsWith("proponer_"), n));
    }

    @Test @DisplayName("al ADMIN no se le ofrecen las herramientas de desarrollo; al DEV sí")
    void herramientasPorRol() {
        var admin = HerramientasAsistente.para(false).stream().map(HerramientasAsistente.Definicion::nombre).toList();
        var dev = HerramientasAsistente.para(true).stream().map(HerramientasAsistente.Definicion::nombre).toList();
        assertFalse(admin.contains(HerramientasAsistente.SALUD));
        assertTrue(dev.contains(HerramientasAsistente.SALUD));
        assertTrue(admin.contains(HerramientasAsistente.COMO_VAMOS));
        assertEquals(HerramientasAsistente.TODAS.size(), dev.size());
    }

    @Test @DisplayName("los reportes piden el TIPO de periodo, no fechas calculadas por el modelo")
    void periodoSinCalculos() {
        for (var d : HerramientasAsistente.TODAS) {
            if (!d.propiedades().containsKey("periodo")) continue;
            @SuppressWarnings("unchecked")
            var valores = (List<String>) ((java.util.Map<String, Object>) d.propiedades().get("periodo")).get("enum");
            assertTrue(valores.containsAll(List.of("HOY", "MES_PASADO", "MES", "DIA", "RANGO")), d.nombre());
        }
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

    @Test @DisplayName("el mensaje lleva la fecha de hoy, para que \"el 5 de noviembre\" tenga año")
    void fechaDeHoy() {
        var m = HerramientasAsistente.mensajeConContexto("¿cuánto vendimos el 5?", List.of(), java.time.LocalDate.of(2026, 12, 12));
        assertTrue(m.startsWith("Hoy es sábado 12 de diciembre de 2026 (2026-12-12)."), m);
        assertTrue(m.endsWith("Orden actual: ¿cuánto vendimos el 5?"));
    }
}
