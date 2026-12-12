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
import java.time.LocalDateTime;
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
    @Autowired private ConsultasOperacion operacion;
    @Autowired(required = false) private Clock reloj;

    LocalDate hoy() { return ahora().toLocalDate(); }

    LocalDateTime ahora() { return reloj == null ? LocalDateTime.now() : LocalDateTime.now(reloj); }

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

    // ───────────────────────── cómo vamos hoy ─────────────────────────

    /**
     * Lo vendido hoy hasta este momento contra el mismo día de la semana pasada
     * HASTA LA MISMA HORA (comparar contra el día completo haría parecer que
     * siempre vamos mal), más lo que está abierto por cobrar.
     */
    Tarjeta comoVamos() {
        var ahora = ahora();
        var hoy = ahora.toLocalDate();
        var semanaPasada = ahora.minusWeeks(1);
        var actual = ventas.resumenEntre(hoy.atStartOfDay(), ahora);
        var aEstaHora = ventas.resumenEntre(semanaPasada.toLocalDate().atStartOfDay(), semanaPasada);
        var diaCompleto = ventas.resumen(Periodo.dia(semanaPasada.toLocalDate(), ""));
        var abiertas = operacion.cuentasAbiertas();
        long mesas = abiertas.stream().filter(c -> c.mesa() != null).count();
        long llevar = abiertas.size() - mesas;
        var porCobrar = abiertas.stream().map(ConsultasOperacion.CuentaAbierta::total).reduce(BigDecimal.ZERO, BigDecimal::add);

        String elPasado = "el " + Periodo.nombreDia(semanaPasada.toLocalDate()).split(" ")[0] + " pasado";
        String titulo = "Cómo vamos hoy, " + ahora.format(java.time.format.DateTimeFormatter.ofPattern("H:mm"));
        var cifras = new ArrayList<Tarjeta.Cifra>();
        String comparacion = cambio(actual.total(), aEstaHora.total(), elPasado + " a esta hora");
        cifras.add(new Tarjeta.Cifra("Vendido hasta ahora", dinero(actual.total()), comparacion));
        cifras.add(new Tarjeta.Cifra("Cuentas cobradas", cantidad(actual.ordenes()),
                actual.ordenes() == 0 ? null : "Ticket promedio " + dinero(actual.total().divide(BigDecimal.valueOf(actual.ordenes()), 2, RoundingMode.HALF_UP))));
        cifras.add(new Tarjeta.Cifra("Abiertas ahora",
                mesas + (mesas == 1 ? " mesa" : " mesas") + (llevar > 0 ? " · " + llevar + " para llevar" : ""),
                abiertas.isEmpty() ? null : dinero(porCobrar) + " por cobrar"));
        if (diaCompleto.ordenes() > 0) {
            cifras.add(new Tarjeta.Cifra(capitalizar(elPasado) + " cerró con", dinero(diaCompleto.total()), null));
        }
        String voz = "Llevamos " + dinero(actual.total()) + (comparacion == null ? "" : ", " + comparacion)
                + ". Hay " + abiertas.size() + (abiertas.size() == 1 ? " cuenta abierta." : " cuentas abiertas.");
        return Tarjeta.reporte(titulo, null, voz, cifras, null);
    }

    // ───────────────────────── horas pico ─────────────────────────

    static final String[] NOMBRES_DIA = {"Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo"};

    /**
     * Cuándo llega la gente: cuentas cobradas agrupadas por la hora en que se
     * ABRIERON (no cuando se cobraron) o por día de la semana. Se muestran como
     * promedio por día para que un periodo de 4 semanas se lea igual que uno de una.
     */
    Tarjeta horasPico(Map<String, Object> p) {
        var periodo = periodo(p);
        var servicio = servicio(p);
        boolean porHora = "HORA".equals(opcion(p, "por", "HORA", "DIA_SEMANA"));
        var cuentas = ventas.cuentas(periodo, servicio);
        String titulo = (porHora ? "Horas pico" : "Días más fuertes") + deServicio(servicio) + " — " + periodo.nombre();
        if (cuentas.isEmpty()) {
            String m = "No hubo ventas " + enPeriodo(periodo) + ".";
            return Tarjeta.reporte(titulo, m, m, List.of(), null);
        }
        // Días distintos con venta: el divisor del promedio.
        var dias = cuentas.stream().map(c -> c.abierta().toLocalDate()).collect(Collectors.toSet());
        Map<Integer, long[]> conteo = new TreeMap<>();           // clave → [cuentas]
        Map<Integer, BigDecimal> dinero = new TreeMap<>();
        Map<Integer, Set<LocalDate>> diasPorClave = new TreeMap<>();
        for (var c : cuentas) {
            int clave = porHora ? c.abierta().getHour() : c.abierta().getDayOfWeek().getValue();
            conteo.computeIfAbsent(clave, k -> new long[1])[0]++;
            dinero.merge(clave, c.total(), BigDecimal::add);
            diasPorClave.computeIfAbsent(clave, k -> new HashSet<>()).add(c.abierta().toLocalDate());
        }
        var filas = new ArrayList<List<String>>();
        record Promedio(int clave, BigDecimal cuentas, BigDecimal ventas) {}
        var promedios = new ArrayList<Promedio>();
        for (var clave : conteo.keySet()) {
            // Por hora se divide entre todos los días con venta; por día de la semana,
            // entre cuántos lunes (martes…) hubo con venta en el periodo.
            long divisor = porHora ? dias.size() : diasPorClave.get(clave).size();
            var d = BigDecimal.valueOf(divisor);
            var pr = new Promedio(clave, BigDecimal.valueOf(conteo.get(clave)[0]).divide(d, 1, RoundingMode.HALF_UP),
                    dinero.get(clave).divide(d, 0, RoundingMode.HALF_UP));
            promedios.add(pr);
            filas.add(List.of(etiqueta(clave, porHora), pr.cuentas().stripTrailingZeros().toPlainString(), dinero(pr.ventas())));
        }
        var fuerte = promedios.stream().max(Comparator.comparing(Promedio::ventas)).orElseThrow();
        var flojo = promedios.stream().min(Comparator.comparing(Promedio::ventas)).orElseThrow();
        var cifras = List.of(
                new Tarjeta.Cifra(porHora ? "Hora más fuerte" : "Día más fuerte", etiqueta(fuerte.clave(), porHora),
                        dinero(fuerte.ventas()) + " en promedio"),
                new Tarjeta.Cifra(porHora ? "Hora más floja" : "Día más flojo", etiqueta(flojo.clave(), porHora),
                        dinero(flojo.ventas()) + " en promedio"));
        String voz = (porHora ? "La hora más fuerte es de " : "El día más fuerte es el ") + etiqueta(fuerte.clave(), porHora).toLowerCase(Locale.ROOT)
                + ", con " + dinero(fuerte.ventas()) + " en promedio.";
        String nota = porHora ? "Promedio por día, según la hora en que se abrió cada cuenta. " + dias.size() + " días con venta."
                : "Promedio por cada día de ese tipo con venta en el periodo.";
        return Tarjeta.reporte(titulo, nota, voz, cifras,
                new Tarjeta.Tabla(List.of(porHora ? "Hora" : "Día", "Cuentas", "Ventas"), filas));
    }

    static String etiqueta(int clave, boolean porHora) {
        return porHora ? clave + ":00–" + (clave + 1) + ":00" : NOMBRES_DIA[clave - 1];
    }

    static String capitalizar(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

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
