package restaurante.api.asistente;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import restaurante.api.infra.security.TokenService;
import restaurante.api.usuario.UsuarioRepository;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Las funciones nuevas del asistente (reportes, carta, mesas) de punta a punta
 * contra MySQL real, con la IA reemplazada por un doble.
 *
 * Los reportes usan un día lejano (martes 4 de marzo de 2025) para que las
 * ventas que dejen otras pruebas no se cuelen en las cuentas.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AsistenteFuncionesIntegracionTest {
    @Autowired MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TokenService tokens;
    @Autowired UsuarioRepository usuarios;
    @MockitoBean InterpreteIA interprete;

    static final String DIA = "2025-03-04"; // martes
    static final LocalDateTime MEDIODIA = LocalDateTime.parse(DIA + "T14:00:00");

    String sufijo, nombreCategoria;
    long categoria, enchiladas, chilaquiles, milanesa, ana, lupe, admin, dev;
    long quien; // quién manda el mensaje: el admin, salvo que la prueba diga otra cosa
    final List<Long> mesasCreadas = new ArrayList<>();
    int base;

    @BeforeEach void datos() {
        sufijo = UUID.randomUUID().toString().substring(0, 8);
        admin = usuario("Admin " + sufijo, "ADMIN");
        ana = usuario("Ana " + sufijo, "MESERO");
        lupe = usuario("Lupe " + sufijo, "MESERO");
        dev = usuario("Dev " + sufijo, "DEV");
        quien = admin;
        nombreCategoria = "Funciones " + sufijo;
        categoria = insertar("INSERT INTO categorias(nombre,impresora,max_activos) VALUES (?, 'COCINA_1',7)", nombreCategoria);
        enchiladas = producto("Enchiladas", 70);
        chilaquiles = producto("Chilaquiles", 65);
        milanesa = producto("Milanesa", 95);
        // Números de mesa altos y al azar: el campo es único y otras pruebas también crean mesas.
        base = 50_000 + new Random().nextInt(40_000) * 10;
    }

    @AfterEach void limpiar() {
        var gente = List.of(admin, ana, lupe, dev);
        gente.forEach(id -> jdbc.update("DELETE FROM asistente_bitacora WHERE id_usuario = ?", id));
        gente.forEach(id -> jdbc.update("DELETE FROM eventos_orden WHERE id_usuario = ?", id));
        gente.forEach(id -> jdbc.update("DELETE FROM orden_detalle WHERE id_orden IN (SELECT id_ordenes FROM ordenes WHERE id_usuario = ?)", id));
        gente.forEach(id -> jdbc.update("DELETE FROM ordenes WHERE id_usuario = ?", id));
        mesasCreadas.forEach(id -> jdbc.update("DELETE FROM mesas WHERE id_mesas = ?", id));
        jdbc.update("DELETE FROM historial_precios WHERE id_producto IN (SELECT id_productos FROM productos WHERE id_categoria = ?)", categoria);
        jdbc.update("DELETE FROM productos WHERE id_categoria = ?", categoria);
        jdbc.update("DELETE FROM categorias WHERE id_categorias = ?", categoria);
        gente.forEach(id -> jdbc.update("DELETE FROM usuarios WHERE id_usuarios = ?", id));
    }

    // ───────── reportes ─────────

    @Test @DisplayName("ventas de un día: solo cuentan las PAGADAS, separa comida y desayuno y compara con el mismo día de la semana anterior")
    void ventasDelDia() throws Exception {
        orden(ana, "PAGADA", "COMIDA", 100, MEDIODIA);
        orden(ana, "PAGADA", "COMIDA", 150, MEDIODIA.plusHours(1));
        orden(lupe, "PAGADA", "DESAYUNO", 50, MEDIODIA.minusHours(4));
        orden(lupe, "CANCELADA", "COMIDA", 999, MEDIODIA); // no es venta
        orden(ana, "PAGADA", "COMIDA", 200, MEDIODIA.minusWeeks(1));
        orden(ana, "PAGADA", "COMIDA", 5000, MEDIODIA.minusDays(1)); // el lunes no cuenta para comparar un martes

        responde(new Accion(HerramientasAsistente.VENTAS, periodoDia()));
        var t = tarjetas(mensaje("¿cuánto vendimos el 4 de marzo?")).get(0);
        assertEquals("REPORTE", t.get("tipo").asText());
        assertEquals("Ventas de martes 4 de marzo", t.get("titulo").asText());
        var cifras = cifras(t);
        assertEquals("$300", cifras.get("Ventas").get("valor").asText());
        assertEquals("+50% contra el martes 25 de febrero", cifras.get("Ventas").get("nota").asText());
        assertEquals("3", cifras.get("Cuentas cobradas").get("valor").asText());
        assertEquals("Ticket promedio $100", cifras.get("Cuentas cobradas").get("nota").asText());
        assertEquals("$250", cifras.get("Comida").get("valor").asText());
        assertEquals("$50", cifras.get("Desayuno").get("valor").asText());
    }

    @Test @DisplayName("lo más vendido sale ordenado por cantidad; lo menos vendido incluye lo que no se vendió nada")
    void masYMenosVendido() throws Exception {
        var o = orden(ana, "PAGADA", "COMIDA", 275, MEDIODIA);
        detalle(o, enchiladas, 3, 210);
        detalle(o, chilaquiles, 1, 65);

        responde(new Accion(HerramientasAsistente.PLATILLOS_VENDIDOS, con(periodoDia(), "orden", "MAS", "categoria", nombreCategoria, "cuantos", null)));
        var mas = tarjetas(mensaje("¿qué se vendió más?")).get(0);
        assertEquals(List.of("Enchiladas " + sufijo, "3", "$210"), fila(mas, 0));
        assertEquals(List.of("Chilaquiles " + sufijo, "1", "$65"), fila(mas, 1));
        assertEquals(2, mas.get("tabla").get("filas").size());

        responde(new Accion(HerramientasAsistente.PLATILLOS_VENDIDOS, con(periodoDia(), "orden", "MENOS", "categoria", nombreCategoria, "cuantos", 1)));
        var menos = tarjetas(mensaje("¿qué no se vende?")).get(0);
        assertEquals(List.of("Milanesa " + sufijo, "0", "$0"), fila(menos, 0));
        assertEquals(1, menos.get("tabla").get("filas").size(), "respeta cuántos pidió");
    }

    @Test @DisplayName("lo más vendido solo del desayuno no cuenta lo de la comida")
    void soloUnTurno() throws Exception {
        var desayuno = orden(ana, "PAGADA", "DESAYUNO", 65, MEDIODIA.minusHours(4));
        detalle(desayuno, chilaquiles, 1, 65);
        var comida = orden(ana, "PAGADA", "COMIDA", 210, MEDIODIA);
        detalle(comida, enchiladas, 3, 210);

        responde(new Accion(HerramientasAsistente.PLATILLOS_VENDIDOS, con(periodoDia(), "orden", "MAS",
                "categoria", nombreCategoria, "cuantos", null, "servicio", "DESAYUNO")));
        var t = tarjetas(mensaje("¿qué se vendió más en el desayuno?")).get(0);
        assertEquals(1, t.get("tabla").get("filas").size());
        assertEquals(List.of("Chilaquiles " + sufijo, "1", "$65"), fila(t, 0));
        assertTrue(t.get("titulo").asText().contains("en el desayuno"));
    }

    @Test @DisplayName("ventas por persona, de todos o de una sola por nombre")
    void ventasPorPersona() throws Exception {
        orden(ana, "PAGADA", "COMIDA", 100, MEDIODIA);
        orden(ana, "PAGADA", "COMIDA", 120, MEDIODIA);
        orden(lupe, "PAGADA", "COMIDA", 80, MEDIODIA);

        responde(new Accion(HerramientasAsistente.VENTAS_PERSONA, con(periodoDia(), "nombre", null)));
        var todos = tarjetas(mensaje("¿quién vendió más?")).get(0);
        assertEquals(List.of("Ana " + sufijo, "2", "$220"), fila(todos, 0));
        assertEquals(List.of("Lupe " + sufijo, "1", "$80"), fila(todos, 1));

        responde(new Accion(HerramientasAsistente.VENTAS_PERSONA, con(periodoDia(), "nombre", "lupe " + sufijo)));
        var una = tarjetas(mensaje("¿cuánto vendió Lupe?")).get(0);
        assertEquals(1, una.get("tabla").get("filas").size());
    }

    @Test @DisplayName("platillos cancelados: total, el más cancelado y por persona")
    void cancelados() throws Exception {
        var o = orden(ana, "PAGADA", "COMIDA", 70, MEDIODIA);
        cancelacion(o, ana, "Ana " + sufijo, "Pozole");
        cancelacion(o, ana, "Ana " + sufijo, "Pozole");
        cancelacion(o, lupe, "Lupe " + sufijo, "Agua");

        responde(new Accion(HerramientasAsistente.CANCELADOS, periodoDia()));
        var t = tarjetas(mensaje("¿qué se canceló?")).get(0);
        var cifras = cifras(t);
        assertEquals("3", cifras.get("Platillos cancelados").get("valor").asText());
        assertEquals("Pozole", cifras.get("El más cancelado").get("valor").asText());
        assertEquals(List.of("Ana " + sufijo, "2"), fila(t, 0));
    }

    @Test @DisplayName("un periodo inválido no rompe nada: responde con un error entendible")
    void periodoInvalido() throws Exception {
        responde(new Accion(HerramientasAsistente.VENTAS, mapa("periodo", "DIA", "mes", null, "anio", null, "fecha", null, "fecha_fin", null)));
        var t = tarjetas(mensaje("¿cuánto vendimos ese día?")).get(0);
        assertEquals("ERROR", t.get("tipo").asText());
        assertEquals("¿De qué día? Dime la fecha.", t.get("mensaje").asText());
    }

    // ───────── carta ─────────

    @Test @DisplayName("alta de platillo: propone, al confirmar lo crea con historial ASISTENTE, y no deja duplicarlo")
    void altaDePlatillo() throws Exception {
        String nombre = "Tamal " + sufijo;
        responde(alta(nombre, nombreCategoria, 35, null));
        var t = tarjetas(mensaje("da de alta un tamal a 35")).get(0);
        assertEquals("PROPUESTA", t.get("tipo").asText());
        assertEquals(0, cuenta("SELECT COUNT(*) FROM productos WHERE nombre = ?", nombre), "la vista previa no crea nada");

        confirmar(t.get("propuestaId").asText()).andExpect(status().isOk()).andExpect(jsonPath("tipo").value("HECHO"));
        assertEquals(1, cuenta("SELECT COUNT(*) FROM productos WHERE nombre = ? AND precio_comida = 35 AND disponibilidad = 1", nombre));
        assertEquals(1, cuenta("SELECT COUNT(*) FROM historial_precios h JOIN productos p ON p.id_productos = h.id_producto "
                + "WHERE p.nombre = ? AND h.origen = 'ASISTENTE'", nombre));

        responde(alta(nombre.toUpperCase(), nombreCategoria, 40, null));
        var otra = tarjetas(mensaje("da de alta un tamal a 40")).get(0);
        assertEquals("ERROR", otra.get("tipo").asText());
        assertTrue(otra.get("mensaje").asText().contains("ya está en la carta"));
    }

    @Test @DisplayName("agotar, volver a ofrecer, quitar y reactivar un platillo")
    void estadoDePlatillo() throws Exception {
        confirmar(propuesta(estado("enchiladas", "AGOTAR"))).andExpect(status().isOk());
        assertEquals(0, entero("SELECT disponibilidad FROM productos WHERE id_productos = ?", enchiladas));

        // Ya agotado: no hay nada que proponer.
        responde(estado("enchiladas", "AGOTAR"));
        assertEquals("TEXTO", tarjetas(mensaje("ya no hay enchiladas")).get(0).get("tipo").asText());

        confirmar(propuesta(estado("enchiladas", "DISPONIBLE"))).andExpect(status().isOk());
        assertEquals(1, entero("SELECT disponibilidad FROM productos WHERE id_productos = ?", enchiladas));

        // Con historial de precios no se borra: queda con borrado suave.
        jdbc.update("INSERT INTO historial_precios(id_producto,campo,precio_anterior,precio_nuevo,id_usuario,fecha,origen) "
                + "VALUES (?, 'COMIDA', 60, 70, ?, NOW(), 'CARTA')", enchiladas, admin);
        confirmar(propuesta(estado("enchiladas", "QUITAR"))).andExpect(status().isOk());
        assertEquals(1, entero("SELECT eliminado FROM productos WHERE id_productos = ?", enchiladas));

        confirmar(propuesta(estado("enchiladas " + sufijo, "REACTIVAR"))).andExpect(status().isOk());
        assertEquals(0, entero("SELECT eliminado FROM productos WHERE id_productos = ?", enchiladas));
        assertEquals(70, entero("SELECT precio_comida FROM productos WHERE id_productos = ?", enchiladas), "regresa con su precio");
    }

    @Test @DisplayName("si el platillo cambió entre la vista previa y Confirmar, no se aplica nada")
    void estadoCambiado() throws Exception {
        var id = propuesta(estado("chilaquiles", "AGOTAR"));
        jdbc.update("UPDATE productos SET disponibilidad = 0 WHERE id_productos = ?", chilaquiles);
        confirmar(id).andExpect(status().isBadRequest())
                .andExpect(jsonPath("mensaje").value(org.hamcrest.Matchers.containsString("cambió desde la vista previa")));
    }

    @Test @DisplayName("historial de precios de un platillo, lo más reciente primero")
    void historialDePrecios() throws Exception {
        jdbc.update("INSERT INTO historial_precios(id_producto,campo,precio_anterior,precio_nuevo,id_usuario,fecha,origen) "
                + "VALUES (?, 'COMIDA', 60, 65, ?, '2026-01-10 12:00:00', 'CARTA'), (?, 'COMIDA', 65, 70, ?, '2026-05-02 12:00:00', 'ASISTENTE')",
                enchiladas, admin, enchiladas, admin);
        responde(new Accion(HerramientasAsistente.HISTORIAL, mapa("nombre", "enchiladas")));
        var t = tarjetas(mensaje("¿cómo ha cambiado el precio de las enchiladas?")).get(0);
        assertEquals("REPORTE", t.get("tipo").asText());
        assertEquals(List.of("2 may 2026", "comida", "$65 → $70", "Admin " + sufijo), fila(t, 0));
        assertEquals("$60 → $65", fila(t, 1).get(2));
    }

    // ───────── mesas ─────────

    @Test @DisplayName("asignar mesas por número y por rango; al confirmar quedan con la mesera")
    void asignarMesas() throws Exception {
        long m1 = mesa(base + 1, null), m2 = mesa(base + 2, null), m3 = mesa(base + 3, lupe);
        responde(new Accion(HerramientasAsistente.ASIGNAR, mapa("mesas", List.of(String.valueOf(base + 1)),
                "desde", base + 2, "hasta", base + 3, "mesera", "ana " + sufijo, "dejar_sin_asignar", false)));
        var t = tarjetas(mensaje("dale a Ana las mesas")).get(0);
        assertEquals("PROPUESTA", t.get("tipo").asText());
        assertEquals(3, t.get("detalles").size());
        assertEquals("Lupe " + sufijo, t.get("detalles").get(2).get("antes").asText());

        confirmar(t.get("propuestaId").asText()).andExpect(status().isOk());
        for (long m : List.of(m1, m2, m3)) assertEquals(ana, asignada(m));
    }

    @Test @DisplayName("si alguien reasignó una mesa mientras tanto, la asignación no se aplica")
    void asignacionCambiada() throws Exception {
        long m1 = mesa(base + 1, null);
        responde(new Accion(HerramientasAsistente.ASIGNAR, mapa("mesas", List.of(String.valueOf(base + 1)),
                "desde", null, "hasta", null, "mesera", "ana " + sufijo, "dejar_sin_asignar", false)));
        var id = tarjetas(mensaje("la mesa para Ana")).get(0).get("propuestaId").asText();
        jdbc.update("UPDATE mesas SET id_usuario_asignado = ? WHERE id_mesas = ?", lupe, m1);
        confirmar(id).andExpect(status().isBadRequest());
        assertEquals(lupe, asignada(m1));
    }

    @Test @DisplayName("cubrir turno: todas las mesas de una mesera pasan a otra")
    void cubrirTurno() throws Exception {
        long m1 = mesa(base + 1, ana), m2 = mesa(base + 2, ana);
        responde(new Accion(HerramientasAsistente.CUBRIR, mapa("de", "ana " + sufijo, "a", "lupe " + sufijo)));
        var t = tarjetas(mensaje("Lupe cubre a Ana")).get(0);
        assertEquals("PROPUESTA", t.get("tipo").asText());
        confirmar(t.get("propuestaId").asText()).andExpect(status().isOk()).andExpect(jsonPath("tipo").value("HECHO"));
        assertEquals(lupe, asignada(m1));
        assertEquals(lupe, asignada(m2));
    }

    @Test @DisplayName("mesas abiertas de una mesera, con quién la atiende")
    void mesasAbiertas() throws Exception {
        long abierta = mesa(base + 1, ana);
        mesa(base + 2, ana);
        jdbc.update("INSERT INTO ordenes(fecha_apertura,estatus,total,id_usuario,id_mesa,tipo,servicio,numero_comanda) "
                + "VALUES (?, 'PREPARANDO', 0, ?, ?, 'LOZA', 'COMIDA', 1)", LocalDateTime.now(), ana, abierta);
        responde(new Accion(HerramientasAsistente.MESAS, mapa("filtro", "ABIERTAS", "mesera", "ana " + sufijo)));
        var t = tarjetas(mensaje("¿qué mesas tiene abiertas Ana?")).get(0);
        assertEquals("REPORTE", t.get("tipo").asText());
        assertEquals(1, t.get("tabla").get("filas").size());
        assertEquals(String.valueOf(base + 1), fila(t, 0).get(0));
        assertTrue(fila(t, 0).get(2).endsWith("Ana " + sufijo));
    }

    @Test @DisplayName("mesas olvidadas: salen las abiertas hace más de 2 horas, no las recientes; una SERVIDA sin cobrar también cuenta")
    void mesasOlvidadas() throws Exception {
        long vieja = mesa(base + 1, ana);
        long reciente = mesa(base + 2, ana);
        insertar("INSERT INTO ordenes(fecha_apertura,estatus,total,id_usuario,id_mesa,tipo,servicio,numero_comanda) "
                + "VALUES (?, 'SERVIDO', 320, ?, ?, 'LOZA', 'COMIDA', 1)", LocalDateTime.now().minusHours(3).minusMinutes(30).minusSeconds(30), ana, vieja);
        insertar("INSERT INTO ordenes(fecha_apertura,estatus,total,id_usuario,id_mesa,tipo,servicio,numero_comanda) "
                + "VALUES (?, 'PREPARANDO', 80, ?, ?, 'LOZA', 'COMIDA', 2)", LocalDateTime.now().minusMinutes(30), ana, reciente);

        responde(new Accion(HerramientasAsistente.OLVIDADAS, mapa("minutos", null)));
        var t = tarjetas(mensaje("¿hay mesas olvidadas?")).get(0);
        assertEquals("Cuentas abiertas hace más de 2 h", t.get("titulo").asText());
        var nuestras = new ArrayList<List<String>>();
        for (int i = 0; i < t.get("tabla").get("filas").size(); i++) {
            var f = fila(t, i);
            if (f.get(0).contains("Ana " + sufijo)) nuestras.add(f);
        }
        assertEquals(1, nuestras.size(), "solo la de hace 3 horas y media");
        assertEquals("Mesa " + (base + 1) + " · Ana " + sufijo, nuestras.get(0).get(0));
        assertEquals("3 h 30 min", nuestras.get(0).get(1)); // 30 s de margen: MySQL redondea al segundo

        // "¿Qué mesas están abiertas?" también debe ver la SERVIDA: sigue ocupando la mesa.
        responde(new Accion(HerramientasAsistente.MESAS, mapa("filtro", "ABIERTAS", "mesera", "ana " + sufijo)));
        assertEquals(2, tarjetas(mensaje("¿qué mesas tiene abiertas Ana?")).get(0).get("tabla").get("filas").size());
    }

    @Test @DisplayName("horas pico: agrupa por la hora en que se abrió la cuenta y marca la más fuerte y la más floja")
    void horasPico() throws Exception {
        orden(ana, "PAGADA", "COMIDA", 100, MEDIODIA);                  // abierta 13:20
        orden(ana, "PAGADA", "COMIDA", 150, MEDIODIA);                  // abierta 13:20
        orden(ana, "PAGADA", "COMIDA", 50, MEDIODIA.plusHours(1));      // abierta 14:20
        orden(lupe, "PAGADA", "DESAYUNO", 30, MEDIODIA.minusHours(4));  // abierta 9:20
        orden(lupe, "CANCELADA", "COMIDA", 999, MEDIODIA.plusHours(3)); // no es venta

        responde(new Accion(HerramientasAsistente.HORAS_PICO, con(periodoDia(), "por", "HORA", "servicio", "AMBOS")));
        var t = tarjetas(mensaje("¿a qué hora se llena?")).get(0);
        assertEquals(List.of("9:00–10:00", "1", "$30"), fila(t, 0));
        assertEquals(List.of("13:00–14:00", "2", "$250"), fila(t, 1));
        assertEquals(List.of("14:00–15:00", "1", "$50"), fila(t, 2));
        assertEquals(3, t.get("tabla").get("filas").size());
        assertEquals("13:00–14:00", cifras(t).get("Hora más fuerte").get("valor").asText());
        assertEquals("9:00–10:00", cifras(t).get("Hora más floja").get("valor").asText());

        // Solo comida: el desayuno desaparece.
        responde(new Accion(HerramientasAsistente.HORAS_PICO, con(periodoDia(), "por", "HORA", "servicio", "COMIDA")));
        assertEquals(2, tarjetas(mensaje("¿y en la comida?")).get(0).get("tabla").get("filas").size());

        // Por día de la semana, en un rango de lunes a martes.
        orden(ana, "PAGADA", "COMIDA", 40, MEDIODIA.minusDays(1));
        responde(new Accion(HerramientasAsistente.HORAS_PICO, mapa("periodo", "RANGO", "mes", null, "anio", null,
                "fecha", "2025-03-03", "fecha_fin", DIA, "por", "DIA_SEMANA", "servicio", "AMBOS")));
        var dias = tarjetas(mensaje("¿qué día es el más fuerte?")).get(0);
        assertEquals(List.of("Lunes", "1", "$40"), fila(dias, 0));
        assertEquals(List.of("Martes", "4", "$330"), fila(dias, 1));
        assertEquals("Martes", cifras(dias).get("Día más fuerte").get("valor").asText());
    }

    @Test @DisplayName("cómo vamos hoy: lo cobrado hoy y las cuentas abiertas por cobrar")
    void comoVamos() throws Exception {
        long abierta = mesa(base + 1, ana);
        insertar("INSERT INTO ordenes(fecha_apertura,estatus,total,id_usuario,id_mesa,tipo,servicio,numero_comanda) "
                + "VALUES (?, 'PREPARANDO', 80, ?, ?, 'LOZA', 'COMIDA', 1)", LocalDateTime.now().minusMinutes(5), ana, abierta);
        responde(new Accion(HerramientasAsistente.COMO_VAMOS, Map.of()));
        var t = tarjetas(mensaje("¿cómo vamos?")).get(0);
        assertEquals("REPORTE", t.get("tipo").asText());
        assertTrue(t.get("titulo").asText().startsWith("Cómo vamos hoy, "), t.get("titulo").asText());
        var c = cifras(t);
        assertTrue(c.containsKey("Vendido hasta ahora"));
        assertTrue(c.containsKey("Cuentas cobradas"));
        assertTrue(c.get("Abiertas ahora").get("nota").asText().endsWith("por cobrar"));
        assertTrue(t.get("paraVoz").asText().startsWith("Llevamos "));
    }

    @Test @DisplayName("salud del sistema: el DEV la ve; al ADMIN se le niega aunque el modelo la pida")
    void saludSoloDev() throws Exception {
        responde(new Accion(HerramientasAsistente.SALUD, Map.of()));
        var negada = tarjetas(mensaje("¿está todo bien?")).get(0);
        assertEquals("ERROR", negada.get("tipo").asText());
        assertEquals("Esa consulta es solo para el desarrollador.", negada.get("mensaje").asText());

        quien = dev;
        var t = tarjetas(mensaje("¿está todo bien?")).get(0);
        assertEquals("REPORTE", t.get("tipo").asText(), t.toString());
        assertEquals("Salud del sistema", t.get("titulo").asText());
        var c = cifras(t);
        assertEquals(8, c.size());
        assertTrue(c.get("Base de datos").get("valor").asText().startsWith("Responde en "));
        assertTrue(c.containsKey("Último backup"));
        assertTrue(c.containsKey("Impresoras"));
    }

    // ───────── ayudas ─────────

    private void responde(Accion... acciones) {
        doReturn(new Interpretacion(List.of(acciones), "", 100, 20)).when(interprete).interpretar(anyString(), any(), any(), anyBoolean());
    }

    private String propuesta(Accion accion) throws Exception {
        responde(accion);
        var t = tarjetas(mensaje("orden")).get(0);
        assertEquals("PROPUESTA", t.get("tipo").asText(), t.toString());
        return t.get("propuestaId").asText();
    }

    private static Map<String, Object> mapa(Object... pares) {
        var m = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pares.length; i += 2) m.put((String) pares[i], pares[i + 1]);
        return m;
    }

    private static Map<String, Object> periodoDia() {
        return mapa("periodo", "DIA", "mes", null, "anio", null, "fecha", DIA, "fecha_fin", null);
    }

    private static Map<String, Object> con(Map<String, Object> base, Object... pares) {
        var m = new LinkedHashMap<>(base);
        m.putAll(mapa(pares));
        return m;
    }

    private static Accion alta(String nombre, String categoria, Number comida, Number desayuno) {
        return new Accion(HerramientasAsistente.ALTA, mapa("nombre", nombre, "categoria", categoria,
                "precio_comida", comida, "precio_desayuno", desayuno));
    }

    private static Accion estado(String nombre, String accion) {
        return new Accion(HerramientasAsistente.ESTADO, mapa("nombre", nombre, "accion", accion));
    }

    private ResultActions mensaje(String texto) throws Exception {
        return mvc.perform(post("/asistente/mensaje").header("Authorization", token())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("texto", texto))))
                .andExpect(status().isOk());
    }

    private ResultActions confirmar(String id) throws Exception {
        return mvc.perform(post("/asistente/propuestas/" + id + "/confirmar").header("Authorization", token()));
    }

    private List<JsonNode> tarjetas(ResultActions resultado) throws Exception {
        var nodo = json.readTree(resultado.andReturn().getResponse().getContentAsString());
        var lista = new ArrayList<JsonNode>();
        nodo.get("tarjetas").forEach(lista::add);
        return lista;
    }

    private static Map<String, JsonNode> cifras(JsonNode tarjeta) {
        var m = new HashMap<String, JsonNode>();
        tarjeta.get("cifras").forEach(c -> m.put(c.get("etiqueta").asText(), c));
        return m;
    }

    private static List<String> fila(JsonNode tarjeta, int i) {
        var lista = new ArrayList<String>();
        tarjeta.get("tabla").get("filas").get(i).forEach(c -> lista.add(c.asText()));
        return lista;
    }

    private String token() { return "Bearer " + tokens.generarToken(usuarios.findById(quien).orElseThrow()); }

    private long usuario(String nombre, String rol) {
        return insertar("INSERT INTO usuarios(nombre,rol,contrasena,estatus,email) VALUES (?,?, 'x',1,?)",
                nombre, rol, nombre.replace(" ", ".") + "@prueba.test");
    }

    private long producto(String nombre, int precio) {
        return insertar("INSERT INTO productos(nombre,precio_comida,precio_desayuno,disponibilidad,id_categoria,eliminado) VALUES (?,?,NULL,1,?,0)",
                nombre + " " + sufijo, precio, categoria);
    }

    private long orden(long usuario, String estatus, String servicio, int total, LocalDateTime cierre) {
        return insertar("INSERT INTO ordenes(fecha_apertura,estatus,total,id_usuario,tipo,fecha_cierre,servicio,numero_comanda) "
                + "VALUES (?,?,?,?, 'LLEVAR', ?, ?, 1)", cierre.minusMinutes(40), estatus, total, usuario, cierre, servicio);
    }

    private void detalle(long orden, long producto, int cantidad, int subtotal) {
        insertar("INSERT INTO orden_detalle(cantidad,precio_unitario,subtotal,id_orden,id_producto) VALUES (?,?,?,?,?)",
                cantidad, subtotal / cantidad, subtotal, orden, producto);
    }

    private void cancelacion(long orden, long usuario, String nombre, String platillo) {
        insertar("INSERT INTO eventos_orden(nombre_mesero,nombre_producto,timestamp,tipo_evento,id_orden,id_usuario) "
                + "VALUES (?,?,?, 'PLATILLO_CANCELADO', ?, ?)", nombre, platillo, MEDIODIA, orden, usuario);
    }

    private long mesa(int numero, Long mesera) {
        long id = insertar("INSERT INTO mesas(numero,estado,id_usuario_asignado,activa) VALUES (?, 'LIBRE', ?, 1)", String.valueOf(numero), mesera);
        mesasCreadas.add(id);
        return id;
    }

    private Long asignada(long mesa) {
        return jdbc.queryForObject("SELECT id_usuario_asignado FROM mesas WHERE id_mesas = ?", Long.class, mesa);
    }

    private int cuenta(String sql, Object... p) { return jdbc.queryForObject(sql, Integer.class, p); }

    private int entero(String sql, Object... p) { return jdbc.queryForObject(sql, Integer.class, p); }

    private long insertar(String sql, Object... parametros) {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(con -> {
            var ps = con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < parametros.length; i++) {
                // Como Timestamp, para que el driver convierta la zona horaria igual que
                // Hibernate en la app; un LocalDateTime suelto se guarda sin convertir y
                // se lee 6 horas corrido (serverTimezone=UTC).
                ps.setObject(i + 1, parametros[i] instanceof LocalDateTime t ? java.sql.Timestamp.valueOf(t) : parametros[i]);
            }
            return ps;
        }, key);
        return key.getKey().longValue();
    }
}
