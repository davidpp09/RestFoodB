package restaurante.api.asistente;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import restaurante.api.asistente.ConsultasVentas.VentaPersona;
import restaurante.api.asistente.ConsultasVentas.VentaPlatillo;
import restaurante.api.infra.errores.ValidacionException;
import restaurante.api.orden.OrdenService;
import restaurante.api.orden.Servicio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

import static restaurante.api.asistente.Parametros.*;

/**
 * Reportes de solo lectura. Toda cifra se calcula aquí en Java a partir de la
 * base; el modelo solo dijo qué reporte y de qué periodo.
 */
@Component
public class ReportesAsistente {

    static final int MAX_FILAS = 30;
    static final int FILAS_POR_DEFECTO = 10;

    @Autowired private ConsultasVentas ventas;
    @Autowired private OrdenService ordenes;
    @Autowired(required = false) private Clock reloj;

    LocalDate hoy() { return reloj == null ? LocalDate.now() : LocalDate.now(reloj); }

    // ───────────────────────── periodo ─────────────────────────

    Periodo periodo(Map<String, Object> p) {
        String dia = p.get("dia_semana") == null ? null : opcion(p, "dia_semana", DIAS);
        return Periodo.resolver(opcion(p, "periodo", Periodo.Tipo.class), entero(p, "mes"), entero(p, "anio"),
                fecha(p, "fecha"), fecha(p, "fecha_fin"),
                dia == null ? null : DayOfWeek.of(List.of(DIAS).indexOf(dia) + 1), entero(p, "dias"), hoy());
    }

    static final String[] DIAS = {"LUNES", "MARTES", "MIERCOLES", "JUEVES", "VIERNES", "SABADO", "DOMINGO"};

    /** COMIDA, DESAYUNO o null para los dos turnos. */
    static Servicio servicio(Map<String, Object> p) {
        if (p.get("servicio") == null) return null;
        String s = opcion(p, "servicio", "COMIDA", "DESAYUNO", "AMBOS");
        return "AMBOS".equals(s) ? null : Servicio.valueOf(s);
    }

    static String deServicio(Servicio s) {
        return s == null ? "" : s == Servicio.DESAYUNO ? " en el desayuno" : " en la comida";
    }

    // ───────────────────────── ventas ─────────────────────────

    Tarjeta ventas(Map<String, Object> p) {
        var periodo = periodo(p);
        var actual = ventas.resumen(periodo);
        var antes = periodo.anterior();
        var previo = ventas.resumen(antes);
        String titulo = "Ventas de " + periodo.nombre();
        if (actual.ordenes() == 0) {
            String m = "No hubo ventas " + enPeriodo(periodo) + ".";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        String comparacion = cambio(actual.total(), previo.total(), antes.nombre());
        var ticket = actual.total().divide(BigDecimal.valueOf(actual.ordenes()), 2, RoundingMode.HALF_UP);
        var cifras = new ArrayList<Tarjeta.Cifra>();
        cifras.add(new Tarjeta.Cifra("Ventas", dinero(actual.total()), comparacion));
        cifras.add(new Tarjeta.Cifra("Cuentas cobradas", cantidad(actual.ordenes()), "Ticket promedio " + dinero(ticket)));
        if (actual.diasConVenta() > 1) {
            var porDia = actual.total().divide(BigDecimal.valueOf(actual.diasConVenta()), 0, RoundingMode.HALF_UP);
            cifras.add(new Tarjeta.Cifra("Promedio por día", dinero(porDia), actual.diasConVenta() + " días con venta"));
        }
        cifras.add(new Tarjeta.Cifra("Comida", dinero(actual.comida()), porcentaje(actual.comida(), actual.total()) + " del total"));
        cifras.add(new Tarjeta.Cifra("Desayuno", dinero(actual.desayuno()), porcentaje(actual.desayuno(), actual.total()) + " del total"));
        String voz = titulo + ": " + dinero(actual.total()) + ". " + (comparacion == null ? "" : comparacion + ".");
        return Tarjeta.reporte(titulo, null, voz, cifras, null);
    }

    // ───────────────────────── platillos ─────────────────────────

    Tarjeta platillos(Map<String, Object> p, List<PlanificadorPrecios.Platillo> carta, List<String> categorias) {
        var periodo = periodo(p);
        boolean menos = "MENOS".equals(opcion(p, "orden", "MAS", "MENOS"));
        Integer pedidos = entero(p, "cuantos");
        int limite = pedidos == null ? FILAS_POR_DEFECTO : Math.max(1, Math.min(pedidos, MAX_FILAS));
        String categoriaPedida = texto(p, "categoria");
        String categoria = null;
        if (categoriaPedida != null) {
            categoria = PlanificadorPrecios.resolverCategoria(categorias, categoriaPedida).orElseThrow(() ->
                    new ValidacionException("No conozco la categoría \"" + categoriaPedida + "\". Las que hay: " + String.join(", ", categorias) + "."));
        }
        var servicio = servicio(p);
        var lista = new ArrayList<>(ventas.porPlatillo(periodo, servicio));
        if (menos) {
            // Lo menos vendido incluye lo que no se vendió nada: eso es lo que más interesa.
            var vendidos = lista.stream().map(VentaPlatillo::nombre).collect(Collectors.toSet());
            carta.stream().filter(x -> !vendidos.contains(x.nombre()))
                    .forEach(x -> lista.add(new VentaPlatillo(x.nombre(), x.categoria(), 0, BigDecimal.ZERO)));
        }
        final String cat = categoria;
        var filtrados = lista.stream().filter(v -> cat == null || cat.equals(v.categoria()))
                .sorted(menos
                        ? Comparator.comparingLong(VentaPlatillo::cantidad).thenComparing(VentaPlatillo::nombre)
                        : Comparator.comparingLong(VentaPlatillo::cantidad).reversed().thenComparing(VentaPlatillo::nombre))
                .limit(limite).toList();
        String titulo = (menos ? "Lo menos vendido" : "Lo más vendido") + (cat == null ? "" : " de " + cat)
                + deServicio(servicio) + " — " + periodo.nombre();
        if (filtrados.isEmpty()) {
            String m = "No hubo platillos vendidos " + enPeriodo(periodo) + ".";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        var filas = filtrados.stream().map(v -> List.of(v.nombre(), cantidad(v.cantidad()), dinero(v.total()))).toList();
        var primero = filtrados.get(0);
        String voz = titulo + ". " + (menos ? "El que menos: " : "El primero: ") + primero.nombre() + ", "
                + primero.cantidad() + (primero.cantidad() == 1 ? " vendido." : " vendidos.");
        return Tarjeta.reporte(titulo, null, voz, List.of(), new Tarjeta.Tabla(List.of("Platillo", "Vendidos", "Ventas"), filas));
    }

    // ───────────────────────── personas ─────────────────────────

    Tarjeta personas(Map<String, Object> p) {
        var periodo = periodo(p);
        String nombre = texto(p, "nombre");
        var servicio = servicio(p);
        List<VentaPersona> lista = ventas.porPersona(periodo, servicio);
        if (nombre != null) {
            lista = PlanificadorPrecios.buscarPorNombre(lista, VentaPersona::nombre, nombre);
            if (lista.isEmpty()) {
                String m = "No encontré ventas de \"" + nombre + "\" " + enPeriodo(periodo) + ".";
                return Tarjeta.reporte("Ventas por persona — " + periodo.nombre(), m, m, List.of(), null);
            }
        }
        var ordenadas = lista.stream().sorted(Comparator.comparing(VentaPersona::total).reversed()).limit(MAX_FILAS).toList();
        String titulo = "Ventas por persona" + deServicio(servicio) + " — " + periodo.nombre();
        if (ordenadas.isEmpty()) {
            String m = "No hubo ventas " + enPeriodo(periodo) + ".";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        var filas = ordenadas.stream().map(v -> List.of(
                v.nombre() + ("MESERO".equals(v.rol()) ? "" : " · " + v.rol().toLowerCase(Locale.ROOT)),
                cantidad(v.ordenes()), dinero(v.total()))).toList();
        var primero = ordenadas.get(0);
        String voz = ordenadas.size() == 1
                ? primero.nombre() + ", " + periodo.nombre() + ": " + dinero(primero.total()) + " en " + primero.ordenes() + " cuentas."
                : titulo + ". Encabeza " + primero.nombre() + " con " + dinero(primero.total()) + ".";
        return Tarjeta.reporte(titulo, null, voz, List.of(), new Tarjeta.Tabla(List.of("Persona", "Cuentas", "Ventas"), filas));
    }

    // ───────────────────────── cancelados ─────────────────────────

    Tarjeta cancelados(Map<String, Object> p) {
        var periodo = periodo(p);
        var datos = ordenes.cancelacionesPorMesero(periodo.desde(), periodo.hasta());
        String titulo = "Platillos cancelados — " + periodo.nombre();
        long total = datos.stream().mapToLong(d -> d.totalCancelaciones()).sum();
        if (total == 0) {
            String m = "No se canceló ningún platillo " + enPeriodo(periodo) + ".";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        Map<String, Long> porPlatillo = new HashMap<>();
        datos.forEach(d -> d.productos().forEach(x -> porPlatillo.merge(x.nombreProducto(), x.veces(), Long::sum)));
        var masCancelado = porPlatillo.entrySet().stream().max(Map.Entry.<String, Long>comparingByValue()
                .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder()))).orElseThrow();
        var filas = datos.stream()
                .sorted(Comparator.comparingLong((restaurante.api.admin.DatosCancelacionMesero d) -> d.totalCancelaciones()).reversed())
                .limit(MAX_FILAS)
                .map(d -> List.of(d.nombreMesero(), cantidad(d.totalCancelaciones()))).toList();
        var cifras = List.of(
                new Tarjeta.Cifra("Platillos cancelados", cantidad(total), null),
                new Tarjeta.Cifra("El más cancelado", masCancelado.getKey(), masCancelado.getValue() + (masCancelado.getValue() == 1 ? " vez" : " veces")));
        String voz = titulo + ": " + total + ". El más cancelado, " + masCancelado.getKey() + ".";
        return Tarjeta.reporte(titulo, null, voz, cifras, new Tarjeta.Tabla(List.of("Persona", "Cancelados"), filas));
    }

    // ───────────────────────── formato ─────────────────────────

    private static final Locale MX = Locale.forLanguageTag("es-MX");

    static String dinero(BigDecimal v) {
        var f = NumberFormat.getCurrencyInstance(MX);
        boolean entero = v.stripTrailingZeros().scale() <= 0;
        f.setMinimumFractionDigits(entero ? 0 : 2);
        f.setMaximumFractionDigits(entero ? 0 : 2);
        return f.format(v);
    }

    static String cantidad(long n) { return NumberFormat.getIntegerInstance(MX).format(n); }

    static String porcentaje(BigDecimal parte, BigDecimal total) {
        if (total.signum() == 0) return "0%";
        return parte.multiply(BigDecimal.valueOf(100)).divide(total, 0, RoundingMode.HALF_UP) + "%";
    }

    /** "+8% contra octubre 2026", o null si el periodo anterior no tuvo ventas. */
    static String cambio(BigDecimal ahora, BigDecimal antes, String contra) {
        if (antes.signum() == 0) return null;
        var pct = ahora.subtract(antes).multiply(BigDecimal.valueOf(100)).divide(antes, 0, RoundingMode.HALF_UP);
        String signo = pct.signum() > 0 ? "+" : "";
        return signo + pct + "% contra " + contra;
    }

    static String enPeriodo(Periodo p) {
        return switch (p.nombre()) {
            case "hoy", "ayer", "esta semana", "este mes", "la semana pasada" -> p.nombre();
            default -> p.dias() == 1 ? "el " + p.nombre() : "en " + p.nombre();
        };
    }
}
