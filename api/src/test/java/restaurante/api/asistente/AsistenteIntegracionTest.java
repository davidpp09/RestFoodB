package restaurante.api.asistente;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import restaurante.api.infra.security.TokenService;
import restaurante.api.usuario.UsuarioRepository;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * El asistente de punta a punta contra MySQL real, con la IA reemplazada por un
 * doble: aquí se prueba lo que hace NUESTRO código con cada respuesta posible del
 * modelo, sin gastar saldo y sin depender de lo que el modelo conteste hoy.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AsistenteIntegracionTest {
    @Autowired MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TokenService tokens;
    @Autowired UsuarioRepository usuarios;
    @Autowired AsistenteService service;
    @Autowired BitacoraAsistenteRepository bitacoraRepo;
    @MockitoBean InterpreteIA interprete;

    String sufijo, nombreCategoria;
    long categoria, enchiladas, chilaquiles, milaRes, milaPollo;
    Map<String, Long> ids = new HashMap<>();

    @BeforeEach void datos() {
        sufijo = UUID.randomUUID().toString().substring(0, 8);
        for (String rol : List.of("ADMIN", "DEV", "MESERO")) {
            ids.put(rol, insertar("INSERT INTO usuarios(nombre,rol,contrasena,estatus,email) VALUES (?,?, 'x',1,?)",
                    "Asistente " + rol, rol, rol + sufijo + "@prueba.test"));
        }
        nombreCategoria = "Asistente " + sufijo;
        categoria = insertar("INSERT INTO categorias(nombre,impresora,max_activos) VALUES (?, 'COCINA_1',7)", nombreCategoria);
        enchiladas = producto("Enchiladas", 70);
        chilaquiles = producto("Chilaquiles", 70);
        milaRes = producto("Milanesa de res", 95);
        milaPollo = producto("Milanesa de pollo", 90);
    }

    @AfterEach void limpiar() {
        ids.values().forEach(id -> jdbc.update("DELETE FROM asistente_bitacora WHERE id_usuario = ?", id));
        jdbc.update("DELETE FROM historial_precios WHERE id_producto IN (SELECT id_productos FROM productos WHERE id_categoria = ?)", categoria);
        jdbc.update("DELETE FROM productos WHERE id_categoria = ?", categoria);
        jdbc.update("DELETE FROM categorias WHERE id_categorias = ?", categoria);
        ids.values().forEach(id -> jdbc.update("DELETE FROM usuarios WHERE id_usuarios = ?", id));
    }

    @Test @DisplayName("'súbele 5 a las de 70': propone sin tocar nada, y al confirmar aplica con historial ASISTENTE")
    void proponerYConfirmar() throws Exception {
        responde(proponer("COMIDA", "SUMAR", 5, null, nombreCategoria, 70));
        var tarjeta = tarjetas(mensaje("ADMIN", "súbele 5 a las de 70")).get(0);
        assertEquals("PROPUESTA", tarjeta.get("tipo").asText());
        assertEquals(2, tarjeta.get("lineas").size());
        assertEquals(0, new BigDecimal("75").compareTo(tarjeta.get("lineas").get(0).get("nuevo").decimalValue()));
        assertEquals(70, precio(enchiladas), "la vista previa no debe cambiar nada");

        confirmar("ADMIN", tarjeta.get("propuestaId").asText())
                .andExpect(status().isOk()).andExpect(jsonPath("tipo").value("HECHO"));
        assertEquals(75, precio(enchiladas));
        assertEquals(75, precio(chilaquiles));
        assertEquals(95, precio(milaRes), "un platillo de otro precio no se toca");
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM historial_precios h JOIN productos p ON p.id_productos = h.id_producto "
                + "WHERE p.id_categoria = ? AND h.origen = 'ASISTENTE' AND h.id_usuario = ?", Integer.class, categoria, ids.get("ADMIN")));
        assertEquals(1, bitacora("ADMIN", "MENSAJE"));
        assertEquals(1, bitacora("ADMIN", "CONFIRMACION"));

        // Una propuesta se confirma una sola vez.
        confirmar("ADMIN", tarjeta.get("propuestaId").asText()).andExpect(status().isBadRequest());
        assertEquals(75, precio(enchiladas));
    }

    @Test @DisplayName("si un precio cambió entre la vista previa y Confirmar, no se aplica NADA")
    void precioCambiadoNoAplicaNada() throws Exception {
        responde(proponer("COMIDA", "SUMAR", 5, null, nombreCategoria, 70));
        var id = tarjetas(mensaje("ADMIN", "súbele 5 a las de 70")).get(0).get("propuestaId").asText();
        jdbc.update("UPDATE productos SET precio_comida = 72 WHERE id_productos = ?", chilaquiles);

        confirmar("ADMIN", id).andExpect(status().isBadRequest())
                .andExpect(jsonPath("mensaje").value(org.hamcrest.Matchers.containsString("cambió de precio")));
        assertEquals(70, precio(enchiladas), "la transacción completa se revierte");
        assertEquals(72, precio(chilaquiles));
    }

    @Test @DisplayName("la propuesta de un usuario no la puede confirmar otro")
    void otroUsuarioNoConfirma() throws Exception {
        responde(proponer("COMIDA", "FIJAR", 99, "enchiladas", nombreCategoria, null));
        var id = tarjetas(mensaje("ADMIN", "enchiladas a 99")).get(0).get("propuestaId").asText();
        confirmar("DEV", id).andExpect(status().isBadRequest());
        assertEquals(70, precio(enchiladas));
        confirmar("ADMIN", id).andExpect(status().isOk());
        assertEquals(99, precio(enchiladas));
    }

    @Test @DisplayName("varias órdenes en una frase, y 'la mila' pregunta cuál con opciones listas para confirmar")
    void variasAccionesYElegir() throws Exception {
        responde(proponer("COMIDA", "FIJAR", 100, "la mila", nombreCategoria, null),
                consultar(null, nombreCategoria, null, "AMBOS"));
        var tarjetas = tarjetas(mensaje("DEV", "pon la mila en 100 y dime los precios"));
        assertEquals(2, tarjetas.size());

        var elegir = tarjetas.get(0);
        assertEquals("ELEGIR", elegir.get("tipo").asText());
        var etiquetas = new ArrayList<String>();
        elegir.get("opciones").forEach(o -> etiquetas.add(o.get("etiqueta").asText()));
        assertEquals(List.of("Milanesa de res " + sufijo, "Milanesa de pollo " + sufijo, "Todos (2)"), etiquetas);

        var consulta = tarjetas.get(1);
        assertEquals("CONSULTA", consulta.get("tipo").asText());
        assertEquals(4, consulta.get("platillos").size());

        // Elige la de pollo: solo cambia esa.
        var dePollo = elegir.get("opciones").get(1).get("propuesta").get("propuestaId").asText();
        confirmar("DEV", dePollo).andExpect(status().isOk());
        assertEquals(100, precio(milaPollo));
        assertEquals(95, precio(milaRes));
    }

    @Test @DisplayName("lo elegido en la vuelta anterior llega al modelo como contexto")
    void memoriaEntreFrases() throws Exception {
        responde(proponer("COMIDA", "FIJAR", 100, "la mila", nombreCategoria, null));
        mensaje("ADMIN", "pon la mila en 100");
        responde(proponer("COMIDA", "FIJAR", 100, "milanesa de pollo", nombreCategoria, null));
        mensaje("ADMIN", "la de pollo");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<InterpreteIA.Turno>> historial = ArgumentCaptor.forClass(List.class);
        verify(interprete, times(2)).interpretar(anyString(), historial.capture(), any(), anyBoolean());
        var segundo = historial.getAllValues().get(1);
        assertEquals(1, segundo.size());
        assertEquals("pon la mila en 100", segundo.get(0).usuario());
        assertTrue(segundo.get(0).resultado().contains("preguntó cuál"), segundo.get(0).resultado());
    }

    @Test @DisplayName("sin herramienta, el texto del modelo se muestra como pregunta")
    void soloTexto() throws Exception {
        when(interprete.interpretar(anyString(), any(), any(), anyBoolean()))
                .thenReturn(new Interpretacion(List.of(), "¿El precio de comida o el de desayuno?", 10, 5));
        var t = tarjetas(mensaje("ADMIN", "súbele a los chilaquiles")).get(0);
        assertEquals("TEXTO", t.get("tipo").asText());
        assertEquals("¿El precio de comida o el de desayuno?", t.get("mensaje").asText());
    }

    @Test @DisplayName("si el modelo falla o manda basura, se responde con una tarjeta de error y nada cambia")
    void fallasDelModelo() throws Exception {
        when(interprete.interpretar(anyString(), any(), any(), anyBoolean())).thenThrow(new RuntimeException("timeout"));
        assertEquals("ERROR", tarjetas(mensaje("ADMIN", "súbele 5 a todo")).get(0).get("tipo").asText());

        responde(new Accion("borrar_todo", Map.of()),
                new Accion(HerramientasAsistente.PROPONER, mapa("campo", "COMIDA", "operacion", "SUMAR", "monto", "cinco",
                        "nombre", null, "categoria", nombreCategoria, "precio_actual", null)),
                proponer("COMIDA", "SUMAR", 5, null, null, null));
        var tarjetas = tarjetas(mensaje("ADMIN", "lo que sea"));
        tarjetas.forEach(t -> assertEquals("ERROR", t.get("tipo").asText(), t.toString()));
        assertEquals(3, tarjetas.size());
        assertEquals(70, precio(enchiladas));
        assertEquals(2, bitacora("ADMIN", "MENSAJE"));
    }

    @Test @DisplayName("solo ADMIN y DEV: un MESERO recibe 403 y el modelo ni se llama")
    void permisos() throws Exception {
        mvc.perform(post("/asistente/mensaje").header("Authorization", token("MESERO"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"texto\":\"súbele 5 a todo\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(interprete);
    }

    @Test @DisplayName("el tope diario frena el gasto antes de llamar al modelo")
    void topeDiario() throws Exception {
        int original = (int) ReflectionTestUtils.getField(service, "limiteDiario");
        try {
            responde(consultar("enchiladas", nombreCategoria, null, "AMBOS"));
            mensaje("ADMIN", "¿cuánto cuestan las enchiladas?");
            // Se cuenta con la misma consulta que usa el servicio, así el tope queda justo en lo ya usado.
            long usados = bitacoraRepo.countByTipoAndFechaAfter(BitacoraAsistente.Tipo.MENSAJE,
                    java.time.LocalDateTime.now().minusHours(24));
            assertTrue(usados >= 1);
            ReflectionTestUtils.setField(service, "limiteDiario", (int) usados);
            clearInvocations(interprete);
            mvc.perform(post("/asistente/mensaje").header("Authorization", token("ADMIN"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"texto\":\"otra\"}"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(interprete);
        } finally {
            ReflectionTestUtils.setField(service, "limiteDiario", original);
        }
    }

    @Test @DisplayName("cancelar descarta la propuesta y queda en la bitácora")
    void cancelar() throws Exception {
        responde(proponer("COMIDA", "SUMAR", 5, null, nombreCategoria, 70));
        var id = tarjetas(mensaje("ADMIN", "súbele 5 a las de 70")).get(0).get("propuestaId").asText();
        mvc.perform(delete("/asistente/propuestas/" + id).header("Authorization", token("ADMIN")))
                .andExpect(status().isNoContent());
        confirmar("ADMIN", id).andExpect(status().isBadRequest());
        assertEquals(70, precio(enchiladas));
        assertEquals(1, bitacora("ADMIN", "CANCELACION"));
    }

    @Test @DisplayName("'¿cuánto saldo queda?' responde con porcentaje calculado por código, nunca con dinero")
    void saldo() throws Exception {
        responde(new Accion(HerramientasAsistente.SALDO, Map.of()));
        var respuesta = json.readTree(mensaje("ADMIN", "¿cuánto saldo le queda?").andReturn().getResponse().getContentAsString());
        var tarjeta = respuesta.get("tarjetas").get(0);
        assertEquals("SALDO", tarjeta.get("tipo").asText());
        assertTrue(tarjeta.get("porcentaje").asInt() >= 0 && tarjeta.get("porcentaje").asInt() <= 100);
        assertTrue(tarjeta.get("mensaje").asText().contains("%"));
        assertFalse(tarjeta.toString().contains("$"), "no debe aparecer dinero: " + tarjeta);
        // La respuesta de cada mensaje trae el saldo para mover la barra.
        assertTrue(respuesta.get("saldo").has("porcentajeRestante"));

        var barra = json.readTree(mvc.perform(get("/asistente/saldo").header("Authorization", token("DEV")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var campos = new ArrayList<String>();
        barra.fieldNames().forEachRemaining(campos::add);
        assertEquals(List.of("porcentajeRestante", "nivel"), campos, "la barra solo recibe porcentaje y nivel");

        mvc.perform(get("/asistente/saldo").header("Authorization", token("MESERO"))).andExpect(status().isForbidden());
    }

    // ───────── ayudas ─────────

    private void responde(Accion... acciones) {
        // doReturn y no when(...): si un test anterior dejó el doble lanzando una
        // excepción, when() la dispararía al volver a configurarlo.
        doReturn(new Interpretacion(List.of(acciones), "", 100, 20))
                .when(interprete).interpretar(anyString(), any(), any(), anyBoolean());
    }

    private static Map<String, Object> mapa(Object... pares) {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pares.length; i += 2) m.put((String) pares[i], pares[i + 1]);
        return m;
    }

    private static Accion proponer(String campo, String operacion, Number monto, String nombre, String categoria, Number precioActual) {
        return new Accion(HerramientasAsistente.PROPONER, mapa("campo", campo, "operacion", operacion, "monto", monto,
                "nombre", nombre, "categoria", categoria, "precio_actual", precioActual));
    }

    private static Accion consultar(String nombre, String categoria, Number precio, String campo) {
        return new Accion(HerramientasAsistente.CONSULTAR, mapa("nombre", nombre, "categoria", categoria, "precio", precio, "campo", campo));
    }

    private ResultActions mensaje(String rol, String texto) throws Exception {
        return mvc.perform(post("/asistente/mensaje").header("Authorization", token(rol))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("texto", texto))))
                .andExpect(status().isOk());
    }

    private List<JsonNode> tarjetas(ResultActions resultado) throws Exception {
        var nodo = json.readTree(resultado.andReturn().getResponse().getContentAsString());
        var lista = new ArrayList<JsonNode>();
        nodo.get("tarjetas").forEach(lista::add);
        return lista;
    }

    private ResultActions confirmar(String rol, String id) throws Exception {
        return mvc.perform(post("/asistente/propuestas/" + id + "/confirmar").header("Authorization", token(rol)));
    }

    private int precio(long id) {
        return jdbc.queryForObject("SELECT precio_comida FROM productos WHERE id_productos = ?", BigDecimal.class, id).intValueExact();
    }

    private int bitacora(String rol, String tipo) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM asistente_bitacora WHERE id_usuario = ? AND tipo = ?", Integer.class, ids.get(rol), tipo);
    }

    private String token(String rol) { return "Bearer " + tokens.generarToken(usuarios.findById(ids.get(rol)).orElseThrow()); }

    private long producto(String nombre, int precio) {
        return insertar("INSERT INTO productos(nombre,precio_comida,precio_desayuno,disponibilidad,id_categoria,eliminado) VALUES (?,?,80,1,?,0)",
                nombre + " " + sufijo, precio, categoria);
    }

    private long insertar(String sql, Object... parametros) {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < parametros.length; i++) ps.setObject(i + 1, parametros[i]);
            return ps;
        }, key);
        return key.getKey().longValue();
    }
}
